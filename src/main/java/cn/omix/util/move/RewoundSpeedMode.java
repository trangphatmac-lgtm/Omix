package cn.omix.util.move;

import cn.omix.event.impl.MoveEvent;
import cn.omix.util.IMinecraft;
import cn.omix.util.Util;
import cn.omix.util.player.MovementUtil;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/** Hop and friction state adapted from openadjust's RewoundSpeedMode. */
public final class RewoundSpeedMode implements IMinecraft {
    private double speed;
    private boolean started;
    private long damageAt;

    public void reset() {
        speed = 0.0;
        started = false;
        damageAt = 0L;
    }

    public void damaged() {
        damageAt = System.currentTimeMillis();
    }

    public void move(MoveEvent event, boolean restricted, boolean lowHop, boolean collisionPrediction,
                     double damageBoost) {
        move(event, restricted, lowHop, collisionPrediction, damageBoost, 0.0);
    }

    public void move(MoveEvent event, boolean restricted, boolean lowHop, boolean collisionPrediction,
                     double damageBoost, double disablerSpeed) {
        if (restricted) {
            speed = 0.0;
            started = false;
            return;
        }
        if (!MovementUtil.isMoving()) {
            speed = 0.0;
            started = false;
            if (!RewoundMovement.overVoid(mc.player.getBoundingBox())) {
                Vec3d velocity = mc.player.getVelocity();
                if (voidAhead()) {
                    event.setX(0.0);
                    event.setY(0.0);
                    mc.player.setVelocity(0.0, 0.0, velocity.z);
                } else {
                    event.setX(event.getX() * 0.82);
                    event.setZ(event.getZ() * 0.82);
                    mc.player.setVelocity(velocity.x * 0.82, velocity.y, velocity.z * 0.82);
                }
            }
            return;
        }

        int airborneTicks = mc.player.isOnGround() ? 0 : Util.offGroundTicks;
        // The source uses the global movement predictor history; player age is the host's join warmup.
        if (mc.player.age < 7) {
            started = false;
            return;
        }

        var tracker = instance.getRewoundTracker();
        double base = RewoundMovement.baseSpeed();

        if (airborneTicks == 0) {
            if (!lowHop || started) {
                if (mc.player.getVelocity().y <= 0.0) {
                    mc.player.jump();
                    event.setY(mc.player.getVelocity().y);
                }
                speed = base * 2.149;
            } else {
                speed = mc.player.hasStatusEffect(StatusEffects.SPEED) ? base * 1.35 - 0.01 : 0.377855;
                started = true;
            }
        } else if (airborneTicks == 1) {
            speed -= (speed - base) * 0.66;
            if (damageAt + 500 > System.currentTimeMillis()) speed *= damageBoost;
        } else {
            speed = RewoundMovement.calculateFriction(tracker.lastDistance(), base);
            started = false;
        }

        double minimum = airborneTicks < 2 && disablerSpeed > base && tracker.canBoostSpeed() ? disablerSpeed : base;
        speed = Math.max(speed, minimum);
        float direction = (float) tracker.direction();
        double x = -Math.sin(direction) * speed;
        double z = Math.cos(direction) * speed;
        event.setX(x);
        event.setZ(z);
        mc.player.setVelocity(x, mc.player.getVelocity().y, z);

        if (mc.player.age < 13 || mc.player.hasStatusEffect(StatusEffects.JUMP_BOOST)) return;
        if (lowHop && started && !shouldFullJump(collisionPrediction, x, z)) {
            if (airborneTicks == 1) {
                setVertical(event, -0.0784D);
                started = false;
            }
        } else if (airborneTicks == 4) {
            setVertical(event, event.getY() - 0.045);
        } else if (airborneTicks == 5) {
            setVertical(event, event.getY() - 0.175);
        }
    }

    private void setVertical(MoveEvent event, double y) {
        Vec3d velocity = mc.player.getVelocity();
        mc.player.setVelocity(velocity.x, y, velocity.z);
        event.setY(y);
    }

    private boolean voidAhead() {
        Vec3d velocity = mc.player.getVelocity();
        double length = Math.hypot(velocity.x, velocity.z);
        if (length == 0) return false;
        double scale = Math.max(0.5, length) / length;
        return RewoundMovement.overVoid(mc.player.getBoundingBox().offset(velocity.x * scale, 0, velocity.z * scale));
    }

    private boolean shouldFullJump(boolean collisionPrediction, double x, double z) {
        if (!collisionPrediction) return false;
        if (mc.player.horizontalCollision) return true;
        for (int i = 1; i <= 4; i++) {
            Box predicted = mc.player.getBoundingBox().offset(x * i, 0.0, z * i);
            if (!mc.world.isSpaceEmpty(mc.player, predicted) || RewoundMovement.overVoid(predicted)) return true;
        }
        return false;
    }
}
