package cn.omix.module.impl.world.scaffoldx;

import cn.omix.util.IMinecraft;
import injection.accessor.ClientPlayerEntityAccessor;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

record Aim(float yaw, float pitch) implements IMinecraft {
    static Aim camera() {
        return new Aim(mc.player.getYaw(), mc.player.getPitch());
    }

    static Aim sent() {
        ClientPlayerEntityAccessor player = (ClientPlayerEntityAccessor) mc.player;
        return new Aim(player.getLastYaw(), player.getLastPitch());
    }

    static Aim at(Vec3d eye, Vec3d point) {
        Vec3d delta = point.subtract(eye);
        return new Aim(MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90),
                (float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalLength())));
    }

    float distance(Aim other) {
        return (float) Math.hypot(MathHelper.wrapDegrees(other.yaw - yaw), other.pitch - pitch);
    }

    Aim toward(Aim goal, float horizontal, float vertical) {
        float distance = distance(goal);
        if (distance < 1e-6) return this;
        return new Aim(yaw + MathHelper.wrapDegrees(goal.yaw - yaw) * Math.min(1, horizontal / distance),
                pitch + (goal.pitch - pitch) * Math.min(1, vertical / distance));
    }

    Vec3d vector() { return Vec3d.fromPolar(pitch, yaw); }

    BlockHitResult trace(Vec3d eye, double range, RaycastContext.ShapeType shape) {
        return mc.world.raycast(new RaycastContext(eye, eye.add(vector().multiply(range)),
                shape, RaycastContext.FluidHandling.NONE, mc.player));
    }

    BlockHitResult trace(double range) {
        return trace(mc.player.getEyePos(), range, RaycastContext.ShapeType.OUTLINE);
    }
}
