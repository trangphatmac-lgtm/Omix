package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Noise operates in normalized hitbox space. A tick consists of three 0.15-degree mouse updates. */
final class Noise1 {
    private final double[] changes = new double[9];
    private int count, cursor, trackedId;
    private double lastYaw, progress;
    private Vec3d trackedPlayer, trackedTarget;
    private Plane velocity, start, control, end;

    Aim solve(Node n, AimFrame f, Aim input, MotionHistory history) {
        float y = (float) wrap(f.start().yaw()), p = (float) f.start().pitch();
        if (velocity == null) {
            Angle before = history.previous();
            velocity = new Plane(AngleRange.delta(before.yaw(), y) / 3, (p - (float) before.pitch()) / 3f);
        }
        Target t = input.target();
        Vec3d playerMove = history.now() > history.oldest() ? f.feet().subtract(history.frame(history.now() - 1).feet()) : f.velocity();
        trackedPlayer = track(trackedPlayer, f.feet(), playerMove);
        trackedTarget = track(trackedId == t.id() ? trackedTarget : null, t.feet(), t.motion());
        trackedId = t.id();
        AngleRange trackedYaw = AngleRange.yaw(trackedPlayer.add(0, f.eyeHeight(), 0), playerBox(trackedTarget, .1f));
        Box box = playerBox(t.feet(), .1f);
        AngleRange yaw = AngleRange.yaw(f.eye(), box), pitch = AngleRange.pitch(f.eye(), box);
        double low = 90, high = -90;
        for (AngleRange b : history.pitchWindows(t, random() < .5 ? 5 : 6, true, .1f)) {
            low = Math.min(low, b.low());
            high = Math.max(high, b.high());
        }

        float time = ((f.controls().age() < 0 ? history.now() : f.controls().age()) + 1) / 20f;
        double provided = input.angle().pitch();
        double idle = 1 - Math.pow(1 - n.number("Idle aim %") / 100, 1.0 / 3);
        Angle goal = f.start();
        for (int i = 0; i < 3; i++) {
            double avg = observe(yaw.low());
            double x = yaw.yawPosition(y), z = pitch.position(p);
            if (progress > 1) {
                start = null;
                progress = 0;
            }
            Plane point = new Plane(Math.clamp(x, 0, 1), Math.clamp(z, 0, 1));
            if (start == null && (outside(z) || outside(x) || outside(trackedYaw.yawPosition(y)) || random() < idle)) {
                float seed = (float) random();
                double height = pitch.position(provided);
                start = point;
                control = new Plane(Math.abs(Simplex.noise(time, seed)), lerp(height, random(), .5));
                end = new Plane(Math.abs(Simplex.noise(time + .05f, seed + 50f)), lerp(height, random(), .5));
                progress = 1.0 / 3;
            }
            if (start != null) point = start.blend(control, progress).blend(control.blend(end, progress), progress);
            double targetY = wrap(yaw.at(point.x())), targetP = pitch.at(point.y());
            if (high >= low) targetP = lerp(Math.clamp(p, low, high), (low + high) * .5, .01 * random());
            // A MISS is a valid default-reach trace in Augustus. Modern world raycasts always return a hit or a MISS.
            if (!Double.isFinite(targetY) || !Double.isFinite(targetP)) return input.with(f.start());
            goal = new Angle(targetY, lerp(targetP, provided, random() * .01));
            advance(n, AngleRange.delta(y, goal.yaw()), goal.pitch() - p, avg, time);
            y = (float) wrap(y + (float) (velocity.x() * .15));
            p = Math.clamp(p + (float) (velocity.y() * .15), -90f, 90f);
            progress += .2 / 3;
        }
        double amplitude = n.flag("Test jitter") ? 2 : n.number("Jitter");
        return input.selected(f, goal, new Angle(y + jitter(amplitude), p + jitter(amplitude)));
    }

    private static boolean outside(double v) { return v < 0 || v > 1; }

    private static Vec3d track(Vec3d tracked, Vec3d current, Vec3d move) {
        Vec3d previous = current.subtract(move);
        Vec3d delta = (tracked == null ? current : tracked).subtract(previous);
        double max = Math.max(ratio(delta.x, move.x), Math.max(ratio(delta.y, move.y), ratio(delta.z, move.z)));
        double lead = Math.max(1 + random(), Math.clamp(max, -.5, 1) + random() * .1);
        return clamp(previous.add(move.multiply(lead)), new Box(current, current).expand(1));
    }

    private static double ratio(double d, double v) { return v == 0 ? 0 : d / v; }

    private double observe(double yaw) {
        changes[cursor] = Math.abs(wrap(yaw - lastYaw)) * 3;
        cursor = (cursor + 1) % changes.length;
        count = Math.min(count + 1, changes.length);
        lastYaw = yaw;
        double sum = 0;
        for (double d : changes) sum += d;
        return sum / count;
    }

    private void advance(Node n, double dy, double dp, double avg, float time) {
        double speed = 4 + n.number("Min speed %") * .04;
        // This one value is clamped directly by RotationUtil, without dividing by 100.
        if (Math.abs(dy) > 45) speed += (Math.abs(dy) - 45) / 135 * Math.min(1, n.number("Extra speed %")) * 5;
        speed += Math.min(1, Math.sqrt(avg) / 20) * (n.number("Dynamic speed %") * .01 + .5);
        double wave = Math.abs(dp) > .6 ? 0 : Math.sin(Math.PI / 5 * time * 20) * .6;
        Plane desired = new Plane(dy / .15 + Simplex.noise(time * 2f, 0), (dp + wave) / .15);
        double length = desired.length(), rawLength = new Plane(dy / .15, dp / .15).length();
        double cosine = (velocity.x() * desired.x() + velocity.y() * desired.y()) / (velocity.length() * length);
        if (random() < .9 && velocity.length() < 40.0 / 3 && Math.toDegrees(Math.acos(cosine)) < 70) {
            speed = Math.min(speed, length) / 5;
        }
        double ay = (desired.x() - velocity.x()) * Math.min(rawLength, speed) / rawLength;
        double ap = (desired.y() - velocity.y()) * Math.min(length, speed) / length;
        if (!Double.isFinite(ay) || !Double.isFinite(ap)) {
            ay = random() * .01;
            ap = random() * .01;
        }
        velocity = velocity.add(new Plane(brake(velocity.x(), ay, desired.x()), brake(velocity.y(), ap, desired.y())));
    }

    private static double brake(double v, double a, double distance) {
        if (a == 0 || Math.signum(v) != Math.signum(a)) return a;
        return -.5 * v * v / (a * a) + v * v / Math.abs(a) > Math.abs(distance) ? -a : a;
    }
}
