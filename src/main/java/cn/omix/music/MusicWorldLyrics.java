package cn.omix.music;

import cn.omix.event.impl.Render3DEvent;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import com.mojang.blaze3d.textures.FilterMode;
import org.joml.Matrix4f;
import tritium.minecraft.protocol.HudConfig;
import tritium.minecraft.protocol.PlaybackState;
import tritium.minecraft.runtime.lyric.WorldLyricScene;

import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Adapts the original 3D lyric scene to Minecraft's text layers and camera matrices. */
final class MusicWorldLyrics implements AutoCloseable {
    private static final int FULL_LIGHT = LightmapTextureManager.MAX_LIGHT_COORDINATE;
    private final MinecraftClient client;
    private final SmoothFont font;
    private final WorldLyricScene scene;
    private boolean smooth = true;

    MusicWorldLyrics(MinecraftClient client) {
        this.client = client;
        font = new SmoothFont(client);
        scene = new WorldLyricScene(text -> smooth ? font.width(text) : client.textRenderer.getWidth(text));
    }

    void render(Render3DEvent event, PlaybackState.Track track, PlaybackState state, HudConfig.Module config) {
        if (client.world == null || client.player == null) return;
        if (smooth != config.world.smoothFont) {
            smooth = config.world.smoothFont;
            scene.reset();
        }
        var view = lyricCamera(client.gameRenderer.getCamera().getCameraPos(), event.getModelViewMatrix());
        Matrix4f projection = event.getProjectionMatrix();
        view.verticalFov = Math.toDegrees(2 * Math.atan(1 / Math.abs(projection.m11())));
        view.aspect = Math.abs(projection.m11() / projection.m00());
        view.worldIdentity = client.world;
        var frame = scene.update(track, state.positionMillis, state.playing && !state.paused, config, view, System.nanoTime());

        MatrixStack matrices = event.getMatrixStack();
        matrices.push();
        try {
            for (var text : frame.texts) {
                matrices.push();
                matrices.translate(text.x - view.x, text.y - view.y, text.z - view.z);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((float) -text.yaw));
                matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees((float) text.pitch));
                matrices.scale((float) -text.scale, (float) -text.scale, (float) text.scale);
                for (var glyph : text.glyphs) {
                    matrices.push();
                    double cx = glyph.x + glyph.width / 2;
                    double cy = glyph.y + 3.5 * glyph.fontScale;
                    matrices.translate(cx + glyph.dx, cy + glyph.dy, 0);
                    matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) glyph.rotation));
                    matrices.scale((float) glyph.scale, (float) glyph.scale, 1);
                    matrices.translate(glyph.x - cx, glyph.y - cy, 0);
                    matrices.scale((float) glyph.fontScale, (float) glyph.fontScale, 1);
                    drawGlyph(glyph, config.world, matrices.peek().getPositionMatrix(), event.getConsumers());
                    matrices.pop();
                }
                matrices.pop();
            }
            if (smooth) font.flush();
        } finally {
            matrices.pop();
        }
    }

    static WorldLyricScene.Camera lyricCamera(Vec3d origin, Matrix4f modelView) {
        var view = new WorldLyricScene.Camera();
        view.x = view.eyeX = origin.x;
        view.y = view.eyeY = origin.y;
        view.z = view.eyeZ = origin.z;

        // The rendered forward vector is the negated third row. At vertical pitch, use camera right for yaw.
        double horizontal = Math.hypot(modelView.m02(), modelView.m22());
        view.yaw = Math.toDegrees(horizontal < 1e-6
                ? Math.atan2(-modelView.m20(), -modelView.m00())
                : Math.atan2(modelView.m02(), -modelView.m22()));
        view.pitch = Math.toDegrees(Math.atan2(modelView.m12(), horizontal));
        return view;
    }

    private void drawGlyph(WorldLyricScene.Glyph glyph, HudConfig.WorldLyrics options, Matrix4f matrix,
                           VertexConsumerProvider consumers) {
        if (glyph.alpha < .02 || Character.isWhitespace(glyph.character)) return;
        if (options.glow && options.glowStrength > 0) {
            int rgb = switch (options.glowColor) {
                case "Pink" -> 0xFF669E;
                case "Blue" -> 0x67B5FF;
                case "Gold" -> 0xFFD471;
                default -> glyph.color;
            };
            for (int ring = 2; ring >= 1; ring--) {
                float radius = (float) ((.35 + options.glowRadius * 1.7) * ring);
                int color = color(rgb, glyph.alpha * Math.min(.22, options.glowStrength * .085) / ring);
                for (int side = 0; side < 8; side++) {
                    double angle = side * Math.PI / 4;
                    draw(glyph.character, radius * (float) Math.cos(angle), radius * (float) Math.sin(angle),
                            color, false, matrix, consumers);
                }
            }
        }
        if (smooth) draw(glyph.character, .6f, .6f, color(0, glyph.alpha * .45), false, matrix, consumers);
        draw(glyph.character, 0, 0, color(glyph.color, glyph.alpha), !smooth, matrix, consumers);
    }

    private void draw(char glyph, float x, float y, int color, boolean shadow,
                      Matrix4f matrix, VertexConsumerProvider consumers) {
        if (smooth) font.draw(glyph, x, y + 7.6f, color, matrix, consumers);
        else client.textRenderer.draw(String.valueOf(glyph), x, y, color, shadow, matrix, consumers,
                TextRenderer.TextLayerType.SEE_THROUGH, 0, FULL_LIGHT);
    }

    private static int color(int rgb, double alpha) {
        return (int) (Math.clamp(alpha, 0, 1) * 255) << 24 | rgb & 0xFFFFFF;
    }

    void reset() { scene.reset(); }
    @Override public void close() { reset(); font.close(); }

    private static final class SmoothFont implements AutoCloseable {
        private static final int PAGE_SIZE = 1024;
        private static final float SCALE = 10f / 48;
        private static final FontRenderContext FRC = new FontRenderContext(null, true, true);
        private final MinecraftClient client;
        private final ArrayList<Font> fonts = new ArrayList<>();
        private final Map<Character, Glyph> glyphs = new HashMap<>();
        private final ArrayList<Page> pages = new ArrayList<>();

        SmoothFont(MinecraftClient client) {
            this.client = client;
            var available = java.util.Set.of(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(Locale.ENGLISH));
            for (String family : new String[]{"Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Yu Gothic UI",
                    "Meiryo UI", "Meiryo", "Malgun Gothic", "Noto Sans CJK SC", "Source Han Sans SC", "SimHei",
                    "MS Gothic", "Segoe UI Symbol", "Segoe UI", "Arial Unicode MS"}) {
                if (available.contains(family)) fonts.add(new Font(family, Font.PLAIN, 48));
            }
            fonts.add(new Font("Dialog", Font.PLAIN, 48));
        }

        double width(String text) {
            double result = 0;
            for (int i = 0; i < text.length(); i++) result += glyph(text.charAt(i)).advance * SCALE;
            return result;
        }

        void draw(char character, float x, float baseline, int color, Matrix4f matrix, VertexConsumerProvider consumers) {
            Glyph glyph = glyph(character);
            if (glyph.page == null) return;
            float left = x + glyph.left * SCALE, top = baseline + glyph.top * SCALE;
            float right = left + glyph.width * SCALE, bottom = top + glyph.height * SCALE;
            float u0 = glyph.x / (float) PAGE_SIZE, v0 = glyph.y / (float) PAGE_SIZE;
            float u1 = (glyph.x + glyph.width) / (float) PAGE_SIZE;
            float v1 = (glyph.y + glyph.height) / (float) PAGE_SIZE;
            var vertices = consumers.getBuffer(RenderLayers.textSeeThrough(glyph.page.id));
            vertex(vertices, matrix, left, top, u0, v0, color);
            vertex(vertices, matrix, left, bottom, u0, v1, color);
            vertex(vertices, matrix, right, bottom, u1, v1, color);
            vertex(vertices, matrix, right, top, u1, v0, color);
        }

        private static void vertex(VertexConsumer buffer, Matrix4f matrix, float x, float y, float u, float v, int color) {
            buffer.vertex(matrix, x, y, 0).color(color).texture(u, v).light(FULL_LIGHT);
        }

        private Glyph glyph(char character) {
            return glyphs.computeIfAbsent(character, this::rasterize);
        }

        private Glyph rasterize(char character) {
            Font font = fonts.stream().filter(candidate -> candidate.canDisplay(character)).findFirst().orElse(fonts.getLast());
            var vector = font.createGlyphVector(FRC, new char[]{character});
            float advance = vector.getGlyphMetrics(0).getAdvanceX();
            Rectangle2D bounds = vector.getVisualBounds();
            if (bounds.isEmpty()) return new Glyph(null, 0, 0, 0, 0, 0, 0, advance);
            int left = (int) Math.floor(bounds.getX()) - 1, top = (int) Math.floor(bounds.getY()) - 1;
            int width = (int) Math.ceil(bounds.getMaxX()) + 1 - left, height = (int) Math.ceil(bounds.getMaxY()) + 1 - top;
            var bitmap = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
            var graphics = bitmap.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setColor(Color.WHITE);
            graphics.drawGlyphVector(vector, -left, -top);
            graphics.dispose();

            Page page = pages.isEmpty() ? newPage() : pages.getLast();
            if (page.x + width + 1 >= PAGE_SIZE) {
                page.x = 1;
                page.y += page.row + 1;
                page.row = 0;
            }
            if (page.y + height + 1 >= PAGE_SIZE) page = newPage();
            Glyph result = new Glyph(page, page.x, page.y, width, height, left, top, advance);
            var image = page.texture.getImage();
            var raster = bitmap.getRaster();
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                int coverage = raster.getSample(x, y, 0);
                image.setColorArgb(page.x + x, page.y + y, coverage << 24 | 0xFFFFFF);
            }
            page.x += width + 1;
            page.row = Math.max(page.row, height);
            page.dirty = true;
            return result;
        }

        private Page newPage() {
            Identifier id = Identifier.of("omix", "tritium_music/world_lyrics/" + pages.size());
            NativeImageBackedTexture texture = new NativeImageBackedTexture(id::toString, PAGE_SIZE, PAGE_SIZE, true) {
                { sampler = RenderSystem.getSamplerCache().getRepeated(FilterMode.LINEAR); }
            };
            client.getTextureManager().registerTexture(id, texture);
            Page page = new Page(id, texture);
            pages.add(page);
            return page;
        }

        void flush() {
            for (var page : pages) {
                if (!page.dirty) continue;
                page.texture.upload();
                page.dirty = false;
            }
        }

        @Override
        public void close() {
            for (var page : pages) client.getTextureManager().destroyTexture(page.id);
            pages.clear();
            glyphs.clear();
        }

        private static final class Page {
            final Identifier id;
            final NativeImageBackedTexture texture;
            int x = 1, y = 1, row;
            boolean dirty;

            Page(Identifier id, NativeImageBackedTexture texture) {
                this.id = id;
                this.texture = texture;
            }
        }

        private record Glyph(Page page, int x, int y, int width, int height, int left, int top, float advance) { }
    }
}
