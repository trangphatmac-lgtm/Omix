package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

final class AimPoints {
    private Vec3d from = new Vec3d(.5, .5, .5), goal = from, ratio = from, offset = Vec3d.ZERO;
    private Angle previous;
    private double phase = random() * Math.PI * 2, pitch, lastDistance, threshold;
    private int delay, elapsed, misses;

    Aim pick(Node n, AimFrame f, Target target) {
        Box box = target.box();
        Vec3d point = switch (n.kind) {
            case BEST, NEAREST -> {
                double x = (1 - n.number("Horizontal %") / 100) * .5;
                double y = (1 - n.number("Vertical %") / 100) * .5;
                Box scaled = box.contract(box.getLengthX() * x, box.getLengthY() * y, box.getLengthZ() * x);
                Vec3d input = f.eye();
                if (n.kind == NodeKind.NEAREST) {
                    Angle look = previous != null && n.flag("Keep last goal") ? previous : f.start();
                    input = input.add(look.vector().multiply(input.distanceTo(box.getCenter())));
                }
                yield clamp(input, scaled);
            }
            case HEAD -> clamp(target.head().add(0, n.number("Offset Y"), 0), box);
            case CENTER -> inside(box, n.number("X"), n.number("Y"), n.number("Z"));
            case RANDOM_POINT -> {
                if (delay-- <= 0) {
                    from = ratio;
                    double width = n.number("Width") * .5;
                    goal = new Vec3d(.5 + jitter(width), sample(n.range("Height")), .5 + jitter(width));
                    elapsed = 0;
                    delay = ticks(n.range("Interval ticks")) - 1;
                }
                ratio = from.lerp(goal, smooth(Math.min(1, ++elapsed / Math.max(1, n.number("Blend ticks")))));
                yield inside(box, ratio.x, ratio.y, ratio.z);
            }
            case ORBIT -> {
                phase += Math.toRadians(sample(n.range("Degrees / tick")));
                double radius = sample(n.range("Radius"));
                double theta = Math.toRadians(f.look(box.getCenter()).yaw());
                double side = Math.cos(phase) * radius;
                yield clamp(inside(box, .5 + Math.cos(theta) * side, n.number("Height") + Math.sin(phase) * radius,
                        .5 + Math.sin(theta) * side), box);
            }
            case FUTURE -> {
                if (delay-- <= 0) {
                    Parameter.Range bounds = f.futurePitch(target, n.integer("Lookahead"));
                    pitch = lerp(Math.clamp(f.start().pitch(), bounds.low(), bounds.high()), sample(bounds), n.number("Interval noise"));
                    delay = ticks(n.range("Delay ticks"));
                }
                yield pitchPoint(f, target, pitch);
            }
            case RANGE_POINT -> {
                double distance = f.distance(target);
                Angle aim = new Angle(f.look(box.getCenter()).yaw(), pitch);
                misses = distance <= f.reach() && !f.hits(target, aim) ? misses + 1 : 0;
                if (delay-- <= 0 || misses >= n.integer("Miss ticks") || lastDistance > threshold && distance <= threshold) {
                    pitch = f.look(clamp(f.eye(), box)).pitch() + sample(n.range("Pitch offset"));
                    threshold = sample(n.range("Distance"));
                    delay = ticks(n.range("Reaim ticks")) - 1;
                    misses = 0;
                }
                lastDistance = distance;
                yield pitchPoint(f, target, pitch);
            }
            default -> throw new IllegalArgumentException(n.kind.name());
        };
        Aim result = f.at(target, point);
        previous = result.goal();
        return result;
    }

    private static Vec3d pitchPoint(AimFrame f, Target t, double pitch) {
        Vec3d center = t.box().getCenter();
        double height = f.eye().y - Math.tan(Math.toRadians(pitch)) * center.subtract(f.eye()).horizontalLength();
        return clamp(new Vec3d(center.x, height, center.z), t.box());
    }

    Aim refine(Node n, AimFrame f, Aim input) {
        Target t = input.target();
        Vec3d point = input.point();
        return switch (n.kind) {
            case SMART -> smart(n, f, input);
            case PREDICT -> {
                Vec3d lead = t.motion().multiply(sample(n.range("Target ticks")))
                        .subtract(f.velocity().multiply(sample(n.range("Player ticks"))))
                        .multiply(1, n.number("Vertical scale"), 1);
                if (lead.length() > n.number("Max lead")) lead = lead.normalize().multiply(n.number("Max lead"));
                yield f.at(t, point.add(lead));
            }
            case DRIFT -> {
                double radius = n.number("Radius");
                if (n.text("Pattern").equals("Pattern1")) {
                    double step = n.number("Step") * f.distance(t) / 1.5;
                    offset = offset.add(jitter(step), jitter(step), jitter(step));
                } else if (delay-- <= 0) {
                    offset = new Vec3d(jitter(radius), jitter(radius), jitter(radius));
                    delay = ticks(n.range("Interval ticks")) - 1;
                }
                Vec3d p = clamp(point.add(Math.clamp(offset.x, -radius, radius), Math.clamp(offset.y, -radius, radius),
                        Math.clamp(offset.z, -radius, radius)), t.box());
                offset = p.subtract(point);
                yield f.at(t, p);
            }
            default -> throw new IllegalArgumentException(n.kind.name());
        };
    }

    private static Aim smart(Node n, AimFrame f, Aim input) {
        Target t = input.target();
        boolean checkEntities = n.flag("Check entities");
        if (f.visibility().test(t, input.point(), checkEntities)) return input;
        // Bounded surface scan only when the preferred point is obstructed.
        Box b = t.box().contract(.002);
        List<Vec3d> visible = new ArrayList<>(26);
        for (int x = 0; x <= 2; x++) {
            for (int y = 0; y <= 2; y++) {
                for (int z = 0; z <= 2; z++) {
                    if (x == 1 && y == 1 && z == 1) continue;
                    Vec3d point = inside(b, x * .5, y * .5, z * .5);
                    if (f.visibility().test(t, point, checkEntities)) visible.add(point);
                }
            }
        }
        if (visible.isEmpty()) return n.flag("Require visible") ? null : input;
        double min = Double.POSITIVE_INFINITY;
        Vec3d best = null;
        boolean dense = n.text("Fallback").equals("Dense region");
        for (Vec3d point : visible) {
            double score = point.squaredDistanceTo(input.point());
            if (dense) {
                for (Vec3d neighbor : visible) score -= 1 / (1 + point.squaredDistanceTo(neighbor) * 4);
            }
            if (f.eye().distanceTo(point) > f.reach()) score += 100;
            if (score < min) {
                min = score;
                best = point;
            }
        }
        return f.at(t, best);
    }

    static Aim mix(Node n, AimFrame f, Aim a, Aim b, double weight) {
        if (a == null || b == null) return a == null ? b : a;
        if (a.target() != b.target()) return weight >= .5 ? b : a;
        Vec3d point = a.point().lerp(b.point(), weight);
        if (n.flag("Split height")) point = new Vec3d(point.x, lerp(a.point().y, b.point().y, n.number("Height B")), point.z);
        return f.at(a.target(), point);
    }
}
