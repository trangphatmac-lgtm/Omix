package cn.omix.module.impl.move;

import cn.omix.event.impl.MotionEvent;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.Vec3d;

final class ResyncFlightMode extends ResyncMovement {
    private static final double GLIDE_SUM = 1.0 + AIR_FRICTION + AIR_FRICTION * AIR_FRICTION;
    private static final double GLIDE_DECAY = AIR_FRICTION * AIR_FRICTION * AIR_FRICTION;

    private final Fly fly;

    ResyncFlightMode(Fly fly) {
        super(fly, fly.resyncSpeed, fly.resyncAutoJump, GLIDE_SUM, GLIDE_DECAY);
        this.fly = fly;
    }

    @Override
    boolean hoverEnabled() {
        return fly.resyncHover.getValue();
    }

    @Override
    boolean boostEnabled() {
        return !hoverEnabled() || fly.resyncHoverBoost.getValue();
    }

    @Override
    boolean applyProbeStep(MotionEvent event, ClientPlayerEntity player, Step step, boolean firstTick) {
        // The previous two steps reported the block top. Using the event's default XYZ here
        // would report the airborne player position before the queued correction is applied.
        if (isHoverProbe() && (step == null || step.pos() == null)) {
            event.setOnGround(false);
            event.setPositionOmitted(true);
            return false;
        }
        if (step == null) return false;
        event.setOnGround(step.onGround());
        Vec3d pos = step.pos();
        if (pos == null) return false;
        event.setX(pos.x);
        event.setY(pos.y);
        event.setZ(pos.z);
        return true;
    }
}
