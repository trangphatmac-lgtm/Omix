package cn.omix.music;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.IntBuffer;

/** A reusable Minecraft texture for the original Tritium Java2D HUD painter. */
final class MusicHudTexture implements AutoCloseable {
    private final MinecraftClient client;
    private final Identifier id;
    private NativeImageBackedTexture texture;
    private IntBuffer pixels;

    MusicHudTexture(MinecraftClient client, String module) {
        this.client = client;
        id = Identifier.of("omix", "tritium_music/hud/" + module.toLowerCase(java.util.Locale.ROOT));
    }

    Identifier update(BufferedImage source) {
        int width = source.getWidth();
        int height = source.getHeight();
        if (texture == null || texture.getImage().getWidth() != width || texture.getImage().getHeight() != height) {
            int count = Math.multiplyExact(width, height);
            long memory = MemoryUtil.nmemCalloc(count, Integer.BYTES);
            if (memory == 0) throw new OutOfMemoryError("Tritium Music HUD pixels");
            var nativeImage = new NativeImage(NativeImage.Format.RGBA, width, height, false, memory);
            pixels = MemoryUtil.memIntBuffer(memory, count);
            texture = new NativeImageBackedTexture(id::toString, nativeImage);
            client.getTextureManager().registerTexture(id, texture);
        }
        int[] argb = ((DataBufferInt) source.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < argb.length; i++) {
            int pixel = argb[i];
            pixels.put(i, pixel & 0xFF00FF00 | (pixel & 0xFF0000) >>> 16 | (pixel & 0xFF) << 16);
        }
        texture.upload();
        return id;
    }

    @Override
    public void close() {
        if (texture != null) client.getTextureManager().destroyTexture(id);
        texture = null;
        pixels = null;
    }
}
