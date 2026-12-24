package cn.omix.module.impl.player;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.PlayerUpdateEvent;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.PacketLogEvent;
import cn.omix.event.impl.RotationRequestEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.management.RotationManager;
import cn.omix.management.movement.MovementCorrection;
import cn.omix.management.rotation.RotationRequest;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.player.RotationUtil;
import injection.accessor.ClientPlayerEntityAccessor;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.network.packet.c2s.play.ClientTickEndC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.chunk.ChunkStatus;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** NeoRaven's ChestAura. A click is provisional until the server opens its container. */
public final class ChestAura2 extends Module {
    private final NumberValue range = new NumberValue("Range", 3, 0, 8, 0.1F).withSuffix(" m");
    private final BoolValue throughWalls = new BoolValue("Through walls", false);
    private final NumberValue playerRange = new NumberValue("Player check range", 5, 0, 20, 0.1F).withSuffix(" m");
    private final BoolValue rotation = new BoolValue("Rotation", true);
    private final ModeValue moveFix = new ModeValue("Move-fix", "SILENT", "SILENT", "STRICT", "NONE");

    private final Set<BlockPos> opened = new HashSet<>();
    // Preserve the opened set across toggles without retaining a disconnected world while disabled.
    private WeakReference<ClientWorld> lastWorld = new WeakReference<>(null);
    private WeakReference<ClientPlayerEntity> lastOwner = new WeakReference<>(null);
    private BlockHitResult target;
    private BlockPos pending;
    private long selectedAt, pendingAt, closedAt;
    private boolean chestOpen, interacted;

    public ChestAura2() {
        super("ChestAura2", Category.Player);
    }

    @Override
    public String getSuffix() {
        float meters = range.getValue();
        return (meters == (int) meters ? Integer.toString((int) meters) : Float.toString(meters)) + " m";
    }

    @Override
    public void onEnable() {
        syncOwner();
        clearInteraction();
    }

    @Override
    public void onDisable() {
        clearInteraction();
        if (RotationManager.isOwner(getName())) RotationManager.release(RotationManager.getActiveRequest());
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        lastWorld.clear();
        lastOwner.clear();
        opened.clear();
        clearInteraction();
    }

    private boolean sameOwner() {
        return lastOwner.refersTo(mc.player) && lastWorld.refersTo(mc.world);
    }

    private void syncOwner() {
        if (sameOwner()) return;
        lastOwner = new WeakReference<>(mc.player);
        lastWorld = new WeakReference<>(mc.world);
        opened.clear();
        clearInteraction();
    }

    private void clearInteraction() {
        target = null;
        pending = null;
        chestOpen = interacted = false;
        closedAt = System.currentTimeMillis();
    }

    // Observe the final send decision so manual clicks count and cancelled clicks do not.
    @EventTarget
    public void onPacket(PacketLogEvent event) {
        if (event.getDirection() != PacketEvent.Type.Send || event.isPacketCancelled()) return;
        var packet = event.getPacket();
        if (packet instanceof PlayerMoveC2SPacket || packet instanceof ClientTickEndC2SPacket) {
            interacted = false;
        } else if (packet instanceof PlayerInteractBlockC2SPacket use) {
            BlockPos pos = use.getBlockHitResult().getBlockPos().toImmutable();
            ClientWorld sentWorld = mc.world;
            mc.execute(() -> {
                if (!isNativeBehaviorActive() || sentWorld == null || sentWorld != mc.world) return;
                syncOwner();
                interacted = true;
                if (mc.world.getBlockState(pos).getBlock() instanceof ChestBlock) waitForOpen(pos);
            });
        } else if (packet instanceof PlayerInteractEntityC2SPacket || packet instanceof PlayerInteractItemC2SPacket
                || packet instanceof PlayerActionC2SPacket) {
            interacted = true;
        }
    }

    private void waitForOpen(BlockPos pos) {
        pending = pos;
        pendingAt = System.currentTimeMillis();
        target = null;
    }

    /** Also called before Instant can open and close the entire window between ticks. */
    public void confirmOpen() {
        syncOwner();
        if (pending != null) mark(pending);
        pending = null;
        target = null;
        chestOpen = true;
    }

    private void mark(BlockPos pos) {
        var state = mc.world.getBlockState(pos);
        if (!(state.getBlock() instanceof ChestBlock)) return;
        opened.add(pos.toImmutable());
        // Modern Minecraft allows unrelated single chests to touch.
        if (state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.offset(ChestBlock.getFacing(state));
            if (mc.world.getBlockState(other).isOf(state.getBlock())) opened.add(other);
        }
    }

    private long pendingTimeout() {
        var entry = mc.player.networkHandler.getPlayerListEntry(mc.player.getUuid());
        return Math.clamp(2L * (entry == null ? 0 : entry.getLatency()) + 200, 400L, 1500L);
    }

    private boolean canInteract() {
        if (mc.currentScreen != null || mc.interactionManager == null || mc.player.isUsingItem()
                || instance.getPacketManager().getBlink().active || interacted) return false;
        double distance = playerRange.getValue();
        if (distance > 0) {
            for (var player : mc.world.getPlayers()) {
                if (player != mc.player && player.isAlive() && !player.isSpectator()
                        && mc.player.squaredDistanceTo(player) <= distance * distance) return false;
            }
        }
        return true;
    }

    @EventTarget
    public void onPlayerUpdate(PlayerUpdateEvent event) {
        syncOwner();
        if (mc.world == null || mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()) {
            clearInteraction();
            return;
        }
        long now = System.currentTimeMillis();
        if (mc.player.currentScreenHandler instanceof GenericContainerScreenHandler) {
            confirmOpen();
            return;
        }
        if (chestOpen) {
            chestOpen = false;
            closedAt = now;
        }
        if (pending != null) {
            if (now - pendingAt > pendingTimeout()) pending = null;
            return;
        }
        if (now - closedAt <= 100 || !canInteract()) {
            target = null;
            return;
        }
        BlockHitResult nearest = nearestChest();
        if (nearest != null && (target == null || !nearest.getBlockPos().equals(target.getBlockPos()))) {
            selectedAt = now;
        }
        target = nearest;
    }

    private double reachSquared() {
        return MathHelper.square(Math.min(range.getValue(), 7.99D));
    }

    private BlockHitResult nearestChest() {
        BlockHitResult nearest = null;
        double best = Double.MAX_VALUE;
        double limit = reachSquared();
        var origin = mc.player.getChunkPos();
        // Observe occupied and labelled chests even before they come into reach.
        int radius = mc.options.getClampedViewDistance() + 1;
        for (int x = origin.x - radius; x <= origin.x + radius; x++) {
            for (int z = origin.z - radius; z <= origin.z + radius; z++) {
                var chunk = mc.world.getChunkManager().getChunk(x, z, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                for (var entity : chunk.getBlockEntities().values()) {
                    if (!(entity instanceof ChestBlockEntity chest)) continue;
                    BlockPos pos = chest.getPos();
                    if (opened.contains(pos)) continue;
                    if (occupiedOrEmpty(chest)) {
                        mark(pos);
                        continue;
                    }
                    double distance = mc.player.squaredDistanceTo(pos.toCenterPos());
                    if (distance >= best || distance > limit) continue;
                    BlockHitResult hit = aim(pos);
                    if (hit == null) continue;
                    best = distance;
                    nearest = hit;
                }
            }
        }
        return nearest;
    }

    private boolean occupiedOrEmpty(ChestBlockEntity chest) {
        BlockPos pos = chest.getPos();
        // The client receives the viewer count as a lid event, not in the server's viewer manager.
        if (chest.getAnimationProgress(1) > 0) return true;
        Box box = new Box(-1, .8, -1, 2, 1.5, 2).offset(pos);
        for (var stand : mc.world.getEntitiesByClass(ArmorStandEntity.class, box, ArmorStandEntity::hasCustomName)) {
            String name = stand.getName().getString().toLowerCase(Locale.ROOT);
            if (name.contains("empty") || name.contains(":")) return true;
        }
        return false;
    }

    private BlockHitResult aim(BlockPos pos) {
        var state = mc.world.getBlockState(pos);
        if (!(state.getBlock() instanceof ChestBlock chest)
                || ChestBlock.getInventory(chest, state, mc.world, pos, false) == null) return null;
        Vec3d eyes = mc.player.getEyePos(), center = pos.toCenterPos();
        BlockHitResult hit = mc.world.raycast(new RaycastContext(eyes, center, RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE, mc.player));
        if (hit.getType() == HitResult.Type.BLOCK && pos.equals(hit.getBlockPos())) return hit;
        if (!throughWalls.getValue()) return null;

        Vec3d delta = eyes.subtract(center);
        Direction face = Direction.getFacing(delta.x, delta.y, delta.z);
        var random = ThreadLocalRandom.current();
        Vec3d point = Vec3d.of(pos).add(
                face.getOffsetX() == 0 ? random.nextDouble(.1, .9) : face == Direction.EAST ? 1 : 0,
                face.getOffsetY() == 0 ? random.nextDouble(.05, .95) : face == Direction.UP ? 1 : 0,
                face.getOffsetZ() == 0 ? random.nextDouble(.1, .9) : face == Direction.SOUTH ? 1 : 0);
        return new BlockHitResult(point, face, pos, false);
    }

    @EventTarget
    public void onRotationRequest(RotationRequestEvent event) {
        if (!rotation.getValue() || target == null || mc.currentScreen != null || !sameOwner()) return;
        Vec3d point = Vec3d.of(target.getBlockPos()).add(.45, .45, .45).offset(target.getSide(), .5);
        var sent = (ClientPlayerEntityAccessor) mc.player;
        float[] angles = RotationUtil.getRotations(point);
        angles[0] = sent.getLastYaw() + MathHelper.wrapDegrees(angles[0] - sent.getLastYaw());
        angles = RotationUtil.applySensitivityPatch(angles, new float[]{sent.getLastYaw(), sent.getLastPitch()});
        MovementCorrection correction = switch (moveFix.getValue()) {
            case "STRICT" -> MovementCorrection.Strict;
            case "NONE" -> MovementCorrection.None;
            default -> MovementCorrection.Silent;
        };
        event.submit(RotationRequest.builder(getName(), angles, 100)
                .instant(true).continuousYaw(true).movementCorrection(correction).build());
    }

    @EventTarget
    @EventPriority(1000)
    public void onMotion(MotionEvent event) {
        if (!event.isPost() || event.isCancelled() || target == null || !sameOwner()
                || System.currentTimeMillis() - selectedAt < 50 || !canInteract()) return;
        if (RotationManager.isRotating() ? !RotationManager.isOwner(getName()) : rotation.getValue()) return;
        BlockPos pos = target.getBlockPos();
        if (opened.contains(pos) || mc.player.squaredDistanceTo(pos.toCenterPos()) > reachSquared()
                || !(mc.world.getBlockEntity(pos) instanceof ChestBlockEntity chest)
                || occupiedOrEmpty(chest) || aim(pos) == null) return;

        if (mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, target).isAccepted()) {
            waitForOpen(pos);
            mc.player.swingHand(Hand.MAIN_HAND);
        } else {
            target = null;
        }
    }
}
