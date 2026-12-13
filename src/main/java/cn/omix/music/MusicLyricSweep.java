package cn.omix.music;

import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import tritium.minecraft.runtime.lyric.WorldLyricScene;

/** Clips a partially sung glyph in its own quad, before perspective projection. */
final class MusicLyricSweep implements VertexConsumer {
    private final VertexConsumer output;
    private final WorldLyricScene.Sweep sweep;
    private final float[] vertices = new float[4 * 5]; // xyz, uv
    private final int first;
    private int index, color;

    static VertexConsumerProvider wrap(VertexConsumerProvider buffers, WorldLyricScene.Sweep sweep) {
        return layer -> new MusicLyricSweep(buffers.getBuffer(layer), sweep);
    }

    private MusicLyricSweep(VertexConsumer output, WorldLyricScene.Sweep sweep) {
        this.output = output;
        this.sweep = sweep;
        // Both fonts emit top-left, bottom-left, bottom-right, top-right. Rotate the starting edge.
        first = "Left".equals(sweep.direction()) ? 2 : 0;
    }

    @Override public VertexConsumer vertex(float x, float y, float z) {
        vertices[index] = x;
        vertices[index + 1] = y;
        vertices[index + 2] = z;
        return this;
    }

    @Override public VertexConsumer texture(float u, float v) {
        vertices[index + 3] = u;
        vertices[index + 4] = v;
        return this;
    }

    @Override public VertexConsumer color(int argb) { color = argb; return this; }
    @Override public VertexConsumer color(int r, int g, int b, int a) { return color(a << 24 | r << 16 | g << 8 | b); }

    // Text layers end each vertex with the packed light and use a uniform color per quad.
    @Override public VertexConsumer light(int u, int v) {
        index += 5;
        if (index == vertices.length) {
            index = 0;
            int start = withAlpha(sweep.startAlpha()), end = withAlpha(sweep.endAlpha());
            float cut = (float) sweep.cut();
            if (cut > 0) {
                strip(0, cut, start, start, u, v);
                if ((end >>> 24) != 0) strip(cut, 1, end, end, u, v);
            } else {
                strip(0, 1, start, end, u, v);
            }
        }
        return this;
    }

    private int withAlpha(double alpha) {
        return (color & 0xffffff) | (int) Math.round((color >>> 24) * alpha) << 24;
    }

    private void strip(float from, float to, int start, int end, int u, int v) {
        emit(0, from, start, u, v);
        emit(1, from, start, u, v);
        emit(1, to, end, u, v);
        emit(0, to, end, u, v);
    }

    private void emit(int edge, float t, int argb, int u, int v) {
        int a = ((first + edge) & 3) * 5;
        int b = ((first + 3 - edge) & 3) * 5;
        output.vertex(mix(a, b, t), mix(a + 1, b + 1, t), mix(a + 2, b + 2, t))
                .color(argb).texture(mix(a + 3, b + 3, t), mix(a + 4, b + 4, t)).light(u, v);
    }

    private float mix(int a, int b, float t) { return vertices[a] + (vertices[b] - vertices[a]) * t; }

    @Override public VertexConsumer overlay(int u, int v) { return this; }
    @Override public VertexConsumer normal(float x, float y, float z) { return this; }
    @Override public VertexConsumer lineWidth(float width) { return this; }
}
