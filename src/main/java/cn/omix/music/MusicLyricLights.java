package cn.omix.music;

import cn.omix.Client;
import cn.omix.event.impl.Render3DEvent;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.LightType;
import tritium.minecraft.protocol.HudConfig;
import tritium.minecraft.runtime.lyric.WorldLyricScene;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Both lighting backends use the same emitting parts of the current lyric and its fading predecessor. */
final class MusicLyricLights implements AutoCloseable {
    static final int MAX_LIGHTS = 12;
    private static final int PER_LINE = 6;

    record Source(double x, double y, double z, int rgb, double alpha, BlockPos block) {}

    private final LyricBlockLights blocks = new LyricBlockLights();
    private final LyricColoredLights colored = new LyricColoredLights();
    private final List<Source> sources = new ArrayList<>(MAX_LIGHTS);
    private final Bin[] bins = new Bin[PER_LINE];
    private BooleanSupplier shaderPack;
    private boolean failed;

    MusicLyricLights() {
        for (int i = 0; i < bins.length; i++) bins[i] = new Bin();
    }

    void render(ClientWorld world, Render3DEvent event, WorldLyricScene.Frame frame,
                WorldLyricScene.Camera camera, HudConfig.WorldLyrics options) {
        if (!options.dynamicLighting || !options.glow || options.glowStrength <= 0) {
            close();
            return;
        }
        if (failed) return;
        try {
            if (shaderPack == null) shaderPack = findShaderPack();
            var blockLight = shaderPack.getAsBoolean() ? world.getLightingProvider().get(LightType.BLOCK) : null;
            if (blockLight != null) colored.close();
            else blocks.clear();

            // Keep the fast animation on the GPU. Only change terrain lighting at most ten times a second.
            long now = System.nanoTime();
            if (blockLight != null && !frame.texts.isEmpty() && !blocks.ready(blockLight, now)) return;
            sources.clear();
            for (int i = frame.texts.size() - 1; i >= 0 && sources.size() < MAX_LIGHTS; i--) {
                collect(world, frame.texts.get(i), frame, options.glowColor);
            }
            if (blockLight != null) {
                blocks.update(blockLight, sources, options.glowStrength, now);
            } else if (!sources.isEmpty()) {
                colored.draw(event, camera, sources, options);
            }
        } catch (RuntimeException | LinkageError error) {
            close();
            failed = true;
            Client.logger.warn("World lyric lighting disabled until toggled or the world changes", error);
        }
    }

    // Iris is optional. Check its live pipeline, including pack disable/reload and compilation failures.
    private static BooleanSupplier findShaderPack() {
        if (!FabricLoader.getInstance().isModLoaded("iris")) return () -> false;
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object iris = api.getMethod("getInstance").invoke(null);
            var inUse = api.getMethod("isShaderPackInUse");
            return () -> {
                try {
                    return Boolean.TRUE.equals(inUse.invoke(iris));
                } catch (ReflectiveOperationException error) {
                    throw new IllegalStateException("Cannot read Iris shader pack state", error);
                }
            };
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Cannot access Iris API", error);
        }
    }

    private void collect(ClientWorld world, WorldLyricScene.Text text, WorldLyricScene.Frame frame, String color) {
        if (text.glyphs.isEmpty()) return;
        double halfWidth = 0;
        for (var glyph : text.glyphs) {
            halfWidth = Math.max(halfWidth, Math.max(-glyph.x, glyph.x + glyph.width));
        }
        if (halfWidth <= 0) return;
        int count = Math.clamp((int) Math.ceil(2 * halfWidth * text.scale / 2.5), 1, PER_LINE);
        for (int i = 0; i < count; i++) bins[i].reset();
        for (var glyph : text.glyphs) {
            double alpha = glyph.glowAlpha;
            var sweep = glyph.sweep;
            if (sweep != null) {
                double fraction = sweep.cut() > 0 ? sweep.cut() : .5;
                alpha *= sweep.startAlpha() * fraction + sweep.endAlpha() * (1 - fraction);
            }
            if (alpha <= .02) continue;
            double x = glyph.x + glyph.width * .5;
            int index = Math.clamp((int) ((x + halfWidth) * count / (2 * halfWidth)), 0, count - 1);
            bins[index].add(x + glyph.dx, glyph.y + 3.5 * glyph.fontScale + glyph.dy, glyph.color, alpha);
        }

        // Same local right/up axes, scale and shake as MusicWorldLyrics.drawText.
        double yaw = Math.toRadians(text.yaw), pitch = Math.toRadians(text.pitch);
        double sin = Math.sin(yaw), cos = Math.cos(yaw);
        for (int i = 0; i < count && sources.size() < MAX_LIGHTS; i++) {
            Bin bin = bins[i];
            if (bin.weight == 0) continue;
            double right = (bin.x / bin.weight + frame.shakeX) * text.scale;
            double up = -(bin.y / bin.weight + frame.shakeY) * text.scale;
            double x = text.x - cos * right - sin * Math.sin(pitch) * up;
            double y = text.y + Math.cos(pitch) * up;
            double z = text.z - sin * right + cos * Math.sin(pitch) * up;
            var pos = BlockPos.ofFloored(x, y, z);
            var chunk = world.getChunkAsView(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || world.isOutOfHeightLimit(pos) || chunk.getBlockState(pos).getOpacity() >= 15) continue;
            sources.add(new Source(x, y, z, bin.tint(color), bin.peak, pos));
        }
    }

    /** A long line lights several spots. More glyphs in one spot must not multiply its intensity. */
    private static final class Bin {
        double weight, x, y, r, g, b, peak;

        void reset() { weight = x = y = r = g = b = peak = 0; }

        void add(double cx, double cy, int rgb, double alpha) {
            weight += alpha;
            peak = Math.max(peak, alpha);
            x += cx * alpha;
            y += cy * alpha;
            r += (rgb >> 16 & 255) * alpha;
            g += (rgb >> 8 & 255) * alpha;
            b += (rgb & 255) * alpha;
        }

        int tint(String color) {
            return switch (color) {
                case "Pink" -> 0xff619e;
                case "Blue" -> 0x52a8ff;
                case "Gold" -> 0xffbd4d;
                default -> (int) Math.round(r / weight) << 16 | (int) Math.round(g / weight) << 8 | (int) Math.round(b / weight);
            };
        }
    }

    @Override public void close() {
        blocks.clear();
        colored.close();
        sources.clear();
        failed = false;
    }
}
