package cn.omix.music;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;
import tritium.desktop.DesktopAppState;
import tritium.rendering.Framebuffer;

import java.nio.ByteBuffer;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.EXTFramebufferObject.*;

/** Runs Tritium's GL 2.1 shaders in an offscreen compatibility context on the game render thread. */
final class MusicRenderTarget implements AutoCloseable {
    static final Identifier TEXTURE = Identifier.of("omix", "tritium_music/panel");
    private final MinecraftClient client;
    private final long drawable;
    private GLCapabilities capabilities;
    private int fbo, color, depthStencil;
    private int width, height;
    private long pixels;
    private ByteBuffer rgba;

    MusicRenderTarget(MinecraftClient client) {
        this.client = client;
        glfwDefaultWindowHints();
        try {
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 2);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 1);
            drawable = glfwCreateWindow(1, 1, "Tritium Music offscreen", 0, 0);
        } finally {
            glfwDefaultWindowHints();
        }
        if (drawable == 0) throw new IllegalStateException("Unable to create the Tritium Music compatibility context");
    }

    void inContext(Runnable action) {
        long previous = glfwGetCurrentContext();
        GLCapabilities previousCapabilities = GL.getCapabilities();
        glfwMakeContextCurrent(drawable);
        try {
            if (capabilities == null) capabilities = GL.createCapabilities();
            else GL.setCapabilities(capabilities);
            DesktopAppState.setRenderContext(true);
            action.run();
        } finally {
            DesktopAppState.setRenderContext(false);
            glfwMakeContextCurrent(previous);
            GL.setCapabilities(previousCapabilities);
        }
    }

    void resize(int width, int height) {
        if (this.width == width && this.height == height) return;

        long size = (long) width * height * Integer.BYTES;
        long address = MemoryUtil.nmemCalloc(1, size);
        if (address == 0) throw new OutOfMemoryError("Tritium Music panel pixels");
        var image = new NativeImage(NativeImage.Format.RGBA, width, height, false, address);
        var texture = new NativeImageBackedTexture(TEXTURE::toString, image);
        client.getTextureManager().registerTexture(TEXTURE, texture);
        this.width = width;
        this.height = height;
        pixels = address;
        rgba = MemoryUtil.memByteBuffer(pixels, Math.toIntExact(size));

        inContext(() -> {
            deleteFramebuffer();
            fbo = glGenFramebuffersEXT();
            glBindFramebufferEXT(GL_FRAMEBUFFER, fbo);

            color = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, color);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glFramebufferTexture2DEXT(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);

            depthStencil = glGenRenderbuffersEXT();
            glBindRenderbufferEXT(GL_RENDERBUFFER, depthStencil);
            glRenderbufferStorageEXT(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, width, height);
            glFramebufferRenderbufferEXT(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depthStencil);
            glFramebufferRenderbufferEXT(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_RENDERBUFFER, depthStencil);

            if (glCheckFramebufferStatusEXT(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                throw new IllegalStateException("Tritium Music framebuffer is incomplete");
            Framebuffer.setPanelTarget(fbo, color, width, height);
        });
    }

    void capture(int cornerRadius) {
        glBindFramebufferEXT(GL_FRAMEBUFFER, fbo);
        glDisable(GL_SCISSOR_TEST);
        // Tritium composites onto an opaque window. Preserve that result when uploading the panel.
        glColorMask(false, false, false, true);
        glClearColor(0, 0, 0, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        glColorMask(true, true, true, true);
        glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, rgba);

        int radius = Math.min(cornerRadius, Math.min(width, height) / 2);
        for (int row = 0; row < radius; row++) {
            double y = radius - row - 0.5;
            int inset = (int) Math.ceil(radius - Math.sqrt((double) radius * radius - y * y));
            clipRow(row, inset);
            clipRow(height - 1 - row, inset);
        }
    }

    private void clipRow(int row, int inset) {
        long start = pixels + (long) row * width * Integer.BYTES;
        MemoryUtil.memSet(start, 0, (long) inset * Integer.BYTES);
        MemoryUtil.memSet(start + (long) (width - inset) * Integer.BYTES, 0, (long) inset * Integer.BYTES);
    }

    void upload() {
        ((NativeImageBackedTexture) client.getTextureManager().getTexture(TEXTURE)).upload();
    }

    private void deleteFramebuffer() {
        glDeleteFramebuffersEXT(fbo);
        glDeleteTextures(color);
        glDeleteRenderbuffersEXT(depthStencil);
    }

    @Override
    public void close() {
        if (capabilities != null) inContext(this::deleteFramebuffer);
        glfwDestroyWindow(drawable);
        if (rgba != null) client.getTextureManager().destroyTexture(TEXTURE);
        rgba = null;
        pixels = 0;
    }
}
