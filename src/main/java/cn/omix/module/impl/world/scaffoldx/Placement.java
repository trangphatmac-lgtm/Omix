package cn.omix.module.impl.world.scaffoldx;

import cn.omix.management.RotationManager;
import cn.omix.util.IMinecraft;
import cn.omix.util.player.RotationUtil;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

record Placement(BlockPos support, BlockPos target, Direction side, double minY, Vec3d point, Aim aim) implements IMinecraft {
    Aim rescueAim() {
        float[] reference = RotationManager.currentRotations;
        if (reference == null) reference = new float[]{mc.player.getYaw(), mc.player.getPitch()};
        float yaw = RotationUtil.getNearestRotation(support, side, reference, .1)[0];
        return new Aim(yaw, RotationUtil.getRotations(support)[1]);
    }

    boolean matches(BlockHitResult hit) {
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(support)
                && hit.getSide() == side && hit.getPos().y >= minY - 1e-6;
    }

    boolean valid() {
        return mc.world.getBlockState(target).isReplaceable()
                && (support.equals(target) || !mc.world.getBlockState(support).isReplaceable())
                && mc.world.getWorldBorder().contains(target) && !mc.world.isOutOfHeightLimit(target);
    }

    BlockHitResult fallback() {
        return new BlockHitResult(point, side, support, false);
    }

    static boolean farEnough(BlockHitResult hit, double minimum) {
        Vec3d delta = hit.getPos().subtract(mc.player.getEyePos());
        return switch (hit.getSide().getAxis()) {
            case X -> Math.abs(delta.x) >= minimum;
            case Z -> Math.abs(delta.z) >= minimum;
            case Y -> true;
        };
    }
}
