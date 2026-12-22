package cn.omix.module.impl.world.scaffoldx;

import cn.omix.util.IMinecraft;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/** Sprint uses a collider scan and a separate, ten-tick post-placement yaw sequence. */
final class HypixelSprint implements IMinecraft {
    private Aim aim = new Aim(mc.player.getYaw(), 83);
    private int ticks;
    private boolean started;
    private float previousHead = mc.player.getYaw();
    private float head = previousHead;

    Aim aim() { return aim; }

    void render(cn.omix.event.impl.RenderRotationEvent event) {
        event.setRotation(new float[]{head, aim.pitch()});
        event.setLastRotation(new float[]{previousHead, event.getLastRotation()[1]});
    }

    Placement plan(float movementYaw, boolean hasBlock) {
        previousHead = head;
        head = previousHead + MathHelper.wrapDegrees(movementYaw - 180 - previousHead);
        if (ticks > 0) ticks--;
        BlockPos under = mc.player.getBlockPos().down();
        Placement target = hasBlock && mc.world.isAir(under) ? scan(under, movementYaw) : null;
        boolean jump = mc.options.jumpKey.isPressed();
        if (target != null) {
            aim = target.aim();
            if (jump && mc.player.isOnGround()) target = null;
            else ticks = 10;
        }
        float exit = movementYaw + 45;
        int flick = Math.abs(MathHelper.wrapDegrees(exit - aim.yaw())) > 60 ? 8 : 9;
        if (ticks == flick && !jump && started) aim = new Aim(exit, aim.pitch());
        if (jump && mc.player.isOnGround()) aim = new Aim(movementYaw, aim.pitch());
        started = true;
        return target;
    }

    private Placement scan(BlockPos under, float movementYaw) {
        BlockPos support = null;
        Direction side = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (int x = -3; x <= 3; x++) {
            for (int y = -2; y <= 0; y++) {
                for (int z = -3; z <= 3; z++) {
                    BlockPos pos = under.add(x, y, z);
                    double distance = mc.player.getEntityPos().squaredDistanceTo(pos.toCenterPos());
                    if (distance >= nearest || mc.world.getBlockState(pos).isReplaceable()) continue;
                    Direction face = toward(-x, -y, -z);
                    if (face == Direction.DOWN) continue;
                    nearest = distance;
                    support = pos;
                    side = face;
                }
            }
        }
        if (support == null || !mc.world.getBlockState(support.offset(side)).isReplaceable()) return null;
        Vec3d eye = mc.player.getEyePos();
        if (eye.squaredDistanceTo(support.toCenterPos()) > MathHelper.square(mc.player.getBlockInteractionRange())) return null;
        // Original order: 0, -1, +1 ... -20, +20, -22, +22 ... -180, +180.
        for (int offset = 0; offset <= 180; offset += offset < 20 ? 1 : 2) {
            Placement result = scanPitch(eye, support, side, movementYaw + 90 - offset);
            if (result != null) return result;
            if (offset == 0 || offset == 180) continue;
            result = scanPitch(eye, support, side, movementYaw + 90 + offset);
            if (result != null) return result;
        }
        return null;
    }

    private static Direction toward(int x, int y, int z) {
        if (Math.abs(x) >= Math.abs(y) && Math.abs(x) >= Math.abs(z)) return x > 0 ? Direction.EAST : Direction.WEST;
        if (Math.abs(y) >= Math.abs(z)) return y > 0 ? Direction.UP : Direction.DOWN;
        return z > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private Placement scanPitch(Vec3d eye, BlockPos block, Direction face, float yaw) {
        // Intersect the horizontal ray with the support footprint first. Only pitches in
        // this interval can reach the block, which avoids thousands of world raycasts.
        Vec3d look = Vec3d.fromPolar(0, yaw);
        double x0 = (block.getX() - eye.x) / look.x, x1 = (block.getX() + 1 - eye.x) / look.x;
        double z0 = (block.getZ() - eye.z) / look.z, z1 = (block.getZ() + 1 - eye.z) / look.z;
        double enter = Math.max(0, Math.max(Math.min(x0, x1), Math.min(z0, z1)));
        double exit = Math.min(4.5, Math.min(Math.max(x0, x1), Math.max(z0, z1)));
        if (exit < enter) return null;
        double min = Math.toDegrees(Math.atan2(eye.y - block.getY() - 1, exit)) - .001;
        double max = Math.toDegrees(Math.atan2(eye.y - block.getY(), enter)) + .001;
        for (int pitch = 0; pitch <= 90 && pitch <= max; pitch += pitch < 20 ? 1 : 2) {
            if (pitch < min) continue;
            Aim candidate = new Aim(yaw, pitch);
            BlockHitResult hit = candidate.trace(eye, 4.5, RaycastContext.ShapeType.COLLIDER);
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(block) && hit.getSide() == face) {
                return new Placement(block, block.offset(face), face, block.getY(), hit.getPos(), candidate);
            }
        }
        return null;
    }
}
