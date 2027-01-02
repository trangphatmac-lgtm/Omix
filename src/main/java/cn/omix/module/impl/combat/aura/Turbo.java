package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.Parameter.Range;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.concurrent.ThreadLocalRandom;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Augustus PredictiveAimSolver. Each response tick is a separate snapshot simulation. */
final class Turbo {
    private int lastId;
    private Angle lastGoal;

    Aim solve(Node n, AimFrame f, Aim input, MotionHistory history) {
        Target t = input.target();
        Vec3d eye = mean(history, null, n.range("Player response")).add(0, f.eyeHeight(), 0);
        Vec3d feet = mean(history, t, n.range("Target response"));
        feet = lead(t.feet(), f.eye(), feet, eye, n.number("Min lead distance"));
        Box predicted = t.at(feet, true);
        Vec3d aim = clamp(eye, predicted.expand(-predicted.getLengthX() * .4, 0, -predicted.getLengthZ() * .4));
        float yaw = (float) (Math.toDegrees(Math.atan2(aim.z - eye.z, aim.x - eye.x)) - 90);
        float pitch = (float) f.start().pitch();
        float distance = (float) f.eye().distanceTo(clamp(f.eye(), t.box().expand(.1f)));
        if (distance <= 4) {
            double margin = Math.clamp((distance - 3) / 3.0, 0, 1);
            AngleRange overlap = AngleRange.overlap(history.pitchWindows(t, 6, true, margin), pitch);
            pitch = (float) overlap.clamp(pitch);
        }
        if (hold(f, t, history)) yaw = (float) wrap(f.start().yaw());

        Angle goal = new Angle(yaw, pitch);
        if (lastId != t.id() || lastGoal == null) lastGoal = goal;
        Range speed = n.range("Aim speed"), accel = n.range("Acceleration");
        double factor = n.number("Better acceleration");
        Angle start = f.start(), previous = history.previous();
        float maxY = sampleIntBounds(speed), maxP = sampleIntBounds(speed);
        float y = accelerate(start.yaw(), yaw, maxY, start.yaw() - previous.yaw(), accel,
                Math.min(Math.abs(lastGoal.yaw() - yaw) * factor, (int) speed.low()));
        float p = accelerate(start.pitch(), pitch, maxP, start.pitch() - previous.pitch(), accel,
                Math.min(Math.abs(lastGoal.pitch() - pitch) * factor, (int) speed.low()));
        lastId = t.id();
        lastGoal = goal;
        y = (float) wrap(y);

        double dy = Math.abs(wrap(y - start.yaw())), dp = Math.abs(p - start.pitch());
        if ((dp > .075 || dy > .075) && (dy < .075 || dp < .075 || dy / dp < .1 || dp / dy < .1)) {
            y += (float) jitter(n.number("Axis jitter"));
            p += (float) jitter(n.number("Axis jitter"));
        }
        Angle result = new Angle(y, p);
        return input.selected(f, goal, result).step(result, maxY, maxP);
    }

    private static Vec3d mean(MotionHistory history, Target t, Range bounds) {
        int low = (int) bounds.low(), high = (int) bounds.high();
        Vec3d sum = Vec3d.ZERO;
        for (int i = low; i <= high; i++) sum = sum.add(history.response(t, i).multiply(1.0 / (high - low + 1)));
        return sum;
    }

    /** The 0.1-block search checks 3D separation before restoring the predicted height. */
    private static Vec3d lead(Vec3d target, Vec3d player, Vec3d predicted, Vec3d eye, double min) {
        Vec3d axis = target.subtract(player).multiply(1, 0, 1);
        double length = axis.length();
        if (length < 1e-8 || predicted.subtract(eye).horizontalLength() >= min) return predicted;
        Vec3d result = predicted;
        for (double step = length; step < 10; step += .1) {
            result = axis.multiply(step / length).add(player).add(predicted.subtract(target));
            if (result.distanceTo(eye) > min) break;
        }
        return new Vec3d(result.x, predicted.y, result.z);
    }

    private static boolean hold(AimFrame f, Target t, MotionHistory history) {
        boolean justHit = t.hurtTime() >= 5 && f.controls().hurtTime() <= 5;
        Angle ray = centerPitch(f.start().yaw(), f.eye(), t.box().expand(.1f));
        if (new Trace(f, t, justHit ? .2 : -.3).hit(ray, 7) == null) return false;
        if (!justHit) return true;
        int now = history.now();
        Vec3d feet = history.targetAt(t, now, now + 1);
        Box next = t.at(feet, true).contract(.3);
        Vec3d eye = history.playerAt(now, now + 1).add(0, f.eyeHeight(), 0);
        return f.ray(next, eye, centerPitch(f.start().yaw(), eye, next), 7) != null;
    }

    private static Angle centerPitch(double yaw, Vec3d eye, Box box) {
        Vec3d close = clamp(eye, box);
        return new Angle(yaw, -Math.toDegrees(Math.atan2(box.getCenter().y - eye.y, close.subtract(eye).horizontalLength())));
    }

    private static float sampleIntBounds(Range r) {
        return (int) r.low() + ThreadLocalRandom.current().nextFloat() * ((int) r.high() - (int) r.low());
    }

    private static float accelerate(double start, float target, float max, double velocity, Range accel, double follow) {
        float speed = Math.abs((float) velocity), step = sampleIntBounds(accel);
        double average = ((int) accel.low() + (int) accel.high()) * .5;
        float distance = (target - (float) start) % 360f;
        if (distance > 180) distance -= 360;
        if (distance < -180) distance += 360;
        boolean accelerate = Math.abs(distance / Math.max(speed, 1)) > Math.abs((speed - (float) follow) / average);
        float limit = Math.clamp(speed + (accelerate ? step : -step), 0, max);
        return (float) start + Math.clamp(distance, -limit, limit);
    }
}
