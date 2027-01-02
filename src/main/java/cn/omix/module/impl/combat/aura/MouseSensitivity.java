package cn.omix.module.impl.combat.aura;

import java.util.concurrent.ThreadLocalRandom;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Augustus Default and Advanced sensitivity fixes. Candidate testing and the post node share this math. */
final class MouseSensitivity {
    private final float unit;
    private final int[] steps;

    MouseSensitivity(AimFrame frame) {
        unit = (float) (frame.gcd() / .15);
        steps = new int[Math.max(0, frame.controls().frames() - 1)];
    }

    Angle fix(Angle start, Angle goal) {
        float y = (float) start.yaw(), p = (float) start.pitch();
        float toY = (float) goal.yaw(), toP = (float) goal.pitch();
        if (y == toY && p == toP) return goal;
        if (steps.length != 0) {
            int dx = (int) Math.round(6.6666665f * AngleRange.delta(y, toY) / unit);
            int dy = Math.round((6.6666665f * toP - 6.6666665f * p) / unit * -1f);
            y = distribute(y, dx, false);
            p = distribute(p, dy, true);
        }
        int x = (int) (6.6666665f * AngleRange.delta(y, toY) / unit);
        int z = (int) ((6.6666665f * toP - 6.6666665f * p) / unit) * -1;
        return new Angle((float) (y + x * unit * .15), (float) (p - z * unit * .15));
    }

    Angle defaultFix(Angle start, Angle goal) {
        float y = (float) start.yaw(), p = (float) start.pitch();
        int x = (int) ((6.667 * (float) goal.yaw() - 6.667 * y) / unit);
        int z = (int) ((6.667 * (float) goal.pitch() - 6.667 * p) / unit) * -1;
        return new Angle((float) (y + x * unit * .15), (float) (p - z * unit * .15));
    }

    private float distribute(float angle, int total, boolean pitch) {
        double step = (double) total / (steps.length + 1), accumulated = 0;
        int sum = 0;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < steps.length; i++) {
            accumulated += step;
            int delta = (int) Math.round(accumulated - sum);
            sum += delta;
            int at = random.nextInt(i + 1);
            steps[i] = steps[at];
            steps[at] = delta;
        }
        for (int delta : steps) {
            angle = (float) (angle + (pitch ? -1 : 1) * delta * unit * .15);
            if (pitch) angle = Math.clamp(angle, -90, 90);
        }
        return angle;
    }
}
