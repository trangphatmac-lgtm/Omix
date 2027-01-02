package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Quantized 51 x 51 surface search shared by every active mode in a projection. */
record HitSurface(Bounds hittable, Bounds visible) {
    private static final int SIDE = 51;
    private static final double STEP = .02;
    record Bounds(AngleRange yaw, AngleRange pitch) {
        AngleRange axis(boolean vertical) { return vertical ? pitch : yaw; }
    }

    static HitSurface sample(AimFrame f, Target t, Vec3d eye, Box box) {
        AngleRange yaw = AngleRange.yaw(eye, box), pitch = AngleRange.pitch(eye, box);
        // Predicted grid coordinates are ratios. Augustus projects both grids back onto the current box.
        Box current = t.box().expand(.1f);
        Bounds reference = new Bounds(AngleRange.yaw(f.eye(), current), AngleRange.pitch(f.eye(), current));
        if (clamp(eye, box).squaredDistanceTo(eye) > 9) return new HitSurface(reference, reference);
        // Each projection uses the same origin and target. Query the intervening entities once.
        List<Box> obstacles = obstacles(f, t, eye, box);
        float unit = (float) (f.gcd() / .15);
        float baseYaw = (float) f.camera().yaw(), basePitch = (float) f.camera().pitch();
        float[] ys = new float[SIDE], ps = new float[SIDE];
        for (int i = 0; i < SIDE; i++) {
            float delta = (float) AngleRange.delta(wrap(baseYaw), wrap((float) yaw.at(i * STEP)));
            ys[i] = quantize(baseYaw, delta, unit);
            ps[i] = quantize(basePitch, (float) pitch.at(i * STEP) - basePitch, unit);
        }
        byte[][] grid = new byte[SIDE][SIDE];
        for (int x = 0; x < SIDE; x++) {
            for (int z = 0; z < SIDE; z++) {
                if (x > 0 && ys[x] == ys[x - 1]) grid[z][x] = grid[z][x - 1];
                else if (z > 0 && ps[z] == ps[z - 1]) grid[z][x] = grid[z - 1][x];
                else {
                    Vec3d hit = f.ray(box, eye, new Angle(ys[x], ps[z]), 15);
                    if (hit != null && clearLine(obstacles, eye, hit) && f.clear(t, eye, hit, false))
                        grid[z][x] = hit.squaredDistanceTo(eye) <= 9 ? (byte) 2 : 1;
                }
            }
        }
        Bounds visible = largest(grid, 1, reference, reference);
        return new HitSurface(largest(grid, 2, reference, visible), visible);
    }

    private static float quantize(float base, float delta, float unit) {
        return (int) (delta / .15 / unit) * unit * .15f + base;
    }

    private static List<Box> obstacles(AimFrame f, Target t, Vec3d eye, Box box) {
        Box corridor = new Box(eye, box.getCenter()).union(box);
        return f.terrain().bodies(f, eye.distanceTo(f.eye()) + 15).stream()
                .filter(b -> b.id() != t.id() && corridor.intersects(b.box())).map(Trace.Body::box).toList();
    }

    private static boolean clearLine(List<Box> obstacles, Vec3d eye, Vec3d hit) {
        for (Box b : obstacles) if (b.contains(eye) || b.raycast(eye, hit).isPresent()) return false;
        return true;
    }

    /** Largest all-hit rectangle, solved by a row histogram and a monotone stack. */
    private static Bounds largest(byte[][] grid, int level, Bounds reference, Bounds fallback) {
        int[] heights = new int[SIDE], stack = new int[SIDE];
        int best = 0, x1 = 0, x2 = 0, p1 = 0, p2 = 0;
        for (int row = 0; row < SIDE; row++) {
            int size = 0;
            for (int col = 0; col <= SIDE; col++) {
                int height = col == SIDE || grid[row][col] < level ? 0 : heights[col] + 1;
                while (size > 0 && height < heights[stack[size - 1]]) {
                    int h = heights[stack[--size]], left = size == 0 ? 0 : stack[size - 1] + 1;
                    int area = h * (col - left);
                    if (area > best) {
                        best = area;
                        x1 = left;
                        x2 = col - 1;
                        p1 = row - h + 1;
                        p2 = row;
                    }
                }
                if (col < SIDE) {
                    heights[col] = height;
                    stack[size++] = col;
                }
            }
        }
        if (best == 0) return fallback;
        return new Bounds(AngleRange.yaw(reference.yaw.at(x1 * STEP), reference.yaw.at(x2 * STEP)),
                new AngleRange(reference.pitch.at(p1 * STEP), reference.pitch.at(p2 * STEP)));
    }

    static Angle avoidBlock(AimFrame f, Target t, Angle goal) {
        Box box = t.box().expand(.1f);
        goal = new Angle((float) goal.yaw(), (float) goal.pitch());
        Vec3d hit = f.ray(box, f.eye(), goal, 3);
        if (hit == null || f.clear(t, f.eye(), hit, false)) return goal;
        // Smart aim only corrects a block obstruction when the through-block ray selects this entity.
        List<Box> obstacles = obstacles(f, t, f.eye(), box);
        if (!clearLine(obstacles, f.eye(), hit)) return goal;
        MouseSensitivity mouse = new MouseSensitivity(f);
        AngleRange yaw = AngleRange.yaw(f.eye(), box), pitch = AngleRange.pitch(f.eye(), box);
        double x = yaw.yawPosition(goal.yaw()), y = pitch.position(goal.pitch()), best = Double.MAX_VALUE;
        Angle result = goal;
        for (int i = 0; i < SIDE; i++) {
            for (int j = 0; j < SIDE; j++) {
                double dx = i * STEP - x, dy = j * STEP - y, d = dx * dx + dy * dy;
                if (d >= best) continue;
                double a = yaw.at(i * STEP), b = pitch.at(j * STEP);
                Angle quantized = mouse.fix(f.camera(), new Angle((float) a, (float) b));
                Vec3d point = f.ray(box, f.eye(), quantized, 3);
                if (point != null && clearLine(obstacles, f.eye(), point) && f.clear(t, f.eye(), point, false)) {
                    best = d;
                    result = new Angle(wrap(a), b);
                }
            }
        }
        return result;
    }

    double clampPoint(boolean vertical, AngleRange expanded, double value) {
        AngleRange r = visible.axis(vertical);
        if (vertical) return r.clamp(value);
        double a = expanded.yawPosition(r.low()), b = expanded.yawPosition(r.high());
        return wrap(expanded.at(Math.clamp(expanded.yawPosition(value), Math.min(a, b), Math.max(a, b))));
    }

    AngleRange restrict(Node n, String p, boolean vertical, AngleRange original) {
        double free = n.number(p + "Unrestricted %") / 100;
        double close = n.number(p + "Restriction %") / 100;
        double blocks = n.number(p + "Blocks only %") / 100;
        if (free + close + blocks == 0) return original;
        boolean limit = vertical && n.flag(p + "Limit to hitbox");
        AngleRange a = blend(original, hittable.axis(vertical), close, n.number(p + "Min surface"), vertical, limit);
        AngleRange b = blend(original, visible.axis(vertical), blocks, n.number(p + "Min block surface"), vertical, limit);
        Weighted low = new Weighted(vertical), high = new Weighted(vertical);
        low.add(original.low(), free);
        low.add(a.low(), close);
        low.add(b.low(), blocks);
        high.add(original.high(), free);
        high.add(a.high(), close);
        high.add(b.high(), blocks);
        return range(low.result(0), high.result(0), vertical);
    }

    private static AngleRange blend(AngleRange r, AngleRange hit, double weight, double min, boolean vertical, boolean limit) {
        double a = r.low() + (vertical ? hit.low() - r.low() : wrap(hit.low() - r.low())) * weight;
        double b = r.high() + (vertical ? hit.high() - r.high() : wrap(hit.high() - r.high())) * weight;
        AngleRange bounds = range(a, b, vertical);
        if (bounds.width() >= min) return bounds;
        bounds = bounds.radius(min);
        if (limit) return range(Math.max(r.low(), bounds.low()), Math.min(r.high(), bounds.high()), true);
        return bounds;
    }

    private static AngleRange range(double a, double b, boolean vertical) {
        return vertical ? new AngleRange(Math.min(a, b), Math.max(a, b)) : AngleRange.yaw(a, b);
    }

    /** Unwrap consecutive yaw contributions before taking their arithmetic weighted mean. */
    static final class Weighted {
        private final boolean pitch;
        private double previous = Double.NaN, sum, weights;

        Weighted(boolean pitch) { this.pitch = pitch; }

        void add(double value, double weight) {
            if (!pitch && Double.isFinite(previous)) {
                double difference = (value - previous) % 360;
                if (difference > 180) difference -= 360;
                if (difference < -180) difference += 360;
                value = previous + difference;
            }
            previous = value;
            sum += value * weight;
            weights += weight;
        }

        double result(double fallback) { return weights == 0 ? fallback : sum / weights; }
    }
}
