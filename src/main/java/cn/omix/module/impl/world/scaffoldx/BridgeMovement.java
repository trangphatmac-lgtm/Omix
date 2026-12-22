package cn.omix.module.impl.world.scaffoldx;

import cn.omix.event.impl.MoveInputEvent;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.util.IMinecraft;
import cn.omix.util.Util;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;

import static cn.omix.module.impl.world.scaffoldx.ScaffoldRotation.sample;
import static cn.omix.module.impl.world.scaffoldx.ScaffoldRotation.ticks;

final class BridgeMovement implements IMinecraft {
    private final ScaffoldX settings;
    private final BridgePath path;
    private int sneakCount, sneakInterval, safetyTicks, groundTicks, jumpDelay;
    private int walkTicks, walkSneakTicks, strafeTicks;
    private float sneakDistance, walkDistance;
    private Vec3d safeCenter;
    private boolean telly, wasSneaking, hypixelStrafe, jumped;
    private boolean aimRight;
    private float breezeDistance = .45F;
    private float breezeStrafe;
    private long lastGap;

    BridgeMovement(ScaffoldX settings, BridgePath path) {
        this.settings = settings;
        this.path = path;
        walkDistance = sample(settings.walkDistance);
        resetSneak();
    }

    void tick() {
        if (telly != settings.tellyEnabled()) {
            telly = settings.tellyEnabled();
            groundTicks = 0;
            jumpDelay = ticks(settings.jumpDelay);
        }
        if (telly && mc.player.isOnGround()) groundTicks++;
        if (wasSneaking != settings.sneakEnabled()) resetSneak();
        if (!settings.onEdge()) {
            walkTicks = walkSneakTicks = 0;
            safeCenter = null;
        }
        if (!settings.edgeSafety.getValue()) safetyTicks = 0;
        if (hypixelStrafe && (!settings.strafe.getValue() || !settings.hypixel.getValue())) slowDown();
        hypixelStrafe = settings.strafe.getValue() && settings.hypixel.getValue();
        jumped = false;
    }

    private void resetSneak() {
        wasSneaking = settings.sneakEnabled();
        sneakCount = 0;
        sneakInterval = ticks(settings.blocksToSneak);
        sneakDistance = sample(settings.edgeDistance);
    }

    void placed() {
        if (settings.sneakEnabled() && ++sneakCount > sneakInterval) resetSneak();
    }

    void jump() {
        jumped = true;
        if (telly) {
            groundTicks = 0;
            jumpDelay = ticks(settings.jumpDelay);
        }
    }

    boolean down() {
        return settings.normal() && settings.down.getValue() && mc.options.sneakKey.isPressed();
    }

    boolean descending() {
        if (!down()) return false;
        BlockPos floor = mc.player.getBlockPos().down(2);
        return mc.world.getBlockState(floor).isSideSolidFullSquare(mc.world, floor, Direction.UP);
    }

    boolean sneak() {
        return settings.sneakEnabled() && sneakCount == 0 && !descending() && !mc.player.getAbilities().flying
                && (!settings.sneakGround.getValue() || mc.player.isOnGround()) && path.nearEdge(sneakDistance);
    }

    boolean straight() {
        return telly && Util.offGroundTicks <= settings.straightTicks.getValue() && groundTicks >= jumpDelay;
    }

    boolean tellyJump(int blocks, boolean rotating) {
        return telly && path.moving && mc.player.isOnGround() && blocks > 0
                && (settings.jumpAim.is("Look down") || groundTicks >= jumpDelay
                && (!rotating || settings.straightTicks.getValue() == 0));
    }

    Aim bridgeAim(Placement target) {
        if (!path.moving) {
            return target == null ? null : new Aim((float) Math.floor(target.aim().yaw() / 90) * 90 + 45, 75);
        }
        float yaw = (float) Math.rint((path.yaw + 180) / 45) * 45;
        if (yaw % 90 != 0) return new Aim(yaw, 75.6F);
        if (!settings.godBridge()) return new Aim(yaw, 80);
        if (mc.player.isOnGround()) {
            Vec3d pos = mc.player.getEntityPos();
            BlockPos feet = mc.player.getBlockPos();
            aimRight = !BlockPos.ofFloored(pos.add(Vec3d.fromPolar(0, yaw - 90).multiply(.5))).equals(feet);
            BlockPos behind = BlockPos.ofFloored(pos.add(Vec3d.fromPolar(0, yaw).multiply(.6)));
            if (mc.world.isAir(feet.down()) && mc.world.isAir(behind.down())) aimRight = !aimRight;
        }
        return new Aim(yaw + (aimRight ? 45 : -45), 75.7F);
    }

    void input(MoveInputEvent event, Placement placement, Aim applied, int blocks, ScaffoldRotation rotation) {
        if (settings.normal() && settings.stabilize.getValue() && !(event.isJumping() && mc.player.isOnGround())) {
            Vec3d feet = mc.player.getEntityPos();
            Vec3d delta = path.project(feet).subtract(feet);
            double threshold = delta.dotProduct(mc.player.getVelocity()) > 0 ? .075 : .2;
            if (delta.lengthSquared() >= threshold * threshold) steer(event, delta, 0, true);
        }
        if (sneak()) event.setSneaking(true);
        if (settings.technique.is("Breezily")) breeze(event);
        if (safetyTicks > 0) {
            event.setSneaking(true);
            safetyTicks--;
        }
        if (settings.edgeSafety.getValue()) {
            boolean edge = path.nearEdge(.1);
            int turns = edge ? rotation.remainingTicks(applied) : 0;
            if (turns > 0 || blocks == 0 && edge) {
                holdSneak(event, Math.max(1, turns));
            } else if (settings.godBridge() && placement != null) {
                godBridge(event, placement, applied, blocks);
            }
        }
        if (settings.onEdge()) onEdge(event);
        if (descending()) event.setSneaking(false);
    }

    private void holdSneak(MoveInputEvent event, int ticks) {
        event.setSneaking(true);
        safetyTicks = Math.max(safetyTicks, ticks);
    }

    private void breeze(MoveInputEvent event) {
        if (event.getForward() <= 0 || mc.player.isSneaking()) return;
        if (mc.world.isAir(mc.player.getBlockPos().down())) lastGap = System.currentTimeMillis();
        else if (System.currentTimeMillis() - lastGap > 500) return;
        double x = mc.player.getX() - mc.player.getBlockX();
        double z = mc.player.getZ() - mc.player.getBlockZ();
        double across = switch (mc.player.getHorizontalFacing()) {
            case NORTH -> 1 - x;
            case EAST -> 1 - z;
            case WEST -> z;
            default -> x;
        };
        float strafe = across < breezeDistance ? 1 : across > 1 - breezeDistance ? -1 : 0;
        if (strafe != 0 && strafe != breezeStrafe) {
            breezeStrafe = strafe;
            breezeDistance = sample(settings.breezeEdge);
        }
        event.setStrafe(breezeStrafe);
    }

    private void godBridge(MoveInputEvent event, Placement placement, Aim applied, int blocks) {
        Vec3d next = mc.player.getEntityPos().add(path.nextMotion());
        if (!mc.player.isOnGround() || !BridgePath.unsupported(next)) return;
        Vec3d eye = next.add(0, mc.player.getEyeHeight(mc.player.getPose()), 0);
        var hit = applied.trace(eye, mc.player.getBlockInteractionRange(), RaycastContext.ShapeType.OUTLINE);
        if (placement.matches(hit) && Placement.farEnough(hit, settings.minDistance.getValue())) return;
        ArrayList<String> choices = new ArrayList<>();
        for (BoolValue option : settings.godModes.getValues()) {
            if (option.getValue() && !(option.getName().equals("Jump") && highJump())) choices.add(option.getName());
        }
        String action = choices.isEmpty() || blocks < settings.forceSneak.getValue() ? "Sneak"
                : choices.get(ThreadLocalRandom.current().nextInt(choices.size()));
        switch (action) {
            case "Jump" -> event.setJumping(true);
            case "Sneak" -> holdSneak(event, ticks(settings.sneakTime));
            case "Stop input" -> {
                event.setForward(0);
                event.setStrafe(0);
            }
            case "Backwards" -> event.setForward(-1);
        }
    }

    private boolean highJump() {
        var effect = mc.player.getStatusEffect(StatusEffects.JUMP_BOOST);
        double height = 0;
        double velocity = .42F + (effect == null ? 0 : (effect.getAmplifier() + 1) * .1F);
        for (; velocity > 0; velocity = (velocity - .08) * .98) height += velocity;
        return height >= 2;
    }

    private void onEdge(MoveInputEvent event) {
        Vec3d feet = mc.player.getEntityPos();
        Vec3d center = Vec3d.ofBottomCenter(mc.player.getBlockPos());
        double speed = mc.player.getVelocity().horizontalLength();
        if (mc.player.isOnGround() && !event.isSneaking() && path.nearEdge(Math.min(speed, walkDistance))) {
            if (safeCenter != null && safeCenter.squaredDistanceTo(feet.add(path.nextMotion())) <= safeCenter.squaredDistanceTo(feet)) return;
            if (walkTicks == 0) {
                walkDistance = sample(settings.walkDistance);
                walkTicks = ticks(settings.walkKeep);
            }
            if (walkSneakTicks == 0) walkSneakTicks = ticks(settings.walkSneak);
        }
        if (walkTicks > 0) {
            walkTicks--;
            if (settings.walkMode.is("Invert")) {
                event.setForward(-event.getForward());
                event.setStrafe(-event.getStrafe());
                event.setJumping(false);
            } else if (settings.walkMode.is("Center") || speed > .05) {
                steer(event, (safeCenter == null ? center : safeCenter).subtract(feet), 20, false);
            } else {
                event.setForward(0);
                event.setStrafe(0);
                event.setJumping(false);
            }
            if (settings.walkJump.getValue()) event.setJumping(true);
        }
        if (walkSneakTicks > 0) {
            walkSneakTicks--;
            event.setSneaking(true);
        }
        if (!BridgePath.unsupported(center)) safeCenter = center;
    }

    private static void steer(MoveInputEvent event, Vec3d delta, int margin, boolean preserve) {
        float angle = MathHelper.wrapDegrees(Aim.at(Vec3d.ZERO, delta).yaw() - mc.player.getYaw());
        float abs = Math.abs(angle);
        if (!preserve || event.getForward() == 0) event.setForward(abs < 90 - margin ? 1 : abs > 90 + margin ? -1 : 0);
        if (!preserve || event.getStrafe() == 0) event.setStrafe(abs > margin && abs < 180 - margin ? -Math.signum(angle) : 0);
    }

    void travel() {
        boolean ground = mc.player.isOnGround();
        if (settings.acceleration.getValue() && (ground || !settings.accelerationGround.getValue())) {
            float multiplier = settings.multiplier.getValue();
            mc.player.setVelocity(mc.player.getVelocity().multiply(multiplier, 1, multiplier));
        }
        strafeTicks = settings.strafe.getValue() && path.moving ? strafeTicks + 1 : 0;
        if (settings.strafe.getValue() && (ground || !settings.strafeGround.getValue())) {
            double speed = settings.speed.getValue();
            if (settings.hypixel.getValue()) {
                speed = mc.player.hasStatusEffect(StatusEffects.SPEED) ? .295 : .207;
                if (mc.player.age % 20 == 0 || strafeTicks <= 7) speed = .098;
            }
            strafe(speed);
        }
        if (jumped && settings.strafeJump.getValue()) {
            boolean straight = Math.rint((path.yaw + 180) / 45) % 2 == 0;
            strafe(sample(straight ? settings.straightSpeed : settings.diagonalSpeed));
        }
        if (settings.tower.is("Watchdog") && mc.options.jumpKey.isPressed() && !path.moving
                && mc.player.getVelocity().horizontalLengthSquared() == 0) {
            if (ground && !jumped && mc.player.getVelocity().y <= 0) mc.player.jump();
            if (Util.offGroundTicks == 4) mc.player.addVelocity(0, -.03, 0);
            if (Util.offGroundTicks == 5) mc.player.addVelocity(0, -.5, 0);
        }
        jumped = false;
    }

    private void strafe(double speed) {
        Vec3d move = path.moving ? Vec3d.fromPolar(0, path.yaw).multiply(speed) : Vec3d.ZERO;
        mc.player.setVelocity(move.x, mc.player.getVelocity().y, move.z);
    }

    void slowDown() {
        if (hypixelStrafe) mc.player.setVelocity(mc.player.getVelocity().multiply(.5, 1, .5));
    }
}
