package cn.omix.music;

import cn.omix.util.render.GlFullscreenPass;
import tritium.minecraft.protocol.HudConfig;

import static org.lwjgl.opengl.GL33.*;

/** Add bloom after world rendering, independently of the active shader pack's bloom pipeline. */
final class MusicWorldLyricsGlow implements AutoCloseable {
    private static final int LEVELS = 7;
    private static final String DOWN = """
            #version 330 core
            uniform sampler2D source;
            in vec2 uv;
            out vec4 color;
            void main() {
                vec2 t = 1.0 / vec2(textureSize(source, 0));
                vec4 c = texture(source, uv) * 4.0;
                c += texture(source, uv - t);
                c += texture(source, uv + t);
                c += texture(source, uv + vec2(t.x, -t.y));
                c += texture(source, uv + vec2(-t.x, t.y));
                color = c / 8.0;
            }
            """;
    private static final String UP = """
            #version 330 core
            uniform sampler2D source;
            uniform float intensity;
            in vec2 uv;
            out vec4 color;
            void main() {
                vec2 t = 1.0 / vec2(textureSize(source, 0));
                vec4 c = texture(source, uv + vec2(-2.0 * t.x, 0.0));
                c += texture(source, uv + vec2(2.0 * t.x, 0.0));
                c += texture(source, uv + vec2(0.0, -2.0 * t.y));
                c += texture(source, uv + vec2(0.0, 2.0 * t.y));
                c += texture(source, uv + vec2(-t.x, t.y)) * 2.0;
                c += texture(source, uv + t) * 2.0;
                c += texture(source, uv + vec2(t.x, -t.y)) * 2.0;
                c += texture(source, uv - t) * 2.0;
                color = c / 12.0 * intensity;
            }
            """;
    private static final String COMPOSITE = """
            #version 330 core
            uniform sampler2D source;
            uniform vec3 tint;
            uniform float exposure;
            in vec2 uv;
            out vec4 color;
            void main() {
                vec4 bloom = texture(source, uv);
                // Presets use glyph coverage so e.g. blue still glows behind red text.
                vec3 energy = tint.r < 0.0 ? bloom.rgb : bloom.a * tint;
                color = vec4(1.0 - exp(-energy * exposure), 0.0);
            }
            """;

    private final int[] levels = new int[LEVELS];
    private int down, up, composite, vao, framebuffer, sampler;
    private int width, height;

    void apply(int mask, int target, int width, int height, HudConfig.WorldLyrics settings, boolean reflectGlow) {
        try (var state = new GlFullscreenPass()) {
            if (vao == 0) initialize();
            state.configure(vao);
            glBindSampler(0, sampler);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            if (this.width != width || this.height != height) resize(width, height);

            // Fade in the broadest level continuously as the radius increases.
            double radius = 2 + settings.glowRadius * (LEVELS - 2);
            int count = (int) Math.ceil(radius);
            glUseProgram(down);
            for (int i = 0; i < count; i++) {
                draw(i == 0 ? mask : levels[i - 1], levels[i], i + 1);
            }

            state.enableBlend(GL_ONE, GL_ONE, GL_ONE, GL_ONE);
            glUseProgram(up);
            int intensity = glGetUniformLocation(up, "intensity");
            for (int i = count - 2; i >= 0; i--) {
                glUniform1f(intensity, .9f * (float) Math.min(1, radius - i - 1));
                draw(levels[i + 1], levels[i], i + 1);
            }

            glUseProgram(composite);
            int tint = glGetUniformLocation(composite, "tint");
            switch (settings.glowColor) {
                case "Pink" -> glUniform3f(tint, 1, .38f, .62f);
                case "Blue" -> glUniform3f(tint, .32f, .66f, 1);
                case "Gold" -> glUniform3f(tint, 1, .74f, .3f);
                default -> glUniform3f(tint, -1, -1, -1);
            }
            glUniform1f(glGetUniformLocation(composite, "exposure"), (float) settings.glowStrength * 3);
            // Shader packs may use destination alpha for their own effects.
            glColorMaski(0, true, true, true, false);
            try {
                draw(levels[0], target, 0);
                if (reflectGlow) {
                    // The bloom pyramid no longer needs its input. Reuse that texture for the SSR layer.
                    glColorMaski(0, true, true, true, true);
                    glDisablei(GL_BLEND, 0);
                    draw(levels[0], mask, 0);
                }
            } finally {
                attach(0);
            }
        }
    }

    private void initialize() {
        down = GlFullscreenPass.program(DOWN);
        up = GlFullscreenPass.program(UP);
        composite = GlFullscreenPass.program(COMPOSITE);
        vao = glGenVertexArrays();
        framebuffer = glGenFramebuffers();
        sampler = glGenSamplers();
        glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glGenTextures(levels);
    }

    private void resize(int width, int height) {
        this.width = width;
        this.height = height;
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        for (int texture : levels) {
            width = Math.max(1, width / 2);
            height = Math.max(1, height / 2);
            glBindTexture(GL_TEXTURE_2D, texture);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, width, height, 0, GL_RGBA, GL_FLOAT, 0L);
            attach(texture);
            if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
                if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                    throw new IllegalStateException("Incomplete world lyric glow framebuffer");
                }
            }
        }
    }

    private void draw(int input, int output, int shift) {
        attach(output);
        if (shift == 0 && glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Incompatible world lyric output attachment");
        }
        glViewport(0, 0, Math.max(1, width >> shift), Math.max(1, height >> shift));
        glBindTexture(GL_TEXTURE_2D, input);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    private static void attach(int texture) {
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
    }

    @Override
    public void close() {
        if (vao != 0) {
            glDeleteTextures(levels);
            glDeleteSamplers(sampler);
            glDeleteFramebuffers(framebuffer);
            glDeleteVertexArrays(vao);
        }
        if (down != 0) glDeleteProgram(down);
        if (up != 0) glDeleteProgram(up);
        if (composite != 0) glDeleteProgram(composite);
        down = up = composite = vao = width = height = 0;
    }
}
