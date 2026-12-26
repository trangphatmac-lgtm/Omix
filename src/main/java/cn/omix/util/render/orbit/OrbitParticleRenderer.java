package cn.omix.util.render.orbit;

import cn.omix.event.impl.Render3DEvent;
import cn.omix.util.IMinecraft;
import cn.omix.util.render.ColorUtil;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.DestFactor;
import com.mojang.blaze3d.platform.SourceFactor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderSetup;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.item.ItemRenderState;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Additive, camera-facing ribbons and soft heads for the world and first-person depth buffers. */
public final class OrbitParticleRenderer implements IMinecraft {
    private static final Identifier GLOW = Identifier.of("omix", "orbit_particles/glow");
    private static final RenderLayer NORMAL = layer("orbit_particles", DepthTestFunction.LEQUAL_DEPTH_TEST);
    private static final RenderLayer OVERLAY = layer("orbit_particles_overlay", DepthTestFunction.NO_DEPTH_TEST);
    private static final double HAND_SIZE = .28;

    private final Matrix4f view = new Matrix4f();
    private final Matrix4f viewProjection = new Matrix4f();
    private final Matrix4f handProjection = new Matrix4f();
    private final Matrix4f handToWorld = new Matrix4f();
    private final Matrix4f worldToHand = new Matrix4f();
    private final Vector3f blade = new Vector3f();
    private final Vector3f[] heads = new Vector3f[OrbitMotion.COUNT];
    private final Section[] path = new Section[OrbitMotion.MAX_SAMPLES + 1];
    private Vec3d origin = Vec3d.ZERO;
    private float bladeScale, worldScale;
    private boolean hasTexture;

    public OrbitParticleRenderer() {
        for (int i = 0; i < heads.length; i++) heads[i] = new Vector3f();
        for (int i = 0; i < path.length; i++) path[i] = new Section();
    }

    private static RenderLayer layer(String name, DepthTestFunction depth) {
        var pipeline = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.POSITION_TEX_COLOR_SNIPPET)
                .withLocation(Identifier.of("omix", "pipeline/" + name))
                .withBlend(new BlendFunction(SourceFactor.SRC_ALPHA, DestFactor.ONE, SourceFactor.ONE, DestFactor.ONE))
                .withDepthTestFunction(depth).withDepthWrite(false).withCull(false).build());
        return RenderLayer.of(name, RenderSetup.builder(pipeline)
                .texture("Sampler0", GLOW, () -> RenderSystem.getSamplerCache().get(FilterMode.LINEAR)).build());
    }

    private void ensureTexture() {
        if (hasTexture) return;
        NativeImage image = new NativeImage(64, 64, false);
        double edge = Math.exp(-4.8);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                double dx = (x - 31.5) / 31.5, dy = (y - 31.5) / 31.5;
                double alpha = Math.max(0, (Math.exp(-4.8 * (dx * dx + dy * dy)) - edge) / (1 - edge));
                image.setColorArgb(x, y, (int) Math.round(alpha * 255) << 24 | 0xFFFFFF);
            }
        }
        mc.getTextureManager().registerTexture(GLOW, new NativeImageBackedTexture(GLOW::toString, image));
        hasTexture = true;
    }

    public void close() {
        if (hasTexture) mc.getTextureManager().destroyTexture(GLOW);
        hasTexture = false;
    }

    public void captureWorld(Render3DEvent event) {
        origin = mc.gameRenderer.getCamera().getCameraPos();
        view.set(event.getModelViewMatrix());
        Matrix4f projection = event.getProjectionMatrix();
        projection.mul(view, viewProjection);
        // View bobbing is folded into the world projection in 1.21.11.
        worldScale = Vector3f.length(projection.m00(), projection.m10(), projection.m20());
    }

    public void captureBlade(Matrix4f item, ItemRenderState model) {
        // The baked vertices already include the selected left/right display transform.
        Vec3d center = model.getModelBoundingBox().getCenter();
        blade.set((float) center.x, (float) center.y, (float) center.z)
                .mulPosition(item).mulPosition(RenderSystem.getModelViewMatrix());
        // 1.8.9 applied this scale before entering RenderItem. Modern swords scale in the model.
        bladeScale = .4f * Vector3f.length(item.m00(), item.m01(), item.m02());
    }

    public void captureHandProjection(float fov) {
        var window = mc.getWindow();
        float aspect = (float) window.getFramebufferWidth() / window.getFramebufferHeight();
        // Match GameRenderer's 3D HUD projection, including the final hand FOV after zoom.
        handProjection.setPerspective(fov * ((float) Math.PI / 180), aspect, .05f, 100f);
    }

    public Vec3d[] mapHand(double seconds, double speed, double radius, long seed) {
        viewProjection.invert(handToWorld).mul(handProjection);
        Vec3d[] points = new Vec3d[OrbitMotion.COUNT];
        Vector3f p = new Vector3f();
        for (int i = 0; i < points.length; i++) {
            Vec3d drift = OrbitMotion.weapon(i, seconds, speed, radius, seed);
            p.set((float) drift.x, (float) drift.y, (float) drift.z).mul(bladeScale).add(blade);
            handToWorld.transformProject(p);
            if (!p.isFinite()) return null;
            points[i] = origin.add(p.x, p.y, p.z);
        }
        return points;
    }

    public double handWorldSize(double size) {
        return size * HAND_SIZE * Math.abs(handProjection.m00() / worldScale);
    }

    public void drawWorld(OrbitMotion motion, long now, double life, double size, int color, float fade, boolean crossBody) {
        draw(motion, view, crossBody ? OVERLAY : NORMAL, now, life, size, color, fade);
    }

    public void drawHand(OrbitMotion motion, long now, double life, double size, int color, float fade) {
        handProjection.invert(worldToHand).mul(viewProjection);
        // The blade crosses the glow quads. Composite the whole glow over the finished item.
        draw(motion, worldToHand, OVERLAY, now, life, size * HAND_SIZE, color, fade);
    }

    private void draw(OrbitMotion motion, Matrix4f transform, RenderLayer layer, long now, double life,
                      double size, int color, float fade) {
        if (fade <= 0 || motion.points[0] == null || !transform.isFinite()) return;
        ensureTexture();
        int pale = ColorUtil.interpolate(color, -1, .45f);
        var buffer = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR);
        for (int i = 0; i < heads.length; i++) {
            int count = 0;
            for (var sample : motion.trails[i]) {
                Section section = path[count++];
                project(transform, sample.point(), section.point);
                section.remaining = Math.clamp(1 - (now - sample.time()) / (life * 1e9), 0, 1);
            }
            project(transform, motion.points[i], heads[i]);
            path[count].point.set(heads[i]);
            path[count++].remaining = 1;
            for (int j = 0; j < count; j++) {
                path[j].faceCamera(path[Math.max(0, j - 1)].point, path[Math.min(count - 1, j + 1)].point);
            }
            ribbon(buffer, count, size * 2.4, color, fade * .18);
            ribbon(buffer, count, size * .9, pale, fade * .7);
            ribbon(buffer, count, size * .20, -1, fade * .85);
        }
        for (Vector3f head : heads) {
            quad(buffer, head, size * 2.9, color, fade * .58);
            quad(buffer, head, size * 1.15, pale, fade * .95);
            quad(buffer, head, size * .48, -1, fade);
        }
        layer.draw(buffer.end());
    }

    private void project(Matrix4f transform, Vec3d point, Vector3f out) {
        out.set((float) (point.x - origin.x), (float) (point.y - origin.y), (float) (point.z - origin.z));
        transform.transformProject(out);
    }

    private static final class Section {
        final Vector3f point = new Vector3f();
        double remaining;
        float x, y;

        void faceCamera(Vector3f before, Vector3f after) {
            float dx = after.x - before.x, dy = after.y - before.y;
            double length = Math.sqrt(dx * dx + dy * dy);
            double taper = Math.pow(remaining, .8);
            x = (float) (length < 1e-8 ? taper : -dy / length * taper);
            y = (float) (length < 1e-8 ? 0 : dx / length * taper);
        }
    }

    private void ribbon(VertexConsumer buffer, int count, double width, int rgb, double alpha) {
        for (int i = 1; i < count; i++) {
            Section a = path[i - 1], b = path[i];
            int ca = ColorUtil.applyAlpha(rgb, alpha * a.remaining * a.remaining);
            int cb = ColorUtil.applyAlpha(rgb, alpha * b.remaining * b.remaining);
            // Use the same diagonal as the original triangle strip.
            edge(buffer, a, width, 1, ca);
            edge(buffer, b, width, 1, cb);
            edge(buffer, b, -width, 0, cb);
            edge(buffer, a, -width, 0, ca);
        }
    }

    private static void edge(VertexConsumer buffer, Section s, double width, float u, int color) {
        buffer.vertex((float) (s.point.x + s.x * width), (float) (s.point.y + s.y * width), s.point.z)
                .texture(u, .5f).color(color);
    }

    private static void quad(VertexConsumer buffer, Vector3f p, double size, int rgb, double alpha) {
        int color = ColorUtil.applyAlpha(rgb, alpha);
        float s = (float) size;
        buffer.vertex(p.x - s, p.y - s, p.z).texture(0, 0).color(color);
        buffer.vertex(p.x - s, p.y + s, p.z).texture(0, 1).color(color);
        buffer.vertex(p.x + s, p.y + s, p.z).texture(1, 1).color(color);
        buffer.vertex(p.x + s, p.y - s, p.z).texture(1, 0).color(color);
    }
}
