package cn.omix.module.impl.player;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.LivingUpdateEvent;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.MoveInputEvent;
import cn.omix.event.impl.MoveMathEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.StrafeEvent;
import cn.omix.event.impl.TickEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.management.RotationManager;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.move.AntiVoid;
import cn.omix.module.impl.world.Scaffold;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.network.PacketUtil;
import injection.accessor.PlayerMoveC2SPacketAccessor;
import net.minecraft.item.BowItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.util.math.Vec3d;

import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;

public final class Stuck extends Module {
    private final ModeValue mode = new ModeValue(
            "Mode",
            "Delay",
            "Delay",
            "Packet",
            "Freeze",
            "Cancel"
    );
    private final NumberValue freezeTick = new NumberValue(
            "Freeze Tick",
            20,
            1,
            20,
            1,
            () -> mode.is("Freeze")
    );
    private final BoolValue noMove = new BoolValue(
            "No Move",
            true,
            () -> mode.is("Freeze") || mode.is("Cancel")
    );

    private final Queue<CommonPongC2SPacket> pongQueue = new ConcurrentLinkedQueue<>();
    private int stuckState;
    private Packet<?> capturedPacket;
    private float savedYaw;
    private float savedPitch;
    private boolean pendingDisable;

    private int stuckTick;
    private Integer criticalsWaitTicks;
    private boolean criticalsFreezeOverride;
    private boolean criticalsWasEnabled;
    private String criticalsPreviousMode;
    private int criticalsPreviousStuckTick;
    private String activeMode = "Delay";
    private final Set<Module> clutchOwners = new HashSet<>();
    private boolean clutchWasEnabled;
    private String clutchPreviousMode;
    private int clutchPreviousStuckTick;

    public Stuck() {
        super("Stuck", Category.Player);
    }

    @Override
    public void onEnable() {
        activeMode = mode.getValue();
        resetState();
        stuckTick = 0;

        if (usesPacketStuck() && mc.player != null) {
            savedYaw = RotationManager.getAppliedYaw(mc.player.getYaw());
            savedPitch = RotationManager.isRotating()
                    ? RotationManager.currentRotations[1]
                    : mc.player.getPitch();
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        if (enabled) {
            if (mc.player != null) {
                super.setEnabled(true);
            }
            return;
        }

        if (!isNativeBehaviorActive()) return;

        if (!mode.is("Delay")
                || mc.player == null
                || stuckState == 3) {
            super.setEnabled(false);
        } else {
            pendingDisable = true;
        }
    }

    @Override
    public void onDisable() {
        endCriticalsFreeze(false);
        flushPongs();
        resetState();
        stuckTick = 0;
    }

    @EventTarget
    public void onTick(TickEvent event) {
        syncMode();
        setSuffix(mode.getValue());

        if (!mode.is("Packet") || mc.player == null) return;
        if (disableScaffold()) return;

        if (!isAntiVoidActive()) {
            sendWithoutEvent(new ClientCommandC2SPacket(
                    mc.player,
                    ClientCommandC2SPacket.Mode.START_FALL_FLYING
            ));
        }
    }

    @EventTarget
    public void onMotion(MotionEvent event) {
        if (!usesPacketStuck() || mc.player == null || !event.isPost()) return;

        if (!isAntiVoidActive() && disableScaffold()) return;
        mc.player.setVelocity(Vec3d.ZERO);

        if (stuckState == 1) {
            stuckState = 2;
            float currentYaw = event.getYaw();
            float currentPitch = event.getPitch();

            if (capturedPacket != null
                    && shouldSendRotationBefore(capturedPacket)
                    && (savedYaw != currentYaw || savedPitch != currentPitch)) {
                sendWithoutEvent(new PlayerMoveC2SPacket.LookAndOnGround(
                        currentYaw,
                        currentPitch,
                        mc.player.isOnGround(),
                        mc.player.horizontalCollision
                ));
                flushPongs();
                savedYaw = currentYaw;
                savedPitch = currentPitch;
            }

            if (capturedPacket != null) {
                sendWithoutEvent(capturedPacket);
                capturedPacket = null;
            }
        } else if (!isAntiVoidActive() && mode.is("Packet") && mc.player.age % 10 == 0) {
            flushPongs();
        }

        if (pendingDisable) {
            if (mode.is("Delay")) {
                sendWithoutEvent(new PlayerMoveC2SPacket.PositionAndOnGround(
                        mc.player.getX() + 1337.0,
                        mc.player.getY(),
                        mc.player.getZ() + 1337.0,
                        mc.player.isOnGround(),
                        mc.player.horizontalCollision
                ));
            } else {
                sendWithoutEvent(new ClientCommandC2SPacket(
                        mc.player,
                        ClientCommandC2SPacket.Mode.START_FALL_FLYING
                ));
            }

            flushPongs();
            stuckState = 3;
            pendingDisable = false;
        }
    }

    @EventTarget
    public void onStrafe(StrafeEvent event) {
        if (!usesPacketStuck()) return;

        if (mc.player != null) {
            mc.player.setSprinting(false);
        }
        event.setCancelled();
    }

    @EventTarget
    private void onMoveMath(MoveMathEvent event) {
        if ((!mode.is("Freeze") && !mode.is("Cancel")) || mc.player == null || mc.world == null) return;

        switch (mode.getValue()) {
            case "Freeze" -> {
                int waitTicks = criticalsWaitTicks != null && !isClutchFreezeActive()
                        ? criticalsWaitTicks : freezeTick.getValue().intValue();
                if (stuckTick >= waitTicks) {
                    stuckTick = 0;
                    event.setCancelled(false);
                } else {
                    event.setCancelled(true);
                }
            }
            case "Cancel" -> event.setCancelled(true);
        }
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent event) {
        if ((mode.is("Freeze") || mode.is("Cancel")) && noMove.getValue()) {
            event.setForward(0);
            event.setStrafe(0);
        }
    }

    @EventTarget
    public void onLivingUpdate(LivingUpdateEvent event) {
        syncMode();
        if (mode.is("Freeze") || mode.is("Cancel")) {
            stuckTick++;
        }
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        endCriticalsFreeze(false);
        stuckState = 3;
        capturedPacket = null;
        pongQueue.clear();
        stuckTick = 0;
        if (isClutchFreezeActive()) {
            clutchOwners.clear();
            restoreClutchFreeze(false);
        } else {
            setEnabled(false);
        }
    }

    @EventTarget
    @EventPriority(1)
    public void onPacket(PacketEvent event) {
        if (!usesPacketStuck() || mc.player == null) return;

        if (event.getType() == PacketEvent.Type.Received) {
            if (event.getPacket() instanceof PlayerPositionLookS2CPacket && mode.is("Delay")) {
                flushPongs();
                stuckState = 3;
                setEnabled(false);
            }
            return;
        }

        if (isAntiVoidActive()) return;

        Packet<?> packet = event.getPacket();
        if (packet instanceof PlayerMoveC2SPacket movePacket) {
            if (stuckState != 1 && mode.is("Packet")) {
                PlayerMoveC2SPacketAccessor accessor = (PlayerMoveC2SPacketAccessor) movePacket;
                accessor.setYaw(mc.player.getYaw() + ThreadLocalRandom.current().nextFloat() - 0.5F);
                accessor.setPitch(mc.player.getPitch());
            }
            event.setCancelled();
        } else if (packet instanceof CommonPongC2SPacket pongPacket) {
            pongQueue.offer(pongPacket);
            event.setCancelled();
        } else if (packet instanceof PlayerInteractItemC2SPacket
                || packet instanceof PlayerActionC2SPacket) {
            capturedPacket = packet;
            stuckState = 1;
            event.setCancelled();
        }
    }

    private void syncMode() {
        if (activeMode.equalsIgnoreCase(mode.getValue())) return;

        boolean switchedBehavior = usesPacketStuck(activeMode) != usesPacketStuck(mode.getValue());
        activeMode = mode.getValue();
        if (!switchedBehavior) return;

        flushPongs();
        resetState();
        stuckTick = 0;

        if (usesPacketStuck() && mc.player != null) {
            savedYaw = RotationManager.getAppliedYaw(mc.player.getYaw());
            savedPitch = RotationManager.isRotating()
                    ? RotationManager.currentRotations[1]
                    : mc.player.getPitch();
        }
    }

    /** Scaffold and AntiVoid can need the same freeze during a fall. */
    public void beginClutchFreeze(Module owner) {
        endCriticalsFreeze(true);
        if (clutchOwners.isEmpty()) {
            clutchWasEnabled = isNativeBehaviorActive();
            clutchPreviousMode = mode.getValue();
            clutchPreviousStuckTick = stuckTick;
            stuckTick = 0;
        }
        clutchOwners.add(owner);
        mode.setValue("Freeze");
        if (isNativeBehaviorActive()) {
            syncMode();
        } else {
            setEnabled(true);
        }
    }

    /** Enter Freeze once; subsequent updates change timing without restarting it. */
    public void beginCriticalsFreeze(int ticks) {
        if (mc.player == null || isClutchFreezeActive()) return;
        if (!criticalsFreezeOverride) {
            criticalsFreezeOverride = true;
            criticalsWasEnabled = isNativeBehaviorActive();
            criticalsPreviousMode = mode.getValue();
            criticalsPreviousStuckTick = stuckTick;
            stuckTick = 0;
        }
        criticalsWaitTicks = ticks;
        mode.setValue("Freeze");
        if (isNativeBehaviorActive()) syncMode();
        else setEnabled(true);
    }

    public void endCriticalsFreeze(boolean restoreEnabledState) {
        if (!criticalsFreezeOverride) return;
        boolean remainEnabled = restoreEnabledState && criticalsWasEnabled;
        String previousMode = criticalsPreviousMode;
        int previousTick = criticalsPreviousStuckTick;
        // Clear ownership before disabling, since onDisable also cleans up.
        criticalsFreezeOverride = false;
        criticalsWaitTicks = null;
        criticalsWasEnabled = false;
        criticalsPreviousMode = null;
        criticalsPreviousStuckTick = 0;

        if (!remainEnabled && isNativeBehaviorActive()) {
            // An override may have been edited to Delay in the GUI; cleanup
            // must still finish immediately, without Delay's deferred disable.
            super.setEnabled(false);
        }
        mode.setValue(previousMode);
        if (remainEnabled) {
            if (isNativeBehaviorActive()) syncMode();
            else setEnabled(true);
            if (mode.is("Freeze") || mode.is("Cancel")) stuckTick = previousTick;
        }
    }

    public boolean isClutchFreezeActive() {
        return !clutchOwners.isEmpty();
    }

    public void endClutchFreeze(Module owner, boolean restoreEnabledState) {
        if (clutchOwners.remove(owner) && clutchOwners.isEmpty()) {
            restoreClutchFreeze(restoreEnabledState);
        }
    }

    private void restoreClutchFreeze(boolean restoreEnabledState) {
        boolean shouldRemainEnabled = restoreEnabledState && clutchWasEnabled;
        if (!shouldRemainEnabled && isNativeBehaviorActive()) {
            super.setEnabled(false);
        }

        mode.setValue(clutchPreviousMode);
        if (shouldRemainEnabled && (mode.is("Freeze") || mode.is("Cancel"))) {
            stuckTick = clutchPreviousStuckTick;
        }
        if (shouldRemainEnabled) {
            if (isNativeBehaviorActive()) {
                syncMode();
            } else {
                setEnabled(true);
            }
        }

        clutchWasEnabled = false;
        clutchPreviousMode = null;
        clutchPreviousStuckTick = 0;
    }

    private void resetState() {
        stuckState = 0;
        capturedPacket = null;
        pendingDisable = false;
        pongQueue.clear();
    }

    private boolean usesPacketStuck() {
        return usesPacketStuck(mode.getValue());
    }

    private boolean usesPacketStuck(String selectedMode) {
        return selectedMode.equalsIgnoreCase("Delay") || selectedMode.equalsIgnoreCase("Packet");
    }

    private boolean shouldSendRotationBefore(Packet<?> packet) {
        if (packet instanceof PlayerInteractItemC2SPacket interactPacket) {
            ItemStack heldStack = mc.player.getStackInHand(interactPacket.getHand());
            return !(heldStack.getItem() instanceof BowItem) && !isBowlFood(heldStack);
        }

        if (packet instanceof PlayerActionC2SPacket actionPacket) {
            return actionPacket.getAction() == PlayerActionC2SPacket.Action.RELEASE_USE_ITEM
                    && mc.player.getActiveItem().getItem() instanceof BowItem;
        }

        return false;
    }

    private boolean isBowlFood(ItemStack stack) {
        return stack.isOf(Items.MUSHROOM_STEW)
                || stack.isOf(Items.RABBIT_STEW)
                || stack.isOf(Items.BEETROOT_SOUP)
                || stack.isOf(Items.SUSPICIOUS_STEW);
    }

    private boolean disableScaffold() {
        ScaffoldX scaffoldX = getModule(ScaffoldX.class);
        if (scaffoldX != null && scaffoldX.isEnabled()) {
            scaffoldX.setEnabled(false);
            return true;
        }

        Scaffold scaffold = getModule(Scaffold.class);
        if (scaffold != null && scaffold.isEnabled()) {
            scaffold.setEnabled(false);
            return true;
        }

        return false;
    }

    private boolean isAntiVoidActive() {
        if (mc.player == null) return false;

        AntiVoid antiVoid = getModule(AntiVoid.class);
        return antiVoid != null
                && antiVoid.isEnabled()
                && !mc.player.isOnGround()
                && antiVoid.isBufferingPackets();
    }

    private void flushPongs() {
        CommonPongC2SPacket packet;
        while ((packet = pongQueue.poll()) != null) {
            sendWithoutEvent(packet);
        }
    }

    private void sendWithoutEvent(Packet<?> packet) {
        PacketUtil.sendPacketNoEvent(packet);
    }
}
