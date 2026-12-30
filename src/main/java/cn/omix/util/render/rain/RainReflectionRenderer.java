package cn.omix.util.render.rain;

import cn.omix.Client;
import cn.omix.event.impl.Render3DEvent;
import cn.omix.music.TritiumMusic;
import cn.omix.util.render.GlFullscreenPass;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.texture.GlTexture;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.attribute.EnvironmentAttributes;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import static org.lwjgl.opengl.GL33.*;

/** Trace the visible scene at half resolution, then composite only depth-matched samples. */
public final class RainReflectionRenderer implements AutoCloseable {
    private final RainView view = new RainView();
    private final WaterSurfaceDepth water = new WaterSurfaceDepth();
    private final float[] lyricPlanes = new float[32 * 4];
    private final float[] lyricBounds = new float[lyricPlanes.length];
    private RainExposure exposure;
    private int classic, cinematic, composite;
    private int vao, sampler, sceneTarget, reflectionTarget, reflection, wetColumns;
    private int halfWidth, halfHeight;
    private boolean failed, cinematicFailed, lyricsFailed;

    public void invalidateChunk(int cx, int cz) {
        if (exposure != null) exposure.invalidate(cx, cz);
    }

    public void render(ClientWorld world, Camera camera, Render3DEvent event, float rain, RainSurface film) {
        if (failed || !camera.isReady()) return;
        var main = MinecraftClient.getInstance().getFramebuffer();
        var color = RenderSystem.outputColorTextureOverride != null ? RenderSystem.outputColorTextureOverride : main.getColorAttachmentView();
        var depth = RenderSystem.outputDepthTextureOverride != null ? RenderSystem.outputDepthTextureOverride : main.getDepthAttachmentView();
        if (color == null || depth == null || color.baseMipLevel() != 0 || depth.baseMipLevel() != 0
                || !(color.texture() instanceof GlTexture scene) || !(depth.texture() instanceof GlTexture sceneDepth)) return;
        int w = color.getWidth(0), h = color.getHeight(0);
        if (w < 2 || h < 2 || w != depth.getWidth(0) || h != depth.getHeight(0)) return;
        Vec3d origin = camera.getCameraPos();
        if (!view.update(event.getProjectionMatrix(), event.getModelViewMatrix(), origin)) return;

        try {
            if (film != null && !cinematicAvailable()) film = null;
            if (exposure == null) exposure = new RainExposure();
            if (!exposure.update(world, view.eyeX, view.eyeZ, film != null)) return;
            float partial = event.getTickDelta();
            int sky = camera.getEnvironmentAttributeInterpolator().get(EnvironmentAttributes.SKY_COLOR_VISUAL, partial);
            float phase = (world.getTime() % 1200 + partial) / 1200F;
            TritiumMusic.LyricLayer lyrics = null;
            if (!lyricsFailed) {
                try {
                    lyrics = TritiumMusic.reflectLyrics(event);
                } catch (RuntimeException error) {
                    lyricsFailed = true;
                    Client.logger.warn("World lyric reflections unavailable until the world changes or Rain Reflections is toggled", error);
                }
            }
            draw(scene.getGlId(), sceneDepth.getGlId(), w, h, origin, sky, rain, phase, partial, film, lyrics);
        } catch (RuntimeException error) {
            close();
            failed = true;
            Client.logger.warn("Rain Reflections disabled until toggled or the world changes", error);
        }
    }

    private boolean cinematicAvailable() {
        if (cinematic == 0 && !cinematicFailed) {
            try {
                cinematic = traceProgram("cinematic.fsh");
            } catch (RuntimeException error) {
                cinematicFailed = true;
                Client.logger.warn("Cinematic SSR unavailable, using Classic", error);
            }
        }
        return cinematic != 0;
    }

    private void draw(int color, int depth, int w, int h, Vec3d origin, int sky, float rain,
                      float phase, float partial, RainSurface film, TritiumMusic.LyricLayer lyrics) {
        int units = lyrics == null ? 3 : 5;
        try (var state = new GlFullscreenPass(units)) {
            if (vao == 0) initialize();
            if (film == null && classic == 0) classic = traceProgram("reflection.fsh");
            state.configure(vao);
            for (int unit = 0; unit < units; unit++) glBindSampler(unit, sampler);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            resize((w + 1) / 2, (h + 1) / 2);
            if (exposure.dirty) uploadColumns();

            // Use our own FBOs: the game's GL binding can be unrelated to its output textures.
            glBindFramebuffer(GL_FRAMEBUFFER, sceneTarget);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);
            checkTarget();
            if (film != null) depth = water.draw(depth, w, h, exposure, view.viewProjection, origin);
            exposure.dirty = false;

            glBindVertexArray(vao);
            glBindFramebuffer(GL_FRAMEBUFFER, reflectionTarget);
            glViewport(0, 0, halfWidth, halfHeight);
            bind(0, depth);
            bind(1, color);
            bind(2, wetColumns);
            int trace = film == null ? classic : cinematic;
            use(trace, w, h);
            glUniform1i(glGetUniformLocation(trace, "SceneSampler"), 1);
            glUniform1i(glGetUniformLocation(trace, "ExposureSampler"), 2);
            glUniform4f(glGetUniformLocation(trace, "uFrustum"), view.scaleX, view.scaleY, 0, 0);
            var camera = view.camera;
            glUniform3f(glGetUniformLocation(trace, "uWorldX"), camera.m00(), camera.m10(), camera.m20());
            glUniform3f(glGetUniformLocation(trace, "uWorldY"), camera.m01(), camera.m11(), camera.m21());
            glUniform3f(glGetUniformLocation(trace, "uWorldZ"), camera.m02(), camera.m12(), camera.m22());
            glUniform4f(glGetUniformLocation(trace, "uExposure"), (float) (view.eyeX - exposure.minX),
                    (float) view.eyeY, (float) (view.eyeZ - exposure.minZ), RainExposure.SIZE);
            glUniform2f(glGetUniformLocation(trace, "uNoiseOrigin"), wrap(view.eyeX), wrap(view.eyeZ));
            glUniform3f(glGetUniformLocation(trace, "uSky"), (sky >> 16 & 255) / 255F, (sky >> 8 & 255) / 255F, (sky & 255) / 255F);
            glUniform2f(glGetUniformLocation(trace, "uRain"), rain, phase);
            if (film != null) film.upload(trace, view.eyeX, view.eyeY, view.eyeZ, partial);
            uploadLyrics(trace, lyrics);
            glDrawArrays(GL_TRIANGLES, 0, 3);

            glBindFramebuffer(GL_FRAMEBUFFER, sceneTarget);
            glViewport(0, 0, w, h);
            bind(1, reflection);
            use(composite, w, h);
            glUniform1i(glGetUniformLocation(composite, "ReflectionSampler"), 1);
            glUniform1i(glGetUniformLocation(composite, "uCinematic"), film == null ? 0 : 1);
            glUniform2f(glGetUniformLocation(composite, "uReflectionSize"), halfWidth, halfHeight);
            state.enableBlend(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        }
    }

    private void uploadLyrics(int program, TritiumMusic.LyricLayer lyrics) {
        int count = 0;
        if (lyrics != null) {
            // Each animated phrase remains planar, including translations, sweeps and rotated glyphs.
            // Transform local +Z by the same Y(-yaw), X(pitch) rotations used to draw the text.
            var texts = lyrics.frame().texts;
            for (int i = texts.size() - 1; i >= 0 && count < lyricPlanes.length / 4; i--) {
                var text = texts.get(i);
                if (text.glyphs.isEmpty()) continue;
                double yaw = Math.toRadians(text.yaw), pitch = Math.toRadians(text.pitch);
                double sin = Math.sin(yaw), cos = Math.cos(yaw);
                double x = -sin * Math.cos(pitch);
                double y = -Math.sin(pitch);
                double z = cos * Math.cos(pitch);
                double dx = text.x - view.eyeX, dy = text.y - view.eyeY, dz = text.z - view.eyeZ;
                lyricPlanes[count * 4] = (float) x;
                lyricPlanes[count * 4 + 1] = (float) y;
                lyricPlanes[count * 4 + 2] = (float) z;
                lyricPlanes[count * 4 + 3] = (float) (x * dx + y * dy + z * dz);
                // Bloom has no depth. Bound it to its own animated phrase in local right/down coordinates.
                double width = 0, height = 0;
                for (var glyph : text.glyphs) {
                    double radius = glyph.scale * Math.hypot(glyph.width * .5, 5 * glyph.fontScale);
                    width = Math.max(width, Math.abs(glyph.x + glyph.dx + glyph.width * .5) + radius);
                    height = Math.max(height, Math.abs(glyph.y + glyph.dy + 3.5 * glyph.fontScale) + radius);
                }
                lyricBounds[count * 4] = (float) (-cos * dx - sin * dz + lyrics.frame().shakeX * text.scale);
                lyricBounds[count * 4 + 1] = (float) (y * (dz * cos - dx * sin) - dy * Math.cos(pitch)
                        + lyrics.frame().shakeY * text.scale);
                lyricBounds[count * 4 + 2] = (float) (width * text.scale);
                lyricBounds[count * 4 + 3] = (float) (height * text.scale);
                count++;
            }
            bind(3, lyrics.color());
            bind(4, lyrics.depth());
            glUniform1i(glGetUniformLocation(program, "LyricSampler"), 3);
            glUniform1i(glGetUniformLocation(program, "LyricDepthSampler"), 4);
            glUniform1i(glGetUniformLocation(program, "uLyricOcclusion"), lyrics.occluded() ? 1 : 0);
            glUniform4fv(glGetUniformLocation(program, "uLyricPlanes[0]"), lyricPlanes);
            glUniform4fv(glGetUniformLocation(program, "uLyricBounds[0]"), lyricBounds);
        }
        glUniform1i(glGetUniformLocation(program, "uLyricCount"), count);
    }

    private void use(int program, int width, int height) {
        glUseProgram(program);
        glUniform1i(glGetUniformLocation(program, "DepthSampler"), 0);
        glUniform2f(glGetUniformLocation(program, "uDepthProjection"), view.depthA, view.depthB);
        glUniform2f(glGetUniformLocation(program, "uPixel"), 1F / width, 1F / height);
    }

    private void initialize() {
        composite = GlFullscreenPass.program(source("reflection_composite.fsh"));
        vao = glGenVertexArrays();
        sceneTarget = glGenFramebuffers();
        reflectionTarget = glGenFramebuffers();
        reflection = glGenTextures();
        wetColumns = glGenTextures();
        sampler = glGenSamplers();
        glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        bind(2, wetColumns);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RG32F, RainExposure.SIZE, RainExposure.SIZE, 0, GL_RG, GL_FLOAT, 0L);
    }

    private void resize(int width, int height) {
        if (halfWidth == width && halfHeight == height) return;
        bind(1, reflection);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
        glBindFramebuffer(GL_FRAMEBUFFER, reflectionTarget);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, reflection, 0);
        checkTarget();
        halfWidth = width;
        halfHeight = height;
    }

    private void uploadColumns() {
        bind(2, wetColumns);
        int rowLength = glGetInteger(GL_UNPACK_ROW_LENGTH);
        int skipRows = glGetInteger(GL_UNPACK_SKIP_ROWS);
        int skipPixels = glGetInteger(GL_UNPACK_SKIP_PIXELS);
        try {
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, RainExposure.SIZE, RainExposure.SIZE, GL_RG, GL_FLOAT, exposure.columns);
        } finally {
            glPixelStorei(GL_UNPACK_ROW_LENGTH, rowLength);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, skipRows);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, skipPixels);
        }
    }

    private static void checkTarget() {
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Incomplete Rain Reflections framebuffer");
        }
    }

    private static void bind(int unit, int texture) {
        glActiveTexture(GL_TEXTURE0 + unit);
        glBindTexture(GL_TEXTURE_2D, texture);
    }

    private static float wrap(double position) {
        return (float) (position - Math.floor(position / 1024.0) * 1024.0);
    }

    private static int traceProgram(String name) {
        return GlFullscreenPass.program(source(name).replace("#include \"trace.glsl\"", source("trace.glsl")));
    }

    static String source(String name) {
        try (var stream = RainReflectionRenderer.class.getResourceAsStream("/assets/omix/shaders/rain/" + name)) {
            if (stream == null) throw new IllegalStateException("Missing rain shader " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    @Override
    public void close() {
        water.close();
        if (reflectionTarget != 0) glDeleteFramebuffers(reflectionTarget);
        if (sceneTarget != 0) glDeleteFramebuffers(sceneTarget);
        if (reflection != 0) glDeleteTextures(reflection);
        if (wetColumns != 0) glDeleteTextures(wetColumns);
        if (sampler != 0) glDeleteSamplers(sampler);
        if (vao != 0) glDeleteVertexArrays(vao);
        if (classic != 0) glDeleteProgram(classic);
        if (cinematic != 0) glDeleteProgram(cinematic);
        if (composite != 0) glDeleteProgram(composite);
        reflectionTarget = sceneTarget = reflection = wetColumns = sampler = vao = 0;
        classic = cinematic = composite = halfWidth = halfHeight = 0;
        exposure = null;
        lyricsFailed = cinematicFailed = failed = false;
    }
}
