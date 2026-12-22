package cn.omix.module.impl.world.scaffoldx;

import cn.omix.management.RotationManager;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.util.IMinecraft;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.concurrent.ThreadLocalRandom;

final class HypixelKeepY implements IMinecraft {
    private final ScaffoldX settings;
    private final BridgePath path;
    private int height = mc.player.getBlockY() - 1;
    private boolean climbing;
    private int groundBlocks;
    private boolean seenThisJump;
    private boolean timing = !mc.player.isOnGround();
    private int elapsed = timing ? -1 : 0;
    private boolean turnedInAir;
    private long lastAttempt = System.currentTimeMillis() - 600;
    float yawSpeed = 99;

    HypixelKeepY(ScaffoldX settings, BridgePath path) {
        this.settings = settings;
        this.path = path;
    }

    boolean pinned() {
        return !mc.player.hasStatusEffect(StatusEffects.JUMP_BOOST)
                && (!settings.rightClick.getValue() || mc.options.useKey.isPressed());
    }

    void tick() {
        boolean jump = mc.options.jumpKey.isPressed();
        if (!pinned() || climbing || jump || mc.player.isOnGround()) height = mc.player.getBlockY() - 1;
        climbing = pinned() && jump;
        if (timing) elapsed++;
    }

    BlockPos base(BlockPos feet) {
        return height > mc.player.getY() - 1 ? null : new BlockPos(feet.getX(), height, feet.getZ());
    }

    void jump() { seenThisJump = false; }

    void placed() { groundBlocks = mc.player.isOnGround() ? groundBlocks + 1 : 0; }

    private boolean diagonal(int margin) {
        float offset = Math.abs(MathHelper.wrapDegrees(path.yaw) % 90);
        return offset > margin && offset < 90 - margin;
    }

    private boolean readyToJump() {
        return groundBlocks >= (diagonal(20) ? settings.diagonalBlocks : settings.straightBlocks).getValue();
    }

    boolean autoJump() {
        return mc.currentScreen == null && pinned() && path.moving && mc.player.isOnGround() && readyToJump();
    }

    BlockHitResult hit(Placement placement, BlockHitResult hit) {
        int delay = (diagonal(20) ? settings.diagonalDelay : settings.straightDelay).getValue().intValue();
        if (pinned() && elapsed < delay && readyToJump()) return null;
        timing = false;
        lastAttempt = System.currentTimeMillis();
        if (placement.matches(hit)) return hit;
        if (!settings.aimCheck.getValue() || (!settings.strict.getValue() && hit.getType() == HitResult.Type.BLOCK
                && hit.getBlockPos().equals(placement.support()))) return placement.fallback();
        return null;
    }

    Aim aim(Placement target, int blocks) {
        if (target != null && !seenThisJump) {
            timing = seenThisJump = true;
            elapsed = 0;
        }
        if (mc.player.isOnGround()) turnedInAir = false;
        var info = mc.player.networkHandler.getPlayerListEntry(mc.player.getUuid());
        int ping = info == null ? 0 : Math.max(0, info.getLatency());
        if (System.currentTimeMillis() - lastAttempt > ping + 500L && blocks > 0) {
            yawSpeed = settings.idleSpeed.getValue();
            BlockPos under = mc.player.getBlockPos().down();
            return style(under, Direction.UP, Aim.at(mc.player.getEyePos(), under.toCenterPos().add(0, .5, 0)), true);
        }
        if (target == null) {
            if (!RotationManager.isOwner(settings.getName())) return null;
            return new Aim(RotationManager.currentRotations[0], RotationManager.currentRotations[1]);
        }
        yawSpeed = turnedInAir ? 39 : pinned() ? ThreadLocalRandom.current().nextFloat(84, 99) : settings.idleSpeed.getValue();
        if (pinned() && !mc.player.isOnGround()) turnedInAir = true;
        return style(target.support(), target.side(), target.aim(), false);
    }

    private boolean hits(Vec3d eye, BlockPos block, Direction side, Aim aim) {
        BlockHitResult hit = aim.trace(eye, 4, RaycastContext.ShapeType.OUTLINE);
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(block)
                && (!settings.strict.getValue() || hit.getSide() == side);
    }

    private Aim style(BlockPos block, Direction side, Aim original, boolean idle) {
        Vec3d eye = path.interactionEye(mc.player.getEntityPos(), false);
        float yaw = path.yaw;
        float pitch = original.pitch();
        Aim back = new Aim(yaw - 180, pitch);
        Aim left = new Aim(yaw - 135, pitch);
        Aim right = new Aim(yaw + 135, pitch);
        return switch (diagonal(20) ? "Normal" : settings.style.getValue()) {
            case "Offset" -> {
                Vec3d center = block.toCenterPos().add(Vec3d.of(side.getVector()).multiply(.5));
                Vec3d closest = PlacementSearch.clamp(new Box(block), eye).withAxis(side.getAxis(), center.getComponentAlongAxis(side.getAxis()));
                Aim shifted = Aim.at(eye, center.lerp(closest, settings.offset.getValue()));
                yield settings.strict.getValue() && !hits(eye, block, side, shifted) ? new Aim(original.yaw(), shifted.pitch()) : shifted;
            }
            case "Normal" -> {
                if (hits(eye, block, side, back)) yield back;
                if (hits(eye, block, side, left)) yield left;
                yield hits(eye, block, side, right) ? right : original;
            }
            case "Back" -> {
                if (idle || hits(eye, block, side, back)) yield back;
                yield settings.strict.getValue() || !(hits(eye, block, side, left) || hits(eye, block, side, right)) ? original : back;
            }
            default -> {
                boolean canDiagonal = hits(eye, block, side, left) || hits(eye, block, side, right);
                if (!idle && (!canDiagonal || diagonal(10))) yield hits(eye, block, side, back) ? back : original;
                Aim center = Aim.at(mc.player.getEntityPos(), mc.player.getBlockPos().toCenterPos());
                boolean preferRight = MathHelper.wrapDegrees(center.yaw() - yaw) > 0;
                Aim preferred = preferRight ? right : left;
                if (settings.strict.getValue() && !hits(eye, block, side, preferred)) yield preferRight ? left : right;
                yield preferred;
            }
        };
    }
}
