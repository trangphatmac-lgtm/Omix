package cn.omix.module.impl.move;

import cn.omix.event.impl.MotionEvent;
import cn.omix.module.value.impl.BoolValue;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.Vec3d;

final class ResyncFlightMode extends ResyncMovement {
    private static final double GLIDE_SUM = 1.0 + AIR_FRICTION + AIR_FRICTION * AIR_FRICTION;
    private static final double GLIDE_DECAY = AIR_FRICTION * AIR_FRICTION * AIR_FRICTION;

    private final BoolValue hover;

    ResyncFlightMode(Fly fly) {
        super(fly, fly.resyncSpeed, fly.resyncAutoJump, GLIDE_SUM, GLIDE_DECAY);
        hover = fly.resyncHover;
    }

    @Override
    boolean hoverEnabled() {
        return hover.getValue();
    }

    @Override
    boolean applyProbeStep(MotionEvent event, ClientPlayerEntity player, Step step, boolean firstTick) {
        // Waiting ticks use normal movement packets. A step may change only the ground flag.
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
