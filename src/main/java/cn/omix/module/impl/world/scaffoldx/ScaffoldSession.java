package cn.omix.module.impl.world.scaffoldx;

import cn.omix.event.impl.JumpEvent;
import cn.omix.event.impl.MoveInputEvent;
import cn.omix.event.impl.RenderRotationEvent;
import cn.omix.event.impl.RotationRequestEvent;
import cn.omix.management.RotationManager;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.util.IMinecraft;
import cn.omix.util.network.PacketUtil;
import cn.omix.util.world.ScaffoldClutch;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.concurrent.ThreadLocalRandom;

/** All bridge state belongs to the current player and technique. */
public final class ScaffoldSession implements IMinecraft {
    private final ScaffoldX settings;
    private final ClientPlayerEntity player = mc.player;
    private final BridgePath path;
    private final ScaffoldInventory inventory;
    private final ScaffoldRotation rotation;
    private final ScaffoldClutch clutch;
    private final BridgeMovement movement;
    private final HypixelKeepY keepY;
    private final HypixelSprint sprint;
    private Placement placement;
    private int floor = player.getBlockY() - 1;
    private int launchHeight = player.getBlockY();
    private int groundTicks = 2;
    private int delay;
    private boolean manualJump, extraStep, landedOnStep, placed;
    private boolean blinking;
    private long blinkStart;
    private boolean jumpForward;

    public ScaffoldSession(ScaffoldX settings) {
        this.settings = settings;
        path = new BridgePath(settings);
        inventory = new ScaffoldInventory(settings);
        rotation = new ScaffoldRotation(settings);
        clutch = new ScaffoldClutch(settings, settings.clutchEyeTick, settings.clutchHeightTick,
                settings.clutchGroundDistance, settings.clutchStuckTime, settings.onlyStuckInEssential);
        movement = new BridgeMovement(settings, path);
        keepY = new HypixelKeepY(settings, path);
        sprint = new HypixelSprint();
    }

    public boolean currentPlayer() { return player == mc.player; }
    public boolean hasRotation() { return rotation.requested(); }
    public boolean descending() { return movement.descending(); }
    public boolean holdingSlot(int serverSlot) { return inventory.holding(serverSlot); }

    public void close(boolean restoreStuck) {
        clutch.reset(restoreStuck);
        stopBlink();
        rotation.release();
        inventory.release();
        if (currentPlayer()) movement.slowDown();
    }

    public void tick(boolean active) {
        placed = false;
        jumpForward = false;
        if (blinking && (!active || player.isOnGround() || !settings.keepSprint() || !settings.blinkJump.getValue()
                || System.currentTimeMillis() - blinkStart >= 329)) stopBlink();
        if (!active || !settings.clutch.getValue()) clutch.reset(true);
        if (!active) {
            placement = null;
            rotation.release();
            inventory.release();
            return;
        }
        inventory.tick();
        movement.tick();
        if (settings.keepY()) keepY.tick();
        boolean jump = mc.options.jumpKey.isPressed();
        if (player.isOnGround()) {
            int ground = player.getBlockY() - 1;
            landedOnStep = !jump && !manualJump && ground == floor + 1;
            if (!landedOnStep) floor = ground;
            manualJump = extraStep = false;
            groundTicks++;
        } else if (jump) manualJump = true;
        if (jump) {
            launchHeight = player.getBlockY();
            groundTicks = 2;
        }
    }

    private BlockPos base(BlockPos feet) {
        if (movement.down()) return feet.down(2);
        if (settings.keepY() && keepY.pinned()) return keepY.base(feet);
        boolean climbing = mc.options.jumpKey.isPressed() || manualJump;
        if (settings.sameY.is("Hypixel2")) {
            if (climbing) return feet.down();
            BlockPos previous = path.last();
            if (settings.tellyEnabled() && !extraStep && !landedOnStep && path.moving && !player.isOnGround()
                    && player.getVelocity().y <= 0 && player.getY() >= floor + 2 && previous != null && previous.getY() == floor) {
                return previous.up();
            }
            return feet.withY(floor);
        }
        if (player.input.playerInput.jump() && (!path.moving || player.horizontalCollision)) return feet.down();
        return switch (settings.sameY.getValue()) {
            case "On" -> settings.spaceClimb.getValue() && climbing ? feet.down() : feet.withY(floor);
            case "Falling" -> player.getVelocity().y < .2 ? feet.withY(floor) : feet.down();
            case "Hypixel" -> {
                // Cover the equivalent falling tick with both legacy and modern gravity precision.
                if (Math.abs(player.getVelocity().y + .15233518685055708) < .0001 && groundTicks >= 2) {
                    groundTicks = 0;
                    yield feet.withY(launchHeight);
                }
                yield feet.withY(launchHeight - 1);
            }
            default -> feet.down();
        };
    }

    private Placement search() {
        Vec3d feet = path.predicted();
        BlockPos pos = BlockPos.ofFloored(feet);
        boolean expand = settings.technique.is("Expand");
        PlacementSearch search = new PlacementSearch(settings, path, feet, movement.sneak(), movement.down() || expand);
        if (!expand) return search.find(base(pos), movement.down(), false);
        Vec3d forward = Vec3d.fromPolar(0, player.getYaw());
        for (int distance = 0; distance <= settings.length.getValue(); distance++) {
            BlockPos ahead = pos.add((int) (forward.x * distance), 0, (int) (forward.z * distance));
            Placement result = search.find(base(ahead), false, true);
            if (result != null) return result;
        }
        return null;
    }

    private Aim target(int blocks) {
        if (settings.sprintBridge()) {
            placement = sprint.plan(path.yaw, blocks > 0);
            return sprint.aim();
        }
        placement = search();
        if (settings.keepY()) return keepY.aim(placement, blocks);
        if (settings.godBridge() || settings.technique.is("Breezily")) return movement.bridgeAim(placement);
        if (movement.straight()) {
            return settings.jumpAim.is("Look down")
                    ? new Aim((float) Math.rint(player.getYaw() / 45) * 45, Math.max(player.getPitch(), 45)) : null;
        }
        if (placement == null) return null;
        if (settings.technique.is("Expand")) return Aim.at(player.getEyePos(), placement.target().toCenterPos());
        return placement.aim();
    }

    public void request(RotationRequestEvent event) {
        // Omix collects rotations before KeyboardInput.tick. Read the uncorrected keys here,
        // then use the input event for any edits before silent movement correction runs.
        float forward = (mc.options.forwardKey.isPressed() ? 1 : 0) - (mc.options.backKey.isPressed() ? 1 : 0);
        float strafe = (mc.options.leftKey.isPressed() ? 1 : 0) - (mc.options.rightKey.isPressed() ? 1 : 0);
        path.update(forward, strafe);
        int blocks = inventory.count();
        Aim aim = target(blocks);
        clutch.update(settings.clutch.getValue() && blocks > 0, placement == null ? null : placement.support());
        if (clutch.isActive()) {
            stopBlink();
            if (placement == null) {
                boolean fixedY = !settings.sameY.is("Off") || settings.keepY() && keepY.pinned();
                placement = PlacementSearch.rescue(base(player.getBlockPos()), movement.down(), fixedY);
            }
            clutch.updateFreeze(placement == null ? null : placement.point());
            if (placement != null) aim = placement.rescueAim();
        } else if (settings.keepSprint() && !placed && path.moving && player.isOnGround() && !settings.correction.is("Off")
                && (mc.options.jumpKey.isPressed() || autoJump(blocks))
                && ThreadLocalRandom.current().nextInt(100) < settings.jumpChance.getValue()
                && Math.abs(MathHelper.wrapDegrees(path.yaw - Aim.sent().yaw())) <= settings.maxFlick.getValue()) {
            jumpForward = true;
            aim = new Aim(path.yaw, ThreadLocalRandom.current().nextFloat(60, 70));
        }
        rotation.submit(event, aim, placement, path, keepY.yawSpeed, clutch.isActive());
    }

    public void render(RenderRotationEvent event) {
        if (!clutch.isActive() && settings.sprintBridge() && RotationManager.isOwner(settings.getName())) sprint.render(event);
    }

    private boolean autoJump(int blocks) {
        return blocks > 0 && (settings.keepY() && keepY.autoJump()
                || movement.tellyJump(blocks, RotationManager.isOwner(settings.getName())));
    }

    public void input(MoveInputEvent event) {
        int blocks = inventory.count();
        if (autoJump(blocks)) event.setJumping(true);
        Aim applied = RotationManager.isRotating()
                ? new Aim(RotationManager.currentRotations[0], RotationManager.currentRotations[1]) : Aim.camera();
        movement.input(event, placement, applied, blocks, rotation);
    }

    public void sprint() {
        switch (settings.sprintMode.getValue()) {
            case "Force sprint" -> {
                if (path.moving) player.setSprinting(true);
            }
            case "Force no sprint" -> player.setSprinting(false);
            case "Keep Y" -> {
                if (!path.moving) return;
                if (placed && !(player.input.playerInput.jump() && player.isOnGround())) player.setSprinting(false);
                else if (player.input.getMovementInput().y >= .8F || jumpForward) player.setSprinting(true);
            }
        }
    }

    public void jump(JumpEvent event) {
        movement.jump();
        if (settings.keepY()) keepY.jump();
        if (jumpForward && RotationManager.isOwner(settings.getName())) event.setYaw(path.yaw);
        if (settings.keepSprint() && settings.blinkJump.getValue() && path.moving && !mc.isInSingleplayer()) {
            stopBlink();
            instance.getPacketManager().getBlink().start(this);
            blinking = true;
            blinkStart = System.currentTimeMillis();
        }
    }

    public void stopBlink() {
        if (blinking) {
            blinking = false;
            instance.getPacketManager().getBlink().dispatch(this);
        }
    }

    public void travel() { movement.travel(); }

    private BlockHitResult resolve(Placement plan) {
        Aim sent = Aim.sent();
        double range = player.getBlockInteractionRange();
        BlockHitResult hit = settings.sprintBridge()
                ? sent.trace(player.getEyePos(), 4.5, RaycastContext.ShapeType.COLLIDER) : sent.trace(range);
        if (settings.keepY()) return keepY.hit(plan, hit);
        if (plan.matches(hit)) return hit;
        if (movement.down() || settings.technique.is("Expand")) return plan.fallback();
        return null;
    }

    public void place() {
        boolean rescuing = clutch.isActive();
        if (!rescuing && delay > 0) {
            delay--;
            return;
        }
        Placement plan = placement;
        if (plan == null || !plan.valid() || rotation.requested() && !RotationManager.isOwner(settings.getName())) return;
        // Bypass the normal timing and aim checks only during the rescue, without editing saved settings.
        BlockHitResult hit = rescuing ? plan.fallback() : resolve(plan);
        if (hit == null || (!rescuing && !Placement.farEnough(hit, settings.minDistance.getValue()))
                || player.getEyePos().squaredDistanceTo(hit.getPos()) > MathHelper.square(player.getBlockInteractionRange())) return;
        Vec3d edge = path.sampleEdge();
        if (!inventory.place(hit)) return;
        swing();
        placed = true;
        placement = null;
        boolean step = settings.sameY.is("Hypixel2") && plan.target().getY() == floor + 1;
        extraStep |= step;
        path.placed(plan.target(), edge, step);
        movement.placed();
        if (settings.keepY()) keepY.placed();
        delay = rescuing ? 0 : Math.max(0, ScaffoldRotation.ticks(settings.delay) - 1);
    }

    private void swing() {
        switch (settings.swing.getValue()) {
            case "Do not hide" -> player.swingHand(Hand.MAIN_HAND);
            case "Hide for client" -> PacketUtil.sendPacket(new HandSwingC2SPacket(Hand.MAIN_HAND));
            case "Hide for server" -> player.swingHand(Hand.MAIN_HAND, false);
        }
    }
}
