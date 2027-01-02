package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import static cn.omix.module.impl.combat.aura.AimFrame.*;
import static cn.omix.module.impl.combat.aura.AngleRange.delta;

/** Three 16.6 ms mouse samples per tick, with separate intended and observed angular positions. */
final class Noise3Mouse {
    private static final double UNIT = .15;
    private static final String[] SPEEDS = {"Aim speed", "Large speed", "Initial speed", "Pre decel", "Post decel", "Fast decel"};
    private final Noise3Samples s;
    private final Node n;
    private final Overshoot yawMiss, pitchMiss;
    private final float verticalOffset = (float) jitter(200);
    private double acceleration, cap = Double.POSITIVE_INFINITY, pre, post, fastPost, fastThreshold, largeSpeed;
    private double resyncRate = .5;
    private int threshold = -1, cooldown, resyncTimer, noiseTimer;
    private boolean pending, queued, resyncAtGoal, quiet;
    private Plane velocity = Plane.ZERO, previous = Plane.ZERO, last = Plane.ZERO;
    private Angle base, actual;

    Noise3Mouse(Noise3Samples samples) {
        s = samples;
        n = s.node;
        yawMiss = new Overshoot("Yaw overshoot ");
        pitchMiss = new Overshoot("Pitch overshoot ");
    }

    void initialize(Angle current, Angle prior) {
        base = actual = current;
        velocity = new Plane(delta(prior.yaw(), current.yaw()) / UNIT / 3, prior.dp(current) / UNIT / 3);
        threshold = -1;
        configure(true);
    }

    private void configure(boolean initial) {
        acceleration = s.interval(initial ? "Initial speed" : "Aim speed") / 100 * 20;
        pre = s.interval("Pre decel");
        post = s.interval("Post decel");
        fastPost = s.interval("Fast decel");
        fastThreshold = n.number("Fast threshold");
        largeSpeed = s.interval("Large speed") / 100 * 20;
        clearCap();
    }

    void clearCap() { cap = Double.POSITIVE_INFINITY; }
    Angle actual() { return actual; }

    private void resync() {
        if (cooldown > 0) queued = true;
        else {
            cooldown = (int) (s.integer("Resync delay ms") / 16.6);
            queued = false;
            pending = true;
        }
    }

    private void chances() {
        if (resyncTimer == 0) {
            resyncAtGoal = chance(n.number("Resync on goal %"));
            resyncTimer = s.integer("Resync recheck ticks");
        } else resyncTimer--;
        if (noiseTimer == 0) {
            quiet = chance(n.number("Remove near noise %"));
            noiseTimer = s.integer("Recheck ticks");
        } else noiseTimer--;
    }

    private Plane distance(Angle goal) {
        return new Plane(delta(base.yaw(), goal.yaw()) / UNIT, base.dp(goal) / UNIT);
    }

    boolean move(Angle goal, double yawRate, int horizon) {
        chances();
        Plane remaining = distance(goal);
        if (remaining.length() * UNIT > n.number("Large turn")) acceleration = largeSpeed;
        double carry = yawRate / UNIT;
        if (!Double.isFinite(cap) && horizon >= 0) {
            int steps = horizon * 3 + 3;
            cap = Math.max(solve(steps, remaining.x(), velocity.x(), approaching(remaining.x(), carry), acceleration),
                    solve(steps, remaining.y(), velocity.y(), 0, acceleration));
        }

        Plane noisy = Plane.ZERO, intended = Plane.ZERO;
        boolean reached = false;
        for (int i = 0; i < 3; i++) {
            Step step = advance(remaining.subtract(intended), carry, 3 - i);
            noisy = noisy.add(step.noisy);
            intended = intended.add(step.clean);
            reached |= step.reached;
            if (cooldown > 0) cooldown--;
            if (cooldown == 0 && queued) resync();
            if (pending) {
                base = actual;
                remaining = distance(goal);
                pending = false;
            }
        }
        if (reached) {
            if (resyncAtGoal) resync();
            configure(false);
            threshold = -1;
        }
        for (String key : SPEEDS) s.step(key);
        base = new Angle(wrap(base.yaw() + intended.x() * UNIT), base.pitch() + intended.y() * UNIT);
        actual = new Angle(wrap(actual.yaw() + noisy.x() * UNIT), actual.pitch() + noisy.y() * UNIT);
        return reached;
    }

    private record Step(Plane noisy, Plane clean, boolean reached) {}

    private Step advance(Plane dist, double carry, int remaining) {
        // The original computes a cap for lookahead, but simulateSingleSubstep reads baseAcceleration.
        double speed = n.flag("Apply lookahead cap") ? Math.min(acceleration, cap) : acceleration;
        carry = approaching(dist.x(), carry);
        Axis pitch = trajectory(dist.y(), velocity.y(), 0, speed, speed);
        double a = solve(pitch.steps, dist.x(), velocity.x(), carry, speed);
        Axis yaw = trajectory(dist.x(), velocity.x(), carry, a, speed);
        if (yaw.steps > pitch.steps || a > speed) {
            yaw = trajectory(dist.x(), velocity.x(), carry, speed, speed);
            double b = solve(yaw.steps, dist.y(), velocity.y(), 0, speed);
            pitch = trajectory(dist.y(), velocity.y(), 0, b, speed);
        }
        if (threshold >= yaw.steps || threshold >= pitch.steps) {
            resync();
            threshold = -1;
        }
        if (threshold == -1) {
            threshold = (int) (Math.max(yaw.steps, pitch.steps) * resyncRate);
            resyncRate = s.decimal("Resync rate");
        }
        double vy = yaw.velocity, vp = pitch.velocity;
        if (n.flag("Additional smoothing")) {
            vy = smoothAxis(previous.x(), last.x(), vy, "Yaw smoothing");
            vp = smoothAxis(previous.y(), last.y(), vp, "Pitch smoothing");
        }
        previous = last;
        last = new Plane(vy, vp);
        s.step("Disturbance");
        double crossY = s.strength("Disturbance", 0), crossP = s.strength("Disturbance", verticalOffset);
        double my = yawMiss.apply(yaw.position), mp = pitchMiss.apply(pitch.position);
        if (yawMiss.affectsVelocity) vy = lerp(velocity.x(), vy, my);
        if (pitchMiss.affectsVelocity) vp = lerp(velocity.y(), vp, mp);
        velocity = new Plane(vy, vp);
        if (quiet && remaining >= yaw.steps && remaining >= pitch.steps) {
            crossP = crossY = 0;
            my = mp = 1;
        }
        Plane noisy = new Plane(yaw.position * my + pitch.position * crossY, pitch.position * mp + yaw.position * crossP);
        return new Step(noisy, new Plane(yaw.position, pitch.position), yaw.steps < 2 && pitch.steps < 2);
    }

    private static double approaching(double distance, double speed) {
        return distance != 0 && Math.signum(distance) != Math.signum(speed) ? 0 : Math.abs(speed);
    }

    private double smoothAxis(double before, double last, double next, String key) {
        if (Math.abs(before) > Math.abs(last) && Math.abs(next) > Math.abs(last)
                && Math.signum(before) == Math.signum(last) && Math.signum(last) == Math.signum(next)) {
            return lerp(last, next, 1 - s.smoothing(key));
        }
        return next;
    }

    /** Preserve reverse deceleration while fitting the forward acceleration to a discrete duration. */
    private double solve(int steps, double distance, double velocity, double targetVelocity, double speed) {
        double lo = .001, hi = speed;
        for (int i = 0; i < 100; i++) {
            double mid = (lo + hi) * .5;
            int count = trajectory(distance, velocity, targetVelocity, mid, speed).steps;
            if (count < steps) hi = mid;
            else if (count == steps) return mid;
            else lo = mid;
            if (Math.abs(hi - lo) < 1e-9) break;
        }
        return (lo + hi) * .5;
    }

    /** Only the first sample and the trajectory length are consumed, so no 1000-entry lists are allocated. */
    record Axis(int steps, double velocity, double position) {}

    Axis trajectory(double distance, double v, double targetVelocity, double accel, double reversal) {
        double left = distance, firstVelocity = 0, firstPosition = 0;
        int i = 0;
        for (; i < 1000 && left != 0; i++) {
            double requested = (targetVelocity + Math.sqrt(2 * accel * pre * Math.abs(left))) * Math.signum(left) - v;
            double max = accel;
            if (Math.signum(left) != Math.signum(v)) {
                max = reversal * (Math.abs(v) > fastThreshold / UNIT / 3 ? fastPost : post);
            } else if (Math.signum(requested) != Math.signum(left)) max = Double.POSITIVE_INFINITY;
            v += Math.clamp(requested, -max, max);
            left -= v;
            double position = v;
            if (Math.signum(left) != Math.signum(distance)) {
                v = targetVelocity * Math.signum(distance);
                left = 0;
                position = distance;
            }
            if (i == 0) {
                firstVelocity = v;
                firstPosition = position;
            }
            if (Math.abs(left) > 180 / UNIT) left = (Math.abs(left) - 180 / UNIT) * -Math.signum(left);
        }
        return new Axis(i, firstVelocity, firstPosition);
    }

    private final class Overshoot {
        private final String prefix, signal;
        private final boolean affectsVelocity, absolute;
        private final double[] buffer;
        private final double sharpness;
        private double maxMiss, sum;
        private int suppressed, cursor;

        Overshoot(String prefix) {
            this.prefix = prefix;
            signal = prefix + "Miss strength";
            buffer = new double[n.integer(prefix + "Buffer size")];
            affectsVelocity = n.flag(prefix + "Apply to speed");
            absolute = n.flag(prefix + "Absolute miss");
            sharpness = n.number(prefix + "Sharpness");
            maxMiss = s.decimal(prefix + "Max miss");
        }

        double apply(double d) {
            s.step(signal);
            if (suppressed > 0) {
                suppressed--;
                return 1;
            }
            double scale = 1 + s.interval(signal, sharpness);
            sum -= buffer[cursor];
            sum += buffer[cursor] = (d - scale * d) * UNIT;
            cursor = (cursor + 1) % buffer.length;
            if ((absolute ? Math.abs(sum) : sum) >= maxMiss) {
                java.util.Arrays.fill(buffer, 0);
                sum = 0;
                maxMiss = s.decimal(prefix + "Max miss");
                suppressed = s.integer(prefix + "Suppress ticks");
                if (suppressed > 0) return 1;
            }
            return scale;
        }
    }
}
