package cn.omix.module.impl.move;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.LivingUpdateEvent;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.MoveEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.PlayerPositionLookEvent;
import cn.omix.event.impl.RotationRequestEvent;
import cn.omix.event.impl.TickEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.management.RotationManager;
import cn.omix.management.rotation.RotationRequest;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.player.LookTP;
import cn.omix.module.impl.player.Stuck;
import cn.omix.module.impl.world.Scaffold;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.network.GameConnectionContext;
import injection.accessor.ClientPlayerInteractionManagerAccessor;
import injection.accessor.PlayerMoveC2SPacketAccessor;
import net.minecraft.entity.MovementType;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClientTickEndC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

public final class AntiVoid extends Module {
    private final ModeValue mode = new ModeValue("Mode", "Blink", "Blink", "Motion", "TP", "LookTP", "Cubecraft", "Pearl");
    private final ModeValue pearlTarget = new ModeValue("Pearl Target", "Fastest", () -> mode.is("Pearl"),
            "Fastest", "Nearest", "Avoid Enemies", "Chase Enemies");
    private final BoolValue stuckUntilGround = new BoolValue("Stuck Until Ground", false, () -> mode.is("Pearl"));
    private final NumberValue distance = new NumberValue("Distance", 5.0, 0.0, 16.0, 0.5);
    private final BoolValue disablerWhileScaffold = new BoolValue("Disabler While Scaffold", false);

    private boolean inVoid;
    private boolean wasInVoid;
    private boolean wasUsePressed;
    private boolean blinking;
    private Vec3d lastSafePosition;
    private Vec3d lastGroundedPosition;
    private double fallDistanceAccumulated;
    private Stuck pearlFreeze;
    private PearlRescue pearlSearch;
    private PearlRescue.Aim pearlAim;
    private PearlRescue.Flight pearlFlight;
    private boolean pearlThrownThisFall;
    private boolean itemUsedThisTick;
    private int prepareStarted;
    private int nextSearch;

    public AntiVoid() {
        super("AntiVoid", Category.Move);
        mode.onChange((previous, current) -> {
            resetState();
            if (isEnabled()) updateGroundedPosition();
        });
    }

    @Override
    public void onEnable() {
        resetState();
        updateGroundedPosition();
    }

    @Override
    public void onDisable() {
        resetState();
    }

    @EventTarget
    @EventPriority(1000)
    public void onTick(TickEvent event) {
        if (mc.player == null || mc.world == null) {
            resetState();
            return;
        }

        setSuffix(mode.getValue());
        if (disablerWhileScaffold.getValue() && isScaffoldActive()) {
            clearProtection();
            return;
        }

        if (!mode.is("Blink")) return;

        handlePearlUse();

        inVoid = !mc.player.getAbilities().allowFlying && isOverVoid(mc.player.getBoundingBox());
        if (!inVoid) {
            resetBlink();
            wasInVoid = false;
            return;
        }

        if (!wasInVoid) {
            lastSafePosition = new Vec3d(mc.player.lastX, mc.player.lastY, mc.player.lastZ);
        }
        wasInVoid = true;

        if (lastSafePosition == null || isOverVoid(getSafePositionBox())) {
            resetBlink();
            return;
        }

        if (!blinking && !instance.getPacketManager().getBlink().active) {
            instance.getPacketManager().getBlink().start(this);
            blinking = true;
        }

        if (blinking && lastSafePosition.y - distance.getValue() > mc.player.getY()) {
            instance.getPacketManager().getBlink().packets.offerFirst(
                    new PlayerMoveC2SPacket.PositionAndOnGround(
                            lastSafePosition.x,
                            lastSafePosition.y - ThreadLocalRandom.current().nextDouble(10.0, 20.0),
                            lastSafePosition.z,
                            false,
                            mc.player.horizontalCollision
                    )
            );
            resetBlink();
        }
    }

    @EventTarget
    @EventPriority(1000)
    public void onMove(MoveEvent event) {
        if (mode.is("Blink")) return;
        if (mc.player == null || mc.world == null
                || (disablerWhileScaffold.getValue() && isScaffoldActive())) {
            clearProtection();
            return;
        }
        if (event.isCancelled()) return;

        // Freeze can periodically allow travel. Keep the launch position fixed on the throw tick.
        if (pearlAim != null && event.getType() == MovementType.SELF && RotationManager.isOwner(getName())) {
            event.setCancelled();
            return;
        }

        LookTP lookTP = mode.is("LookTP") ? getModule(LookTP.class) : null;
        if (lookTP != null && lookTP.isClientsideTeleporting()) {
            fallDistanceAccumulated = 0.0;
            event.setCancelled();
            return;
        }

        updateGroundedPosition();
        Fly fly = getModule(Fly.class);
        if (mc.player.getAbilities().allowFlying || (fly != null && fly.isEnabled())) {
            fallDistanceAccumulated = 0.0;
            return;
        }

        double motionY = mc.player.getVelocity().y;
        if (mc.player.isOnGround()) {
            fallDistanceAccumulated = 0.0;
        } else if (motionY < -0.08) {
            fallDistanceAccumulated -= motionY;
        }

        if (mode.is("Pearl") || fallDistanceAccumulated <= distance.getValue() || !isFallingIntoVoid()) return;
        fallDistanceAccumulated = 0.0;

        String rescueMode = mode.getValue();
        String serverAddress = GameConnectionContext.serverAddress(mc);
        if (mode.is("Cubecraft") && (mc.isInSingleplayer() || serverAddress == null
                || !serverAddress.toLowerCase(Locale.ROOT).contains("cubecraft.net"))) {
            rescueMode = "Motion";
        }

        switch (rescueMode) {
            case "Motion" -> {
                event.setY(0.1);
                Vec3d velocity = mc.player.getVelocity();
                mc.player.setVelocity(velocity.x, event.getY(), velocity.z);
            }
            case "TP" -> {
                if (lastGroundedPosition != null) {
                    mc.player.setPosition(lastGroundedPosition.x, lastGroundedPosition.y, lastGroundedPosition.z);
                    event.setCancelled();
                }
            }
            case "LookTP" -> {
                if (lastGroundedPosition != null && lookTP != null && lookTP.teleportTo(lastGroundedPosition)) {
                    event.setCancelled();
                }
            }
            case "Cubecraft" -> {
                mc.player.networkHandler.sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(
                        mc.player.getX(), 3.2E7, mc.player.getZ(), false, mc.player.horizontalCollision));
                if (fly != null) fly.setEnabled(false);
            }
        }
    }

    // Stuck cancels travel (and hence MoveEvent), but living updates continue while frozen.
    @EventTarget
    @EventPriority(900)
    public void onLivingUpdate(LivingUpdateEvent event) {
        if (!mode.is("Pearl")) return;
        if (mc.player == null || mc.world == null || !mc.player.isAlive()
                || mc.player.isOnGround() || mc.player.isTouchingWater()) {
            resetState();
            return;
        }
        if (pearlThrownThisFall && pearlFlight == null) return;

        Fly fly = getModule(Fly.class);
        if (mc.interactionManager == null || mc.player.getAbilities().allowFlying
                || mc.player.hasVehicle() || mc.player.isGliding()
                || (fly != null && fly.isEnabled()) || (disablerWhileScaffold.getValue() && isScaffoldActive())) {
            clearProtection();
            return;
        }

        int now = mc.player.age;
        // After teleporting the player can still be airborne above the landing surface.
        if (holdPearlFreeze()) {
            setPearlFreeze(true);
            return;
        }
        if (pearlFlight == null && pearlFreeze == null
                && (fallDistanceAccumulated <= distance.getValue() || mc.player.getVelocity().y >= -0.08 || now < nextSearch)) return;
        if (!isFallingIntoVoid()) {
            clearProtection();
            return;
        }
        if (pearlFlight != null) {
            if (pearlFlight.expired(now)) {
                clearProtection();
            } else if (pearlFlight.shouldCheck(now)) {
                setPearlFreeze(!PearlRescue.canFallFor(pearlFlight.remaining(now)));
            }
            return;
        }

        int slot = pearlSlot();
        if (slot == -1 || (pearlFreeze != null && now - prepareStarted >= 40)) {
            clearProtection();
            return;
        }
        if (pearlFreeze == null) {
            prepareStarted = now;
            setPearlFreeze(true);
            // Let the server finish a stationary tick before the pearl inherits our movement.
            return;
        }
        if (itemUsedThisTick || mc.player.getItemCooldownManager().isCoolingDown(mc.player.getInventory().getStack(slot))) {
            pearlAim = null;
            return;
        }
        if (pearlSearch == null || !pearlSearch.isCurrent(pearlTarget.getValue()) || pearlAim != null) {
            pearlSearch = new PearlRescue(pearlTarget.getValue());
        }
        pearlAim = pearlSearch.findAim();
        if (pearlAim == null && !pearlSearch.hasCandidates()) {
            pearlSearch = null;
            setPearlFreeze(false);
            nextSearch = now + 10;
        }
    }

    @EventTarget
    public void onRotationRequest(RotationRequestEvent event) {
        if (pearlAim == null) return;
        event.submit(RotationRequest.builder(getName(), new float[]{pearlAim.yaw(), pearlAim.pitch()}, 1300)
                .instant(true).build());
    }

    @EventTarget
    @EventPriority(Integer.MAX_VALUE)
    public void onMotion(MotionEvent event) {
        if (pearlAim == null) return;
        if (event.isPost()) {
            if (pearlThrownThisFall) pearlAim = null;
            return;
        }
        // Use the final PRE angles so vanilla sends USE_ITEM before the matching movement update.
        if (event.isCancelled() || pearlThrownThisFall || itemUsedThisTick || !RotationManager.isOwner(getName())
                || event.getYaw() != pearlAim.yaw() || event.getPitch() != pearlAim.pitch()) return;
        if (!pearlSearch.isCurrent(pearlTarget.getValue())
                || mc.player.squaredDistanceTo(mc.player.lastX, mc.player.lastY, mc.player.lastZ) > 1.0E-6) return;
        int slot = pearlSlot();
        if (slot == -1 || mc.player.getItemCooldownManager().isCoolingDown(mc.player.getInventory().getStack(slot))) return;
        int previousSlot = mc.player.getInventory().getSelectedSlot();
        float yaw = mc.player.getYaw(), pitch = mc.player.getPitch();
        try {
            mc.player.setYaw(event.getYaw());
            mc.player.setPitch(event.getPitch());
            mc.player.getInventory().setSelectedSlot(slot);
            if (mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND).isAccepted()) {
                pearlThrownThisFall = true;
                pearlFlight = new PearlRescue.Flight(pearlAim.ticks());
                pearlSearch = null;
                mc.player.swingHand(Hand.MAIN_HAND);
            }
        } finally {
            mc.player.setYaw(yaw);
            mc.player.setPitch(pitch);
            mc.player.getInventory().setSelectedSlot(previousSlot);
            ((ClientPlayerInteractionManagerAccessor) mc.interactionManager).omix$syncSelectedSlot();
        }
    }

    private int pearlSlot() {
        for (int slot = 0; slot < 9; slot++) {
            if (mc.player.getInventory().getStack(slot).isOf(Items.ENDER_PEARL)) return slot;
        }
        return -1;
    }

    private boolean holdPearlFreeze() {
        return pearlFlight != null && stuckUntilGround.getValue();
    }

    private void setPearlFreeze(boolean freeze) {
        if (freeze) {
            pearlFreeze = getModule(Stuck.class);
            pearlFreeze.beginClutchFreeze(this);
        } else if (pearlFreeze != null) {
            pearlFreeze.endClutchFreeze(this, true);
            pearlFreeze = null;
        }
    }

    @EventTarget
    @EventPriority(Integer.MAX_VALUE)
    public void onPearlPacket(PacketEvent event) {
        if (!mode.is("Pearl") || event.getType() != PacketEvent.Type.Send || event.isCancelled()) return;
        if (event.getPacket() instanceof ClientTickEndC2SPacket) {
            itemUsedThisTick = false;
        } else if (event.getPacket() instanceof PlayerInteractItemC2SPacket) {
            itemUsedThisTick = true;
        } else if (pearlThrownThisFall && pearlAim != null
                && event.getPacket() instanceof PlayerMoveC2SPacket move && move.changesLook()) {
            // NoFall can change pitch after PRE. Keep this movement and the client's angle cache in sync.
            var accessor = (PlayerMoveC2SPacketAccessor) move;
            accessor.setYaw(pearlAim.yaw());
            accessor.setPitch(pearlAim.pitch());
        }
    }

    @EventTarget
    public void onPacket(PacketEvent event) {
        if (!mode.is("Pearl") && event.getType() == PacketEvent.Type.Received
                && event.getPacket() instanceof PlayerPositionLookS2CPacket) {
            resetState();
        }
    }

    @EventTarget
    public void onPositionApplied(PlayerPositionLookEvent event) {
        if (mode.is("Pearl") && !holdPearlFreeze()) clearProtection();
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        if (pearlFreeze != null) {
            pearlFreeze.endClutchFreeze(this, false);
            pearlFreeze = null;
        }
        resetState();
    }

    private void updateGroundedPosition() {
        if (mc.player == null || mc.world == null || mode.is("Blink")) return;
        Box supportBox = mc.player.getBoundingBox().stretch(0.0, -0.001, 0.0);
        if (mc.player.isOnGround() || mc.world.getBlockCollisions(mc.player, supportBox).iterator().hasNext()) {
            lastGroundedPosition = new Vec3d(mc.player.getX(), mc.player.getY(), mc.player.getZ());
        }
    }

    private boolean isFallingIntoVoid() {
        if (mc.player.isOnGround()) return false;
        // Modern worlds can extend below Y=0; scan down to this world's actual floor.
        double depth = mc.player.getY() - mc.world.getBottomY();
        return depth < 0.0 || !mc.world.getBlockCollisions(mc.player,
                mc.player.getBoundingBox().stretch(0.0, -depth, 0.0)).iterator().hasNext();
    }

    private boolean isScaffoldActive() {
        Scaffold scaffold = getModule(Scaffold.class);
        ScaffoldX scaffoldX = getModule(ScaffoldX.class);
        return (scaffold != null && scaffold.isEnabled()) || (scaffoldX != null && scaffoldX.isEnabled());
    }

    private void handlePearlUse() {
        boolean usePressed = mc.options.useKey.isPressed();
        if (usePressed
                && !wasUsePressed
                && mc.player.getMainHandStack().isOf(Items.ENDER_PEARL)) {
            resetBlink();
        }
        wasUsePressed = usePressed;
    }

    private Box getSafePositionBox() {
        float halfWidth = mc.player.getWidth() / 2.0F;
        return new Box(
                lastSafePosition.x - halfWidth,
                lastSafePosition.y,
                lastSafePosition.z - halfWidth,
                lastSafePosition.x + halfWidth,
                lastSafePosition.y + mc.player.getHeight(),
                lastSafePosition.z + halfWidth
        );
    }

    private boolean isOverVoid(Box box) {
        if (mc.world == null) return true;

        int minX = MathHelper.floor(box.minX);
        int maxX = MathHelper.floor(box.maxX + 1.0E-6);
        int minZ = MathHelper.floor(box.minZ);
        int maxZ = MathHelper.floor(box.maxZ + 1.0E-6);
        int startY = MathHelper.floor(box.minY) - 1;

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = startY; y >= mc.world.getBottomY(); y--) {
                    if (!mc.world.getBlockState(new BlockPos(x, y, z)).isReplaceable()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private void resetBlink() {
        if (blinking && instance.getPacketManager() != null) {
            instance.getPacketManager().getBlink().dispatch(this);
        }
        blinking = false;
        lastSafePosition = null;
    }

    private void resetState() {
        pearlThrownThisFall = false;
        itemUsedThisTick = false;
        clearProtection();
    }

    // A timeout or mid-air correction ends tracking, but the same fall can continue.
    private void clearProtection() {
        setPearlFreeze(false);
        pearlSearch = null;
        pearlAim = null;
        pearlFlight = null;
        nextSearch = 0;
        resetBlink();
        inVoid = false;
        wasInVoid = false;
        wasUsePressed = false;
        lastGroundedPosition = null;
        fallDistanceAccumulated = 0.0;
    }

    public boolean isBufferingPackets() {
        return blinking;
    }
}
