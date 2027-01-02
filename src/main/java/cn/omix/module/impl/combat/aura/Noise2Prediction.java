package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import static cn.omix.module.impl.combat.aura.AimFrame.*;
import static cn.omix.module.impl.combat.aura.AngleRange.delta;

/** Reaction scheduling and regression of each horizontal hitbox edge (Augustus Noise2). */
final class Noise2Prediction {
    record Bounds(AngleRange yaw, double slope, boolean widened, boolean stationary) {}
    private record Sample(double yaw, double slope) {}
    private record Trend(double base, double slope, double intercept, int duration) {
        Sample project(double predictedEdge, double scale) {
            double excursion = slope * duration + intercept;
            AngleRange possible = AngleRange.yaw(base + excursion, base - excursion);
            double factor = Math.clamp(possible.yawPosition(predictedEdge), 0, 1);
            double projected = wrap(possible.at(factor));
            double offset = factor < .5 ? intercept : -intercept;
            double speed = (delta(base, projected) - offset) / duration * scale;
            return new Sample(wrap(base + speed * duration + offset), speed);
        }
    }

    private int reaction, lastReset;
    private float errorPhase;

    Noise2Prediction(int now) { reaction = lastReset = now; }

    Bounds update(Node n, MotionHistory h, Target target, double yaw) {
        int now = h.now();
        Parameter.Range delay = n.range("Reaction ticks");
        if (now - reaction > delay.high() || n.flag("Extra accuracy") && now - lastReset > delay.high()) {
            reaction = lastReset = now - exclusiveTicks(delay);
        }
        if (reaction < now && chance(n.number("Correction %"))) {
            Vec3d predicted = h.targetAt(target, reaction, now).subtract(h.playerAt(reaction, now));
            Vec3d actual = target.feet().subtract(h.frame().feet());
            double angle = Math.toDegrees(Math.atan2(predicted.z, predicted.x) - Math.atan2(actual.z, actual.x));
            if (predicted.subtract(actual).horizontalLength() < .2 && Math.abs(wrap(angle)) < 2) {
                reaction = Math.max(now - ticks(n.range("Correction delay")), 0);
            }
        }

        int ahead = ticks(n.range("Lookahead"));
        int minimum = (int) Math.round(n.range("Lookahead").low());
        int extra = ahead - minimum;
        Bounds predicted = predict(n, h, target, now + ahead, n.integer("Attention"));
        if (extra > 0 && predicted != null && Math.abs(predicted.slope) > 30.0 / extra) {
            predicted = predict(n, h, target, now + minimum, 3);
        }
        AngleRange range = (predicted == null ? AngleRange.yaw(yaw, yaw) : predicted.yaw).expand(n.number("Inaccuracy"));
        Box reference = target.at(new Vec3d(3.4, 0, 0), true);
        double minWidth = AngleRange.yaw(Vec3d.ZERO, reference).width();
        boolean widened = Math.abs(wrap(range.width())) < minWidth;
        if (widened) range = range.radius(minWidth / 2);
        return new Bounds(range, predicted == null ? 0 : predicted.slope, widened, predicted == null);
    }

    private Bounds predict(Node n, MotionHistory h, Target target, int end, int attention) {
        Trend left = trend(h, target, end, attention, false);
        Trend right = trend(h, target, end, attention, true);
        if (left == null || right == null) return null;
        Vec3d player = h.playerAt(reaction, end);
        Box box = target.at(h.targetAt(target, reaction, end), true);
        AngleRange actual = AngleRange.yaw(player, box).expand(n.number("Inaccuracy"));
        errorPhase += (float) lerp(1.0 / 60, .05, 1 - n.number("Error smoothing"));
        if (errorPhase > 1000) errorPhase -= 1000;
        double scale = 1 + interpolate(n.range("Prediction error"), Math.abs(Simplex.noise(errorPhase, 0)));
        Sample a = left.project(wrap(actual.low()), scale), b = right.project(wrap(actual.high()), scale);
        return new Bounds(AngleRange.yaw(a.yaw, b.yaw), (a.slope + b.slope) * .5, false, false);
    }

    private Trend trend(MotionHistory h, Target target, int end, int attention, boolean high) {
        int first = reaction - attention + 1, count = 0;
        double base = 0, previous = 0, y = 0, sum = 0, sumXY = 0;
        for (int tick = first; tick <= reaction; tick++) {
            Vec3d from = h.frame(tick).feet();
            Box b = target.at(h.at(target, tick).feet(), true);
            AngleRange bounds = AngleRange.yaw(from, b);
            double angle = wrap(high ? bounds.high() : bounds.low());
            if (tick == first) base = angle;
            else {
                double d = delta(previous, angle);
                if (Math.abs(d) > 90 || from.x > b.minX && from.x < b.maxX && from.z > b.minZ && from.z < b.maxZ) break;
                y += d;
            }
            previous = angle;
            sum += y;
            sumXY += count * y;
            count++;
        }
        if (count < 2) return null;
        double meanX = (count - 1) * .5;
        double slope = (sumXY - meanX * sum) / (count * (count * count - 1) / 12.0);
        double intercept = sum / count - slope * meanX;
        return new Trend(base, Math.abs(slope), Math.abs(intercept), end - first);
    }
}
