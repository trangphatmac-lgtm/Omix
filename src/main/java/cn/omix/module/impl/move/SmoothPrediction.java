package cn.omix.module.impl.move;

/** Times one sprint jump without changing the player's movement vector. */
final class SmoothPrediction {
    private static final int MAX_JUMP_TICKS = 40;
    private static final double AIR_DRAG = 0.91F;
    private static final double SPRINT_ACCELERATION = 0.025999999F;
    private static final double SURPLUS = 0.06; // Three milliseconds for frame rounding at 20 TPS.
    private static final float MIN_TIMER = 0.5F;
    private static final float MAX_TIMER = 1.25F;
    private static final double MAX_AIR_CHANGE = 0.04;

    private int jumpTicks;
    private int elapsed;
    private double balance;
    private double targetSpeed;
    private float previousTimer;

    void start(double velocityY, double gravity) {
        reset();
        if (velocityY <= 0 || gravity <= 0) return;

        // Include the move that lands. Stop at the takeoff height even when jumping off a ledge.
        double height = 0;
        for (int tick = 1; tick <= MAX_JUMP_TICKS; tick++) {
            if (Math.abs(velocityY) < 0.003) velocityY = 0;
            height += velocityY;
            if (height <= 0) {
                jumpTicks = tick;
                return;
            }
            velocityY = (velocityY - gravity) * 0.98F;
        }
    }

    boolean active() {
        return elapsed < jumpTicks;
    }

    float tick(double distance, double velocity, double input, boolean onGround, float progress) {
        if (!active() || distance < 1.0E-5 || (onGround && elapsed == 0)) {
            reset();
            return 1.0F;
        }

        // The frame that crossed the tick boundary already covered part of this
        // move at the previous rate. Only the rest will use the new multiplier.
        balance += progress * (1.0 / previousTimer - 1.0);
        double fraction = 1.0 - progress;

        updateTargetSpeed(distance, velocity, input, fraction);

        // Scaling by the same timer preserves the X/Z ratio on a straight run.
        double timer = targetSpeed / distance;
        // Takeoff and the first air move have different friction. Smooth only after that transition.
        if (elapsed >= 2) {
            timer = Math.clamp(timer, previousTimer - MAX_AIR_CHANGE, previousTimer + MAX_AIR_CHANGE);
        }
        float applied = (float) Math.clamp(timer, MIN_TIMER, MAX_TIMER);
        if (balance + fraction * (1.0 / applied - 1.0) < 0) {
            // The time budget takes precedence over the smoothing limit.
            applied = Math.max(MIN_TIMER, Math.nextDown((float) (fraction / (fraction - balance))));
        }
        balance += fraction * (1.0 / applied - 1.0);
        previousTimer = applied;
        elapsed++;
        if (onGround || !active()) reset();
        return applied;
    }

    private void updateTargetSpeed(double distance, double velocity, double input, double fraction) {
        // Check the budget at every possible landing tick, including the slowest
        // part of a jump from rest. Keep the same target unless it would overspend.
        double acceleration = Math.min(input, 1.0) * SPRINT_ACCELERATION;
        double projected = distance * fraction;
        for (int i = 0; i < jumpTicks - elapsed; i++) {
            double ticks = fraction + i;
            double time = ticks + Math.min(1.0, ticks) * SURPLUS - balance;
            if (time > 0) targetSpeed = Math.min(targetSpeed, projected / time);

            velocity += acceleration;
            projected += velocity;
            velocity *= AIR_DRAG;
        }
    }

    void reset() {
        jumpTicks = 0;
        elapsed = 0;
        balance = 0;
        targetSpeed = Double.POSITIVE_INFINITY;
        previousTimer = 1.0F;
    }
}
