package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

final class AimPath {
    private Angle lastGoal;
    private double yawSpeed, pitchSpeed;
    private Curve curve;

    Aim step(Node node, AimFrame f, Aim aim) {
        Angle start = f.start(), goal = aim.angle();
        if (node.kind == NodeKind.DIRECT) return aim.step(start.blend(goal, 1, 1), 180, 180);
        if (node.kind == NodeKind.BEZIER) {
            if (curve == null || curve.finished() || curve.end.distance(goal) > 35) {
                curve = new Curve(start, goal, ticks(node.range("Duration")), sample(node.range("Bend")),
                        node.number("Max bend"), node.flag("Ease out"));
            }
            return aim.with(curve.next());
        }
        double yaw = sample(node.range("Yaw speed")), pitch = sample(node.range("Pitch speed"));
        double distance = start.distance(goal);
        Angle result;
        switch (node.kind) {
            case LINEAR, SIGMOID -> {
                double scale = node.kind == NodeKind.LINEAR ? 1 : 1 / (1 + Math.exp(-node.number("Sharpness")
                        * (Math.min(180, distance) / 120 - node.number("Half speed"))));
                yaw *= scale;
                pitch *= scale;
                result = distance < 1e-7 ? start : start.blend(goal, Math.min(1, yaw / distance), Math.min(1, pitch / distance));
            }
            case INTERPOLATE -> {
                double snap = node.number("Snap below");
                result = start.blend(goal, Math.abs(start.dy(goal)) <= snap ? 1 : Math.min(1, yaw / (175 + jitter(5))),
                        Math.abs(start.dp(goal)) <= snap ? 1 : Math.min(1, pitch / (175 + jitter(5))));
            }
            case ACCELERATION -> {
                double scale = f.hits(aim.target(), start) ? node.number("On target scale") : 1;
                double bias = f.distance(aim.target()) * node.number("Distance bias");
                double follow = node.flag("Better acceleration") ? 1 : 0;
                double horizontal = acceleration(node, "Yaw accel", scale, bias);
                double vertical = acceleration(node, "Pitch accel", scale, bias);
                return accelerate(start, aim, goal, yaw, pitch, horizontal, vertical, follow);
            }
            default -> throw new IllegalArgumentException(node.kind.name());
        }
        return aim.step(result, yaw, pitch);
    }

    private static double acceleration(Node n, String name, double scale, double bias) {
        return Math.max(0, sample(n.range(name)) * scale * (1 + jitter(n.number("Relative error")))
                + jitter(n.number("Constant error")) + bias);
    }

    Aim accelerate(Angle start, Aim aim, Angle goal, double yaw, double pitch, double ay, double ap, double follow) {
        double y = lastGoal == null ? 0 : lastGoal.dy(goal);
        double p = lastGoal == null ? 0 : lastGoal.dp(goal);
        lastGoal = goal;
        yawSpeed = axis(start.dy(goal), yawSpeed, yaw, ay, y * follow);
        pitchSpeed = axis(start.dp(goal), pitchSpeed, pitch, ap, p * follow);
        return aim.step(start.add(yawSpeed, pitchSpeed), yaw, pitch);
    }

    private static double axis(double distance, double velocity, double speed, double acceleration, double targetSpeed) {
        double carry = Math.signum(targetSpeed) == Math.signum(distance) ? Math.abs(targetSpeed) : 0;
        double braking = Math.sqrt(2 * acceleration * Math.abs(distance)) + carry;
        double desired = Math.copySign(Math.min(speed, braking), distance);
        double next = Math.clamp(desired, velocity - acceleration, velocity + acceleration);
        return Math.copySign(Math.min(Math.abs(distance), Math.min(speed, Math.abs(next))), next);
    }

    static final class Curve {
        final Angle start, end;
        private final double bendY, bendP, y, p;
        private final int duration;
        private final boolean ease;
        private int elapsed;

        Curve(Angle start, Angle end, int duration, double bend, double maxBend, boolean ease) {
            this.start = start;
            this.end = end;
            this.duration = Math.max(1, duration);
            this.ease = ease;
            y = start.dy(end);
            p = start.dp(end);
            double length = Math.max(1e-7, Math.hypot(y, p));
            double factor = Math.clamp(length * bend, -maxBend, maxBend) / length;
            double mid = .5 + jitter(.1);
            bendY = y * mid - p * factor;
            bendP = p * mid + y * factor;
        }

        boolean finished() { return elapsed >= duration; }

        Angle next() {
            double t = Math.min(1, ++elapsed / (double) duration);
            double control = ease ? 3 * t * (1 - t) * (1 - t) : 2 * t * (1 - t);
            double tail = ease ? t * t * (3 - 2 * t) : t * t;
            return start.add(bendY * control + y * tail, bendP * control + p * tail);
        }
    }

    static Aim mix(Node node, AimFrame f, Aim a, Aim b, double weight, int tick) {
        if (a == null || b == null) return a == null ? b : a;
        double pitch = weight;
        switch (node.text("Blend")) {
            case "Per axis" -> pitch = node.number("Pitch B");
            case "Closest" -> { return f.start().distance(a.angle()) <= f.start().distance(b.angle()) ? a : b; }
            case "Alternate" -> { return (tick / node.integer("Period ticks")) % 2 == 0 ? a : b; }
        }
        // Never attack one entity while interpolating toward a different entity.
        if (a.target() != b.target()) return weight >= .5 ? b : a;
        Angle result = a.angle().blend(b.angle(), weight, pitch);
        return new Aim(a.target(), a.point().lerp(b.point(), weight), a.goal().blend(b.goal(), weight, pitch),
                result, lerp(a.yawLimit(), b.yawLimit(), weight), lerp(a.pitchLimit(), b.pitchLimit(), pitch));
    }
}
