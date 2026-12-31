package cn.omix.module.impl.move;

import cn.omix.event.impl.MotionEvent;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.Vec3d;

final class GrimResyncSpeedMode extends ResyncMovement {
    private static final double GLIDE_DECAY = Math.pow(AIR_FRICTION, 4);
    private static final double GLIDE_SUM = (1.0 - GLIDE_DECAY) / (1.0 - AIR_FRICTION);

    GrimResyncSpeedMode(Speed speed) {
        super(speed, speed.resyncSpeed, speed.resyncAutoJump, GLIDE_SUM, GLIDE_DECAY);
    }

    @Override
    boolean hoverEnabled() {
        return false;
    }

    @Override
    boolean applyProbeStep(MotionEvent event, ClientPlayerEntity player, Step step, boolean firstTick) {
        if (step == null) {
            // Speed holds its last reported position while waiting for the correction.
            if (!firstTick) event.setCancelled();
            return firstTick;
        }
        Vec3d pos = step.pos() != null ? step.pos() : player.getEntityPos();
        event.setX(pos.x);
        event.setY(pos.y);
        event.setZ(pos.z);
        event.setOnGround(step.onGround());
        return true;
    }
}
