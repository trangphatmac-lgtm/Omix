package cn.omix.music;

import cn.omix.Client;
import cn.omix.event.impl.Render3DEvent;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.texture.GlTexture;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.function.BooleanBiFunction;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.WorldView;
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
    private final MusicWorldLyricsGlow glow = new MusicWorldLyricsGlow();
    private final MusicLyricLights lights = new MusicLyricLights();
    private SimpleFramebuffer mask;
    private boolean glowFailed;
    private boolean smooth = true;
    private Prepared prepared;

    private record Prepared(Render3DEvent event, WorldLyricScene.Frame frame, WorldLyricScene.Camera view,
                            boolean occluded) {}

    MusicWorldLyrics(MinecraftClient client) {
        this.client = client;
        font = new SmoothFont(client);
        scene = new WorldLyricScene(text -> smooth ? font.width(text) : client.textRenderer.getWidth(text));
    }

    // Rain can request the glyphs before the normal world-lyrics event. Advance the timeline only once.
    boolean drawPrepared(Render3DEvent event) {
        Prepared current = prepared;
        prepared = null;
        if (current == null || current.event != event) return false;
        drawText(event, current.frame, current.view, current.occluded, false);
        return true;
    }

    TritiumMusic.LyricLayer render(Render3DEvent event, PlaybackState.Track track, PlaybackState state,
                                    HudConfig.Module config, boolean reflection) {
        if (client.world == null || client.player == null) {
            reset();
            return null;
        }
        if (smooth != config.world.smoothFont) {
            smooth = config.world.smoothFont;
            scene.reset();
        }
        var camera = client.gameRenderer.getCamera();
        var view = lyricCamera(camera.getCameraPos(), event.getModelViewMatrix());
        // The third-person camera orbits vertically with pitch. Keep the render origin separate from eye height.
        if (config.world.yawOnly && camera.isThirdPerson() && camera.getFocusedEntity() != null) {
            view.eyeY = camera.getFocusedEntity().getCameraPosVec(camera.getLastTickProgress()).y;
        }
        Matrix4f projection = event.getProjectionMatrix();
        view.verticalFov = Math.toDegrees(2 * Math.atan(1 / Math.abs(projection.m11())));
        view.aspect = Math.abs(projection.m11() / projection.m00());
        view.worldIdentity = client.world;
        if (config.world.blockOcclusion) view.space = new BlockSpace(client.world);
        var frame = scene.update(track, state, config, view, System.nanoTime());

        var options = config.world;
        if (reflection) prepared = new Prepared(event, frame, view, options.blockOcclusion);
        lights.render(client.world, event, frame, view, options);
        boolean showGlow = options.glow && options.glowStrength > 0;
        if (!showGlow) {
            glowFailed = false;
            if (!reflection) releaseGlow();
            else glow.close();
        }
        if (frame.texts.stream().allMatch(text -> text.glyphs.isEmpty())) return null;
        // Scene measurement populates the atlas. Upload it before either pass can flush a text layer.
        if (smooth) font.flush();
        boolean bloom = showGlow && !glowFailed
                && frame.texts.stream().anyMatch(text -> text.glyphs.stream().anyMatch(glyph -> glyph.glowAlpha > .02));
        if ((reflection || bloom) && event.getConsumers() instanceof VertexConsumerProvider.Immediate consumers) {
            consumers.draw();
            if (bloom) {
                try {
                    bloom = drawMask(event, frame, view, options, consumers, true, reflection);
                } catch (RuntimeException failure) {
                    bloom = false;
                    glowFailed = true;
                    releaseGlow();
                    Client.logger.warn("World lyric glow disabled until the effect is toggled or the world changes", failure);
                }
            }
            if (reflection && drawMask(event, frame, view, options, consumers, false, bloom)) {
                return new TritiumMusic.LyricLayer(((GlTexture) mask.getColorAttachment()).getGlId(),
                        ((GlTexture) mask.getDepthAttachment()).getGlId(), frame, options.blockOcclusion);
            }
        }
        if (!reflection) drawText(event, frame, view, options.blockOcclusion, false);
        return null;
    }

    record BlockSpace(WorldView world) implements WorldLyricScene.Space {
        @Override
        public boolean isFree(double x, double y, double z, double yaw, double pitch,
                              double halfWidth, double above, double below) {
            // Use the same axes as drawText. Short sections avoid testing the empty corners of a long diagonal line.
            double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
            double cos = Math.cos(yr), sin = Math.sin(yr);
            double upX = -sin * Math.sin(pr), upY = Math.cos(pr), upZ = cos * Math.sin(pr);
            int columns = Math.max(1, (int) Math.ceil(halfWidth));
            int rows = Math.max(1, (int) Math.ceil((above + below) / 2));
            double w = halfWidth / columns, h = (above + below) / (2 * rows);
            double dx = Math.abs(cos) * w + Math.abs(upX) * h + .04;
            double dy = Math.abs(upY) * h + .04;
            double dz = Math.abs(sin) * w + Math.abs(upZ) * h + .04;
            for (int row = 0; row < rows; row++) {
                double up = above - (2 * row + 1) * h;
                for (int col = 0; col < columns; col++) {
                    double right = (2 * col + 1) * w - halfWidth;
                    double cx = x - cos * right + upX * up;
                    double cy = y + upY * up;
                    double cz = z - sin * right + upZ * up;
                    if (!isClear(new Box(cx - dx, cy - dy, cz - dz, cx + dx, cy + dy, cz + dz))) return false;
                }
            }
            return true;
        }

        private boolean isClear(Box area) {
            BlockView chunk = null;
            int chunkX = 0, chunkZ = 0;
            // Include neighboring shapes which project beyond their own block.
            for (var pos : BlockPos.iterate(area.expand(.5))) {
                int x = pos.getX() >> 4, z = pos.getZ() >> 4;
                if (chunk == null || x != chunkX || z != chunkZ) {
                    chunk = world.getChunkAsView(x, z);
                    if (chunk == null) return false;
                    chunkX = x;
                    chunkZ = z;
                }
                var state = chunk.getBlockState(pos);
                if (state.isAir()) continue;
                // Outlines include visible, non-solid blocks such as signs and flowers.
                var shape = state.getOutlineShape(world, pos);
                if (shape.isEmpty()) shape = state.getCollisionShape(world, pos);
                if (shape.isEmpty()) continue;
                var local = area.offset(-pos.getX(), -pos.getY(), -pos.getZ());
                if (local.intersects(shape.getBoundingBox()) && (shape == VoxelShapes.fullCube()
                        || VoxelShapes.matchesAnywhere(shape, VoxelShapes.cuboid(local), BooleanBiFunction.AND))) return false;
            }
            return true;
        }
    }

    private boolean drawMask(Render3DEvent event, WorldLyricScene.Frame frame, WorldLyricScene.Camera view,
                             HudConfig.WorldLyrics options, VertexConsumerProvider.Immediate consumers,
                             boolean glowMask, boolean reflectGlow) {
        var previousColor = RenderSystem.outputColorTextureOverride;
        var previousDepth = RenderSystem.outputDepthTextureOverride;
        var target = previousColor != null ? previousColor : client.getFramebuffer().getColorAttachmentView();
        if (target == null || target.baseMipLevel() != 0 || !(target.texture() instanceof GlTexture output)) return false;
        int width = target.getWidth(0), height = target.getHeight(0);
        if (width <= 0 || height <= 0) return false;
        var depth = previousDepth != null ? previousDepth : client.getFramebuffer().getDepthAttachmentView();
        if (options.blockOcclusion && (depth == null || depth.baseMipLevel() != 0
                || depth.getWidth(0) != width || depth.getHeight(0) != height)) return false;
        if (mask == null) {
            mask = new SimpleFramebuffer("World lyrics mask", width, height, true);
        } else if (mask.textureWidth != width || mask.textureHeight != height) {
            mask.resize(width, height);
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        if (glowMask || !reflectGlow) encoder.clearColorTexture(mask.getColorAttachment(), 0);
        if (options.blockOcclusion) {
            // Respect block occlusion without ever writing lyric depth into the world.
            encoder.copyTextureToTexture(depth.texture(), mask.getDepthAttachment(), 0, 0, 0, 0, 0, width, height);
        } else if (!glowMask) {
            encoder.clearDepthTexture(mask.getDepthAttachment(), 1);
        }
        try {
            RenderSystem.outputColorTextureOverride = mask.getColorAttachmentView();
            RenderSystem.outputDepthTextureOverride = mask.getDepthAttachmentView();
            // SEE_THROUGH doesn't write Z. On a private cleared depth target NORMAL captures glyph depth.
            drawText(event, frame, view, options.blockOcclusion || !glowMask, glowMask);
            consumers.draw();
        } finally {
            RenderSystem.outputColorTextureOverride = previousColor;
            RenderSystem.outputDepthTextureOverride = previousDepth;
        }
        if (glowMask) glow.apply(((GlTexture) mask.getColorAttachment()).getGlId(), output.getGlId(),
                width, height, options, reflectGlow);
        return true;
    }

    private void drawText(Render3DEvent event, WorldLyricScene.Frame frame, WorldLyricScene.Camera view,
                          boolean occluded, boolean glowMask) {
        MatrixStack matrices = event.getMatrixStack();
        var layer = occluded ? TextRenderer.TextLayerType.NORMAL : TextRenderer.TextLayerType.SEE_THROUGH;
        for (var text : frame.texts) {
            matrices.push();
            try {
                matrices.translate(text.x - view.x, text.y - view.y, text.z - view.z);
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((float) -text.yaw));
                matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees((float) text.pitch));
                matrices.scale((float) -text.scale, (float) -text.scale, (float) text.scale);
                matrices.translate(frame.shakeX, frame.shakeY, 0);
                for (var glyph : text.glyphs) {
                    if (glowMask && glyph.glowAlpha <= .02) continue;
                    matrices.push();
                    try {
                        double cx = glyph.x + glyph.width / 2;
                        double cy = glyph.y + 3.5 * glyph.fontScale;
                        matrices.translate(cx + glyph.dx, cy + glyph.dy, 0);
                        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) glyph.rotation));
                        matrices.scale((float) glyph.scale, (float) glyph.scale, 1);
                        matrices.translate(glyph.x - cx, glyph.y - cy, 0);
                        matrices.scale((float) glyph.fontScale, (float) glyph.fontScale, 1);
                        drawGlyph(glyph, layer, glowMask, matrices.peek().getPositionMatrix(), event.getConsumers());
                    } finally {
                        matrices.pop();
                    }
                }
            } finally {
                matrices.pop();
            }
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

    private void drawGlyph(WorldLyricScene.Glyph glyph, TextRenderer.TextLayerType layer, boolean glowMask,
                           Matrix4f matrix, VertexConsumerProvider consumers) {
        if (glyph.alpha < .02 || Character.isWhitespace(glyph.character)) return;
        if (glyph.sweep != null) {
            consumers = MusicLyricSweep.wrap(consumers, glowMask ? glyph.sweep : glyph.sweep.withTextBase());
        }
        int color = color(glyph.color, glowMask ? glyph.glowAlpha : glyph.alpha);
        boolean shadow = !glowMask;
        if (smooth) {
            if (shadow) font.draw(glyph.character, .6f, 8.2f, color(0, glyph.alpha * .45), matrix, consumers, layer);
            font.draw(glyph.character, 0, 7.6f, color, matrix, consumers, layer);
        } else {
            client.textRenderer.draw(String.valueOf(glyph.character), 0, 0, color, shadow, matrix, consumers,
                    layer, 0, FULL_LIGHT);
        }
    }

    private static int color(int rgb, double alpha) {
        return (int) (Math.clamp(alpha, 0, 1) * 255) << 24 | rgb & 0xFFFFFF;
    }

    private void releaseGlow() {
        glow.close();
        if (mask != null) {
            mask.delete();
            mask = null;
        }
    }

    void reset() { prepared = null; scene.reset(); lights.close(); glowFailed = false; releaseGlow(); }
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

        void draw(char character, float x, float baseline, int color, Matrix4f matrix, VertexConsumerProvider consumers,
                  TextRenderer.TextLayerType layer) {
            Glyph glyph = glyph(character);
            if (glyph.page == null) return;
            float left = x + glyph.left * SCALE, top = baseline + glyph.top * SCALE;
            float right = left + glyph.width * SCALE, bottom = top + glyph.height * SCALE;
            float u0 = glyph.x / (float) PAGE_SIZE, v0 = glyph.y / (float) PAGE_SIZE;
            float u1 = (glyph.x + glyph.width) / (float) PAGE_SIZE;
            float v1 = (glyph.y + glyph.height) / (float) PAGE_SIZE;
            var vertices = consumers.getBuffer(layer == TextRenderer.TextLayerType.NORMAL
                    ? RenderLayers.text(glyph.page.id) : RenderLayers.textSeeThrough(glyph.page.id));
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
