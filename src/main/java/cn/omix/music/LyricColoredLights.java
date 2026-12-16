package cn.omix.music;

import cn.omix.event.impl.Render3DEvent;
import cn.omix.util.render.GlFullscreenPass;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.GlTexture;
import org.joml.Matrix4f;
import tritium.minecraft.protocol.HudConfig;
import tritium.minecraft.runtime.lyric.WorldLyricScene;

import java.util.List;

import static cn.omix.music.MusicLyricLights.MAX_LIGHTS;
import static org.lwjgl.opengl.GL33.*;

/** Shade world surfaces from the scene depth before drawing the lyrics and their bloom. */
final class LyricColoredLights implements AutoCloseable {
    private static final String FRAGMENT = """
            #version 330 core
            uniform sampler2D sceneDepth;
            uniform sampler2D sceneColor;
            uniform mat4 inverseViewProjection;
            uniform int lightCount;
            uniform vec3 positions[MAX_LIGHTS];
            uniform vec4 colors[MAX_LIGHTS];
            uniform float radius;
            uniform float strength;
            in vec2 uv;
            out vec4 color;

            void main() {
                ivec2 pixel = ivec2(gl_FragCoord.xy);
                float depth = texelFetch(sceneDepth, pixel, 0).r;
                vec4 point = inverseViewProjection * vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
                vec3 pos = point.xyz / point.w;
                vec3 normal = normalize(cross(dFdx(pos), dFdy(pos)));
                if (depth >= 1.0 || depth <= 0.0) discard;

                vec3 sum = vec3(0.0);
                float total = 0.0, peak = 0.0;
                for (int i = 0; i < lightCount; ++i) {
                    vec3 delta = positions[i] - pos;
                    float d2 = dot(delta, delta);
                    if (d2 >= radius * radius) continue;
                    float facing = dot(normal, delta) * inversesqrt(max(d2, 1e-6));
                    if (facing <= 0.0) continue;
                    // A soft source about 1.5 blocks across, with a smooth cutoff at the user radius.
                    float q = d2 / (radius * radius);
                    float window = 1.0 - q * q;
                    float weight = colors[i].a * facing * window * window / (1.0 + d2 / 2.25);
                    sum += colors[i].rgb * weight;
                    total += weight;
                    peak = max(peak, weight);
                }
                if (total <= 0.0) discard;
                // Modulate the existing texture. Bright surfaces need much less extra exposure than shadows.
                vec3 base = texelFetch(sceneColor, pixel, 0).rgb;
                float luma = dot(base, vec3(0.2126, 0.7152, 0.0722));
                float exposure = 20.0 * strength / (1.0 + strength);
                vec3 incident = (sum / total) * (peak * exposure / (1.0 + 36.0 * luma * luma));
                vec3 reflected = base * incident;
                // Roll off highlights without clipping the individual channels to white.
                color = vec4((base + reflected) / (1.0 + reflected), 0.0);
            }
            """.replace("MAX_LIGHTS", Integer.toString(MAX_LIGHTS));

    private final float[] positions = new float[MAX_LIGHTS * 3];
    private final float[] colors = new float[MAX_LIGHTS * 4];
    private final float[] inverse = new float[16];
    private int program, vao, framebuffer, sampler, sceneColor;
    private int sceneWidth, sceneHeight;

    void draw(Render3DEvent event, WorldLyricScene.Camera camera,
              List<MusicLyricLights.Source> lights, HudConfig.WorldLyrics options) {
        var main = MinecraftClient.getInstance().getFramebuffer();
        var target = RenderSystem.outputColorTextureOverride != null ? RenderSystem.outputColorTextureOverride : main.getColorAttachmentView();
        var depth = RenderSystem.outputDepthTextureOverride != null ? RenderSystem.outputDepthTextureOverride : main.getDepthAttachmentView();
        if (target == null || depth == null || target.baseMipLevel() != 0 || depth.baseMipLevel() != 0
                || !(target.texture() instanceof GlTexture dst) || !(depth.texture() instanceof GlTexture src)
                || target.getWidth(0) != depth.getWidth(0) || target.getHeight(0) != depth.getHeight(0)) return;

        new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix()).invert().get(inverse);
        for (int i = 0; i < lights.size(); i++) {
            var light = lights.get(i);
            positions[i * 3] = (float) (light.x() - camera.x);
            positions[i * 3 + 1] = (float) (light.y() - camera.y);
            positions[i * 3 + 2] = (float) (light.z() - camera.z);
            colors[i * 4] = (light.rgb() >> 16 & 255) / 255f;
            colors[i * 4 + 1] = (light.rgb() >> 8 & 255) / 255f;
            colors[i * 4 + 2] = (light.rgb() & 255) / 255f;
            colors[i * 4 + 3] = (float) light.alpha();
        }
        shade(dst.getGlId(), src.getGlId(), target.getWidth(0), target.getHeight(0), lights.size(), options);
    }

    private void shade(int target, int depth, int width, int height, int count, HudConfig.WorldLyrics options) {
        try (var state = new GlFullscreenPass()) {
            if (program == 0) initialize();
            state.configure(vao);
            glColorMaski(0, true, true, true, false);
            glBindSampler(0, sampler);
            glBindTexture(GL_TEXTURE_2D, depth);
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glActiveTexture(GL_TEXTURE1);
            int previousTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
            int previousSampler = glGetInteger(GL_SAMPLER_BINDING);
            try {
                // A color-only FBO keeps the sampled world depth out of the draw attachments.
                glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target, 0);
                if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                    throw new IllegalStateException("Incomplete world lyric lighting framebuffer");
                }
                // Snapshot the unlit scene before drawing into it. Sampling the live attachment is undefined.
                glBindSampler(1, sampler);
                glBindTexture(GL_TEXTURE_2D, sceneColor);
                if (width != sceneWidth || height != sceneHeight) {
                    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
                    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
                    sceneWidth = width;
                    sceneHeight = height;
                }
                glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
                glViewport(0, 0, width, height);
                glUseProgram(program);
                glUniform1i(glGetUniformLocation(program, "sceneColor"), 1);
                glUniformMatrix4fv(glGetUniformLocation(program, "inverseViewProjection"), false, inverse);
                glUniform1i(glGetUniformLocation(program, "lightCount"), count);
                glUniform3fv(glGetUniformLocation(program, "positions"), positions);
                glUniform4fv(glGetUniformLocation(program, "colors"), colors);
                glUniform1f(glGetUniformLocation(program, "radius"), (float) options.lightRadius);
                glUniform1f(glGetUniformLocation(program, "strength"), (float) options.glowStrength);
                glDrawArrays(GL_TRIANGLES, 0, 3);
            } finally {
                glBindTexture(GL_TEXTURE_2D, previousTexture);
                glBindSampler(1, previousSampler);
                glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
            }
        }
    }

    private void initialize() {
        program = GlFullscreenPass.program(FRAGMENT);
        vao = glGenVertexArrays();
        framebuffer = glGenFramebuffers();
        sceneColor = glGenTextures();
        sampler = glGenSamplers();
        glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    }

    @Override public void close() {
        if (program == 0) return;
        glDeleteTextures(sceneColor);
        glDeleteSamplers(sampler);
        glDeleteFramebuffers(framebuffer);
        glDeleteVertexArrays(vao);
        glDeleteProgram(program);
        program = sceneWidth = sceneHeight = 0;
    }
}
