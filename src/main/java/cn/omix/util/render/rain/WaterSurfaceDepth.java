package cn.omix.util.render.rain;

import cn.omix.util.render.GlFullscreenPass;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import static org.lwjgl.opengl.GL33.*;

/** Translucent water may only leave the riverbed in world depth. Fill in the surface on a private copy. */
final class WaterSurfaceDepth implements AutoCloseable {
    private final float[] matrix = new float[16];
    private int framebuffer, depth, program, vao, buffer, width, height;

    int draw(int sceneDepth, int w, int h, RainExposure exposure, Matrix4f viewProjection, Vec3d origin) {
        if (!exposure.spans.hasRemaining()) return sceneDepth;
        if (program == 0 || exposure.dirty) upload(exposure);

        // The caller's scene framebuffer is bound for reading. Only attach its depth for the copy.
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, depth);
        if (width != w || height != h) {
            glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, w, h, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, 0L);
            width = w;
            height = h;
        }
        glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, sceneDepth, 0);
        glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
        glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, 0, 0);

        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
        glReadBuffer(GL_NONE);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, depth, 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return sceneDepth;
        glViewport(0, 0, w, h);
        glUseProgram(program);
        glUniformMatrix4fv(glGetUniformLocation(program, "uViewProjection"), false, viewProjection.get(matrix));
        glUniform3f(glGetUniformLocation(program, "uOrigin"), (float) (exposure.minX - origin.x),
                (float) -origin.y, (float) (exposure.minZ - origin.z));
        glBindVertexArray(vao);
        int previousDepthFunc = glGetInteger(GL_DEPTH_FUNC);
        try {
            glEnable(GL_DEPTH_TEST);
            glDepthMask(true);
            glDepthFunc(GL_LESS);
            glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, exposure.spans.remaining() / 4);
        } finally {
            glDepthFunc(previousDepthFunc);
            glDepthMask(false);
            glDisable(GL_DEPTH_TEST);
        }
        return depth;
    }

    private void upload(RainExposure exposure) {
        int previousBuffer = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        try {
            if (program == 0) {
                program = GlFullscreenPass.program(RainReflectionRenderer.source("water_depth.vsh"),
                        "#version 330 core\nvoid main() {}");
                depth = glGenTextures();
                framebuffer = glGenFramebuffers();
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
                glDrawBuffer(GL_NONE);
                vao = glGenVertexArrays();
                buffer = glGenBuffers();
                glBindVertexArray(vao);
                glBindBuffer(GL_ARRAY_BUFFER, buffer);
                glEnableVertexAttribArray(0);
                glVertexAttribIPointer(0, 4, GL_INT, 0, 0L);
                glVertexAttribDivisor(0, 1);
            } else {
                glBindBuffer(GL_ARRAY_BUFFER, buffer);
            }
            glBufferData(GL_ARRAY_BUFFER, exposure.spans, GL_DYNAMIC_DRAW);
        } finally {
            glBindBuffer(GL_ARRAY_BUFFER, previousBuffer);
        }
    }

    @Override
    public void close() {
        if (framebuffer != 0) glDeleteFramebuffers(framebuffer);
        if (depth != 0) glDeleteTextures(depth);
        if (buffer != 0) glDeleteBuffers(buffer);
        if (vao != 0) glDeleteVertexArrays(vao);
        if (program != 0) glDeleteProgram(program);
        framebuffer = depth = buffer = vao = program = width = height = 0;
    }
}
