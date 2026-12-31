package cn.omix.module.impl.move;

import cn.omix.management.movement.MovementCorrection;
import cn.omix.management.rotation.RotationRequest;
import cn.omix.event.impl.RotationRequestEvent;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.impl.JumpEvent;
import cn.omix.event.impl.LivingUpdateEvent;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.MoveEvent;
import cn.omix.event.impl.MoveInputEvent;
import cn.omix.event.impl.MoveMathEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.PlayerPostTickEvent;
import cn.omix.event.impl.PlayerUpdateEvent;
import cn.omix.event.impl.StrafeEvent;
import cn.omix.event.impl.TickEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.management.RotationManager;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.combat.Aura;
import cn.omix.module.impl.combat.Velocity;
import cn.omix.module.impl.player.Freecam;
import cn.omix.module.impl.world.Scaffold;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.module.value.impl.KeyValue;
import cn.omix.script.api.Registration;
import cn.omix.util.Util;
import cn.omix.util.misc.TimerSpeedUtil;
import cn.omix.util.move.PredictionTimerBalance;
import cn.omix.util.move.HypixelPrediction;
import cn.omix.util.move.OldNcpSpeedMode;
import cn.omix.util.move.RewoundFlagDisableState;
import cn.omix.util.move.RewoundSpeedMode;
import cn.omix.util.player.MovementUtil;
import cn.omix.util.network.PacketUtil;
import cn.omix.util.misc.KeyUtil;
import net.minecraft.entity.MovementType;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.StairsBlock;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.block.Blocks;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;

public class Speed extends Module {
    private final ModeValue mode = new ModeValue("Mode", "Ground", "Ground", "Vulcan", "Prediction", "Prediction2", "HypixelPrediction",
            "SmoothPrediction", "Normal", "Vanilla", "Smooth Vanilla", "Hypixel NCP Hop", "Modern MMC",
            "Boost", "Flag Boost", "NCP", "Verus", "Miniblox", "OldNCP", "Rewound", "GrimResync");
    private final BoolValue damageBoost = new BoolValue("Damage Boost", false,  () -> mode.is("Vulcan"));
    private final NumberValue vanillaSpeed = new NumberValue("Speed", 1, 0.1f, 10, 0.1f,
            () -> mode.is("Ground") || mode.is("Vanilla") || mode.is("Smooth Vanilla") || mode.is("Flag Boost"));
    private final BoolValue vanillaAutoBHop = new BoolValue("Auto BHop", true, () -> mode.is("Vanilla"));
    private final NumberValue timerBoostMultiplier = new NumberValue("Timer Boost Multiplier", 0.75F, 0.1F, 1.0F, 0.05F, this::isPredictionMode);
    private final NumberValue lowTimerTicks = new NumberValue("Low Timer Ticks", 6, 1, 10, 1, this::isPredictionMode);
    private final BoolValue rotation = new BoolValue("Rotation", false, this::isPredictionMode);
    private final BoolValue groundView = new BoolValue("Ground View", false, () -> mode.is("SmoothPrediction"));
    private final BoolValue rotate45 = new BoolValue("45° Degree", true,
            () -> mode.is("HypixelPrediction") || mode.is("SmoothPrediction"));
    private final BoolValue hypixelOnlyWhenSpace = new BoolValue("Only when space pressed", true, () -> mode.is("HypixelPrediction"));
    private final BoolValue hypixelPauseVelocity = new BoolValue("Pause while velocity working", true, () -> mode.is("HypixelPrediction"));
    private final NumberValue multiplier = new NumberValue("Multiplier", 1.0F, 0.0F, 10.0F, 0.1F, () -> mode.is("Normal"));
    private final NumberValue friction = new NumberValue("Friction", 1.0F, 0.0F, 10.0F, 0.1F, () -> mode.is("Normal"));
    private final NumberValue strafe = new NumberValue("Strafe", 0, 0, 100, 1, () -> mode.is("Normal"));
    private final BoolValue disableWhileFlying = new BoolValue("Disable while flying", true);
    private final BoolValue lagBackCheck = new BoolValue("LagBack Check", true, () -> !mode.is("GrimResync"));
    final NumberValue resyncSpeed = new NumberValue("GrimResync Speed", 20F, 4F, 80F, 1F, () -> mode.is("GrimResync"));
    final BoolValue autoJump = new BoolValue("Auto Jump", true,
            () -> mode.is("GrimResync") || mode.is("SmoothPrediction"));
    private final BoolValue oldNcpTimer = new BoolValue("OldNCP Timer", true, () -> mode.is("OldNCP"));
    private final NumberValue rewoundTimer = new NumberValue("Rewound Timer", 1.1F, 1.0F, 2.0F, 0.05F,
            () -> mode.is("Rewound"));
    private final NumberValue rewoundDamageBoost = new NumberValue("Rewound Damage Boost", 1.5F, 1.0F, 3.0F, 0.05F,
            () -> mode.is("Rewound"));
    private final NumberValue rewoundDisablerAfterFlag = new NumberValue("Disabler After Flag (ms)", 500.0F, 0.0F, 5000.0F, 50.0F,
            () -> mode.is("Rewound"));
    private final BoolValue rewoundLowHop = new BoolValue("Rewound Lowhop", false, () -> mode.is("Rewound"));
    private final BoolValue rewoundCollisionPrediction = new BoolValue("Rewound Collision Prediction", true,
            () -> mode.is("Rewound") && rewoundLowHop.getValue());
    private final KeyValue rewoundLowHopDisableKey = new KeyValue("Rewound Lowhop Disable Key", 0,
            () -> mode.is("Rewound") && rewoundLowHop.getValue());
    private final BoolValue rewoundDisableBobbing = new BoolValue("Rewound Disable View Bobbing", true,
            () -> mode.is("Rewound") && rewoundLowHop.getValue());
    private final BoolValue rewoundDisabler = new BoolValue("Rewound Disabler", false, () -> mode.is("Rewound"));
    private final NumberValue rewoundDisablerSpeed = new NumberValue("Rewound Disabler Speed", 1F, .5F, 10F, .1F,
            () -> mode.is("Rewound") && rewoundDisabler.getValue());

    private String activeMode;
    private int airTicks;
    private int flagBoostTicks;
    private float boostSpeed;

    private int ticks;
    private float yaw;
    private boolean finished;
    private boolean rotated;
    private float rotationYaw;
    private YawOffsetMode yawOffsetMode = YawOffsetMode.AIR;
    private final PredictionTimerBalance prediction2Timer = new PredictionTimerBalance();
    private String lastPredictionMode;
    private final HypixelPrediction hypixelPrediction = new HypixelPrediction();
    private final SmoothPrediction smoothPrediction = new SmoothPrediction();
    private final ResyncView smoothView = new ResyncView();
    private double smoothTakeoffY = Double.NaN;
    private RotationRequest hypixelRotationRequest;
    private final OldNcpSpeedMode oldNcp = new OldNcpSpeedMode();
    private GrimResyncSpeedMode grimResync;
    private final RewoundSpeedMode rewound = new RewoundSpeedMode();
    private final RewoundFlagDisableState rewoundFlagDisable = new RewoundFlagDisableState();
    private final Object rewoundFlagRestartOwner = new Object();
    private Registration rewoundFlagTickRegistration;
    private Registration rewoundFlagWorldRegistration;
    private boolean rewoundFlagAutoToggling;
    private boolean enabledByAutoBlock;

    public Speed() {
        super("Speed", Category.Move);
        mode.onChange((previous, current) -> {
            if ("GrimResync".equals(previous)) stopGrimResync();
            if ("SmoothPrediction".equals(previous)) {
                resetSmoothPrediction();
                resetHypixelPrediction();
            }
            if (!"Rewound".equals(current)) {
                cancelRewoundFlagRestart();
            }
        });
    }

    public void setAutoBlockActive(boolean active) {
        if (active) {
            if (isEnabled() || rewoundFlagDisable.isWaitingReEnable()) return;
            enabledByAutoBlock = true;
            super.setEnabled(true);
        } else if (enabledByAutoBlock) {
            enabledByAutoBlock = false;
            if (isEnabled()) super.setEnabled(false);
            else cancelRewoundFlagRestart();
        }
    }

    public boolean isEnabledByAutoBlock() {
        return enabledByAutoBlock;
    }

    @Override
    public void setEnabled(boolean enabled) {
        if (!rewoundFlagAutoToggling) enabledByAutoBlock = false;
        super.setEnabled(enabled);
    }

    private enum YawOffsetMode {
        GROUND,
        AIR,
        CONSTANT
    }

    @Override
    public void onEnable() {
        if (!rewoundFlagAutoToggling) {
            cancelRewoundFlagRestart();
        } else {
            rewoundFlagDisable.reset();
        }
        activeMode = mode.getValue();
        resetAddedModes();
        ticks = 0;
        finished = false;
        rotated = false;
        prediction2Timer.reset();
        lastPredictionMode = null;
    }

    @Override
    public void onDisable() {
        if (!rewoundFlagAutoToggling) {
            cancelRewoundFlagRestart();
        }
        if (activeMode == null) return;
        if (!shouldPause()) stopMode(activeMode);
        resetAddedModes();
        if (usesSharedTimer()) resetPredictionTimer();
        activeMode = null;
        rotated = false;
        lastPredictionMode = null;
    }

    @EventTarget
    public void onRotationRequest(RotationRequestEvent event) {
        if (!isNativeBehaviorActive() || mc.player == null || mc.world == null) return;
        if (!syncMode()) return;
        if (mode.is("HypixelPrediction") || mode.is("SmoothPrediction")) {
            submitHypixelPredictionRotation(event);
            return;
        }
        if (!isPredictionRotationActive()) return;
        // Prediction and movement correction must use exactly the same yaw this tick.
        event.submit(RotationRequest.builder(getName(),
                        new float[]{getPredictionRotationYaw(), mc.player.getPitch()}, 100)
                .speed(0).movementCorrection(MovementCorrection.Prediction).build());
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (!syncMode()) return;
        if (mode.is("SmoothPrediction")) {
            // Each completed move owns just one interpolation interval, even if the next tick is cancelled.
            TimerSpeedUtil.clearTemporaryOverride(this);
            return;
        }
        if (mode.is("HypixelPrediction")) {
            boolean moving = isHypixelPredictionMoving();
            Velocity velocity = getModule(Velocity.class);
            // Amunix's Hypixel.handleVelocity has no direct counterpart here.
            boolean handlingVelocity = hypixelPauseVelocity.getValue() && velocity != null
                    && velocity.isNativeBehaviorActive() && velocity.isAttacking();
            TimerSpeedUtil.setTimerSpeed(hypixelPrediction.tick(moving && !handlingVelocity));
            return;
        }
        String predictionMode = isPredictionMode() ? mode.getValue() : null;
        if (mc.player == null || predictionMode == null) {
            if (lastPredictionMode != null) {
                resetPredictionTimer();
                lastPredictionMode = null;
            }
            rotated = false;
            return;
        }

        if (!predictionMode.equals(lastPredictionMode)) {
            resetPredictionTimer();
            lastPredictionMode = predictionMode;
        }

        if (mode.is("Prediction2")) {
            handlePrediction2Timer();
        } else {
            handlePredictionTimer();
        }
        handlePredictionRotation();
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        cancelRewoundFlagRestart();
        if (grimResync != null) grimResync.reset();
        oldNcp.reset();
        rewound.reset();
        resetSmoothPrediction();
        resetHypixelPrediction();
        if (mode.is("HypixelPrediction")) TimerSpeedUtil.reset();
    }

    @EventTarget
    public void onPlayerUpdate(PlayerUpdateEvent event) {
        if (!mode.is("GrimResync") || !syncMode() || event.isCancelled()) return;
        if (grimResync == null) grimResync = new GrimResyncSpeedMode(this);
        grimResync.onPlayerUpdate();
    }

    @EventTarget
    public void onMoveMath(MoveMathEvent event) {
        if (mode.is("GrimResync") && syncMode() && grimResync != null) grimResync.onMoveMath(event);
    }

    @EventTarget
    public void onJump(JumpEvent event) {
        if (!mode.is("SmoothPrediction") || !syncMode() || !canSmoothSprint()) return;
        if (mc.player.isOnGround() && MovementUtil.isMoving()) {
            smoothPrediction.start(mc.player.getVelocity().y, mc.player.getFinalGravity());
            if (groundView.getValue()) smoothTakeoffY = mc.player.getY();
        }
    }

    @EventTarget
    public void onPlayerPostTick(PlayerPostTickEvent event) {
        if (mode.is("SmoothPrediction") && syncMode()) {
            if (!Double.isNaN(smoothTakeoffY)) updateGroundView();
            if (smoothPrediction.active()) updateSmoothPrediction();
        }
        if (mode.is("GrimResync") && syncMode() && grimResync != null) grimResync.onPlayerPostTick();
    }

    private boolean canTrackSmoothJump() {
        var player = mc.player;
        return player != null && mc.world != null && player.isAlive() && !player.hasVehicle() && !player.isGliding()
                && !player.isTouchingWater() && !player.isInLava() && !player.isClimbing()
                && !isFlyActive() && !Freecam.isActive() && mc.getCameraEntity() == player;
    }

    private boolean canSmoothSprint() {
        return canTrackSmoothJump() && mc.player.isSprinting() && !mc.player.isSneaking() && !mc.player.horizontalCollision;
    }

    private void updateGroundView() {
        var player = mc.player;
        if (!groundView.getValue() || !canTrackSmoothJump()) {
            smoothTakeoffY = Double.NaN;
            smoothView.reset();
            return;
        }

        // Keep the landing interval flat, even if the sprint key was released in mid-air.
        double height = player.getY() - smoothTakeoffY;
        boolean landed = player.isOnGround() || height <= 0;
        double drop = landed ? 0 : player.calcDistanceFromBottomCollision(height);
        smoothView.tickGround(player.getLerpedPos(0), player.getEntityPos(), player.age, drop);
        if (landed) smoothTakeoffY = Double.NaN;
    }

    private void updateSmoothPrediction() {
        var player = mc.player;
        if (!canSmoothSprint() || !MovementUtil.isMoving() || (player.verticalCollision && !player.isOnGround())) {
            smoothPrediction.reset();
            return;
        }

        // The renderer interpolates this move. Velocity already includes drag for the next one.
        double distance = Math.hypot(player.getX() - player.lastX, player.getZ() - player.lastZ);
        double input = Math.hypot(player.forwardSpeed, player.sidewaysSpeed);
        float timer = smoothPrediction.tick(distance, player.getVelocity().horizontalLength(), input,
                player.isOnGround(), mc.getRenderTickCounter().getTickProgress(true));
        if (timer != 1.0F) TimerSpeedUtil.setTemporaryOverride(this, timer);
    }

    private void resetSmoothPrediction() {
        smoothPrediction.reset();
        smoothTakeoffY = Double.NaN;
        smoothView.reset();
        TimerSpeedUtil.clearTemporaryOverride(this);
    }

    ResyncView resyncView() {
        if (isGroundViewActive()) return smoothView;
        return grimResync == null ? null : grimResync.view();
    }

    public boolean isGroundViewActive() {
        return isNativeBehaviorActive() && mode.is("SmoothPrediction") && groundView.getValue()
                && mc.player != null && smoothView.hasSample(mc.player);
    }

    public boolean receiveGrimResyncPacket(Packet<?> packet) {
        return isNativeBehaviorActive() && mode.is("GrimResync") && syncMode()
                && grimResync != null && grimResync.receive(packet);
    }

    private void stopGrimResync() {
        if (grimResync == null) return;
        GrimResyncSpeedMode previous = grimResync;
        grimResync = null;
        previous.stop();
    }

    private boolean isHypixelPredictionMoving() {
        return mc.player != null && mc.world != null
                && (mc.options.jumpKey.isPressed() || !hypixelOnlyWhenSpace.getValue())
                && MovementUtil.isMoving();
    }

    private void submitHypixelPredictionRotation(RotationRequestEvent event) {
        if (!rotate45.getValue() || isScaffoldActive()) return;
        if (mode.is("SmoothPrediction")) {
            boolean jumping = mc.player.isOnGround()
                    ? autoJump.getValue() || mc.options.jumpKey.isPressed()
                    : smoothPrediction.active();
            if (!jumping || !canSmoothSprint() || !MovementUtil.movementInput()) return;
        } else if (!isHypixelPredictionMoving()) return;
        Aura aura = getModule(Aura.class);
        int priority = aura != null && aura.isEnabled() && aura.getTarget() != null
                && mc.player.isOnGround() ? 450 : 100;
        var options = mc.options;
        int forward = (options.forwardKey.isPressed() ? 1 : 0) - (options.backKey.isPressed() ? 1 : 0);
        int right = (options.rightKey.isPressed() ? 1 : 0) - (options.leftKey.isPressed() ? 1 : 0);
        float yaw = HypixelPrediction.movementYaw(mc.player.getYaw(), forward, right, mc.player.isOnGround());
        float pitch = RotationManager.currentRotations == null
                ? mc.player.getPitch() : RotationManager.currentRotations[1];
        hypixelRotationRequest = RotationRequest.builder(getName(), new float[]{yaw, pitch}, priority)
                .speed(0).movementCorrection(MovementCorrection.Silent).build();
        event.submit(hypixelRotationRequest);
    }

    private void resetHypixelPrediction() {
        hypixelPrediction.reset();
        RotationManager.release(hypixelRotationRequest);
        hypixelRotationRequest = null;
    }

    private void handlePredictionTimer() {
        if (canBoost()) {
            if (!mc.player.isOnGround()) {
                if (ticks < lowTimerTicks.getValue().intValue()
                        && !finished
                        && mc.player.getVelocity().y < 0.0) {
                    ticks++;
                    TimerSpeedUtil.setTimerSpeed(timerBoostMultiplier.getValue());
                    if (ticks == lowTimerTicks.getValue().intValue()) {
                        finished = true;
                    }
                }

                if (finished && ticks > 0) {
                    ticks--;
                    TimerSpeedUtil.setTimerSpeed(2.0F);
                    if (ticks == 0) {
                        TimerSpeedUtil.reset();
                        finished = false;
                    }
                }
            } else {
                resetPredictionTimer();
            }
        } else {
            resetPredictionTimer();
        }
    }

    private void handlePrediction2Timer() {
        if (mc.player.isOnGround()) {
            TimerSpeedUtil.reset();
            prediction2Timer.prepareNextJump();
            return;
        }

        if (!canBoost()) {
            TimerSpeedUtil.reset();
            return;
        }

        float timerSpeed;
        if (mc.player.getVelocity().y > 0.0) {
            timerSpeed = prediction2Timer.boost();
        } else {
            timerSpeed = prediction2Timer.slow(
                    timerBoostMultiplier.getValue(),
                    lowTimerTicks.getValue().intValue()
            );
        }

        if (PredictionTimerBalance.isNormalSpeed(timerSpeed)) {
            TimerSpeedUtil.reset();
        } else {
            TimerSpeedUtil.setTimerSpeed(timerSpeed);
        }
    }

    private void handlePredictionRotation() {
        rotated = false;
        if (!rotation.getValue() || !canBoost() || isKillAuraEnabled() || isDiggingTargetBlock()) {
            return;
        }

        switch (yawOffsetMode) {
            case GROUND -> yaw = mc.player.isOnGround() ? getYawOffsetFromKeys() : 0.0F;
            case AIR -> yaw = !mc.player.isOnGround()
                    && mc.options.forwardKey.isPressed()
                    && !mc.options.leftKey.isPressed()
                    && !mc.options.rightKey.isPressed() ? -45.0F : 0.0F;
            case CONSTANT -> yaw = getYawOffsetFromKeys();
        }

        rotationYaw = mc.player.getYaw() - yaw;
        rotated = true;
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent event) {
        if (!syncMode()) return;
        if (grimResync != null) {
            grimResync.onMoveInput(event);
            return;
        }
        if (mode.is("OldNCP")) {
            if (mc.player != null && (event.getForward() != 0 || event.getStrafe() != 0) && !isSpeedTowering()) {
                event.setJumping(false);
            }
            return;
        }
        if (mode.is("Rewound")) {
            if (event.isJumping() && (event.getForward() != 0 || event.getStrafe() != 0)
                    && mc.player != null && !Freecam.isActive() && mc.getCameraEntity() == mc.player
                    && (!mc.player.getAbilities().allowFlying || mc.player.isOnGround())
                    && !mc.player.isTouchingWater() && !mc.player.isInLava()
                    && !isSpeedTowering() && !isFlyActive()) {
                event.setJumping(false);
            }
            return;
        }
        if (mode.is("HypixelPrediction")) {
            if (mc.player != null && mc.world != null
                    && (mc.options.jumpKey.isPressed() || !hypixelOnlyWhenSpace.getValue())
                    && (event.getForward() != 0 || event.getStrafe() != 0)) {
                event.setJumping(true);
            }
            return;
        }
        if (mode.is("SmoothPrediction")) {
            if (autoJump.getValue() && canSmoothSprint() && mc.player.isOnGround()
                    && !event.isSneaking() && !isScaffoldActive()
                    && (event.getForward() != 0 || event.getStrafe() != 0)) {
                event.setJumping(true);
            }
            return;
        }
        if (mc.player != null && mc.player.isOnGround()
                && (event.getForward() != 0 || event.getStrafe() != 0) && usesAutoHop()) {
            // Suppress only this tick's input; never overwrite the physical jump key.
            event.setJumping(false);
        }
        if (isPredictionMode()
                && rotation.getValue()
                && rotated
                && canBoost()
                && !isKillAuraEnabled()
                && MovementUtil.isForwardPressed()) {
            MovementUtil.fixMovement(event, RotationManager.getAppliedYaw(rotationYaw));
        }
    }

    @EventTarget
    @EventPriority(100)
    public void onStrafe(StrafeEvent event) {
        if (!syncMode()) return;
        if (!mode.is("Normal") || !canBoost()) return;

        if (mc.player.isOnGround()) {
            mc.player.setVelocity(mc.player.getVelocity().x, 0.42F, mc.player.getVelocity().z);
            MovementUtil.setSpeed(MovementUtil.getJumpMotion() * multiplier.getValue(), MovementUtil.getMoveYaw());
            return;
        }

        if (friction.getValue() != 1.0F) {
            event.setFriction(event.getFriction() * friction.getValue());
        }

        if (strafe.getValue() > 0.0F) {
            double speed = MovementUtil.getSpeed();
            double strafeRatio = strafe.getValue() / 100.0F;
            MovementUtil.setSpeed(speed * (1.0F - strafeRatio), MovementUtil.getDirectionYaw());
            MovementUtil.addSpeed(speed * strafeRatio, MovementUtil.getMoveYaw());
            MovementUtil.setSpeed(speed, MovementUtil.getDirectionYaw());
        }
    }

    @EventTarget
    @EventPriority(100)
    public void onLivingUpdate(LivingUpdateEvent event) {
        if (!syncMode()) return;
        if (mc.player == null || mc.world == null) {
            resetAddedModes();
            return;
        }
        airTicks = mc.player.isOnGround() ? 0 : airTicks + 1;
        if (mode.is("OldNCP")) oldNcp.observeStep();
        updateAddedModes();
        if (!mode.is("Normal") || !canBoost()) return;

        PlayerInput input = mc.player.input.playerInput;
        mc.player.input.playerInput = new PlayerInput(
                input.forward(),
                input.backward(),
                input.left(),
                input.right(),
                false,
                input.sneak(),
                input.sprint()
        );
    }

    @EventTarget
    public void onMotion(MotionEvent e) {
        if (mc.player == null) return;

        if (!syncMode()) return;
        setSuffix(mode.getValue());
        if (grimResync != null) {
            grimResync.onMotion(e);
            return;
        }
        if (e.isPre()) {
            switch (mode.getValue()) {
                case "Modern MMC" -> {
                    if (MovementUtil.isMoving() && mc.player.isOnGround()) mc.player.jump();
                }
                case "Flag Boost" -> handleFlagBoostMotion(e);
                case "Ground" -> {
                    if (MovementUtil.isMoving() && mc.player.isOnGround()) {
                        MovementUtil.strafe(vanillaSpeed.getValue() / 4);
                    }
                }

                case "Vulcan" -> {
                    if (MovementUtil.isMoving() && mc.player.isOnGround() && !mc.options.jumpKey.isPressed()) {
                        mc.player.jump();
                    }

                    if (damageBoost.getValue() && mc.player.hurtTime == 1) {
                        MovementUtil.strafe(MovementUtil.getSpeed() * 2);
                    }

                    MovementUtil.strafe(MovementUtil.getSpeed());
                }
            }
        }
    }


    @EventTarget
    public void onPacket(PacketEvent event) {
        // GrimResync handles corrections at client-thread packet application.
        if (mode.is("GrimResync")) return;
        if (!syncMode()) return;
        if (mc.player == null || mc.world == null) return;
        if (event.getType() == PacketEvent.Type.Send) {
            if (mode.is("Modern MMC") && !event.isCancelled() && event.getPacket() instanceof PlayerMoveC2SPacket) {
                PacketUtil.sendPacket(new PlayerInputC2SPacket(
                        new PlayerInput(false, false, false, false, true, true, false)));
            }
            return;
        }
        if (event.isCancelled()) return;
        if (mode.is("Rewound") && event.getPacket() instanceof EntityVelocityUpdateS2CPacket velocity
                && velocity.getEntityId() == mc.player.getId()) {
            var player = mc.player;
            var world = mc.world;
            mc.execute(() -> {
                if (isRewoundActive() && mc.player == player && mc.world == world)
                    rewound.damaged();
            });
        }
        if (mode.is("OldNCP") && event.getPacket() instanceof PlayerPositionLookS2CPacket) {
            var player = mc.player;
            var world = mc.world;
            mc.execute(() -> {
                if (isNativeBehaviorActive() && !shouldPause() && mode.is("OldNCP") && mc.player == player && mc.world == world)
                    oldNcp.setback();
            });
            return;
        }
        if (mode.is("Rewound") && event.getPacket() instanceof PlayerPositionLookS2CPacket) {
            if (rewoundDisablerAfterFlag.getValue().longValue() <= 0L) {
                return;
            }
            var player = mc.player;
            var world = mc.world;
            Runnable handleFlag = () -> {
                if (isRewoundActive() && mc.player == player && mc.world == world) {
                    long disableMs = rewoundDisablerAfterFlag.getValue().longValue();
                    if (rewoundFlagDisable.onFlag(monotonicMillis(), disableMs)) {
                        triggerRewoundFlagDisable();
                    }
                }
            };
            if (mc.isOnThread()) {
                handleFlag.run();
            } else {
                mc.execute(handleFlag);
            }
            return;
        }
        if (!(event.getPacket() instanceof PlayerPositionLookS2CPacket) || event.isCancelled()) return;
        // This correction is the handshake that starts Flag Boost's acceleration cycle.
        if (mode.is("Flag Boost") && flagBoostTicks == 3) {
            flagBoostTicks = 4;
            return;
        }
        if (lagBackCheck.getValue()) {
            Util.log("Lag detected!");
            toggle();
        }
    }

    @EventTarget
    @EventPriority(100)
    public void onMove(MoveEvent event) {
        if (event.getType() != MovementType.SELF || mc.player == null || mc.world == null) return;
        if (!syncMode()) return;
        if (mode.is("OldNCP")) {
            if (isSpeedTowering()) {
                TimerSpeedUtil.clearTemporaryOverride(this);
                return;
            }
            boolean timerAllowed = oldNcp.move(event);
            if (timerAllowed && oldNcpTimer.getValue()) TimerSpeedUtil.setTemporaryOverride(this, 1.2F);
            else TimerSpeedUtil.clearTemporaryOverride(this);
        }
    }

    @EventTarget
    @EventPriority(1)
    public void onRewoundMove(MoveEvent event) {
        if (!mode.is("Rewound") || event.getType() != MovementType.SELF || mc.player == null || mc.world == null
                || !syncMode()) return;
        if (event.isCancelled() || instance.getRewoundTracker().strafeCancelled() || isFlyActive()) {
            rewound.reset();
            TimerSpeedUtil.clearTemporaryOverride(this);
            return;
        }
        boolean restricted = mc.player.isTouchingWater() || mc.player.isInLava()
                || mc.player.isClimbing() || mc.player.isSpectator() || isInCobweb() || isSpeedTowering();
        rewound.move(event, restricted, isRewoundLowHopActive(), rewoundCollisionPrediction.getValue(),
                rewoundDamageBoost.getValue(), rewoundDisabler.getValue() ? rewoundDisablerSpeed.getValue() : 0.0);
        float timer = rewoundTimer.getValue();
        if (timer == 1.0F || restricted || !MovementUtil.isMoving() || mc.player.age < 7) {
            TimerSpeedUtil.clearTemporaryOverride(this);
        } else {
            TimerSpeedUtil.setTemporaryOverride(this, timer);
        }
    }

    private boolean isRewoundLowHopActive() {
        return rewoundLowHop.getValue() && !KeyUtil.isPressed(rewoundLowHopDisableKey.getValue(),
                key -> InputUtil.isKeyPressed(mc.getWindow(), key),
                button -> GLFW.glfwGetMouseButton(mc.getWindow().getHandle(), button) == GLFW.GLFW_PRESS);
    }

    private boolean isRewoundActive() {
        return isNativeBehaviorActive() && mode.is("Rewound") && !isFlyActive() && !shouldPauseForScaffold();
    }

    public boolean disableRewoundBobbing() {
        return isRewoundActive() && rewoundDisableBobbing.getValue() && isRewoundLowHopActive();
    }

    private void updateAddedModes() {
        boolean moving = MovementUtil.isMoving();
        switch (mode.getValue()) {
            case "Vanilla" -> {
                if (vanillaAutoBHop.getValue() && mc.player.isOnGround() && moving) mc.player.jump();
                referenceStrafe(vanillaSpeed.getValue());
            }
            case "Smooth Vanilla" -> {
                if (!mc.player.isOnGround() && moving) {
                    MovementUtil.addSpeed(vanillaSpeed.getValue() / 4.0,
                            (float) Math.toDegrees(MovementUtil.getDirection()));
                }
            }
            case "Hypixel NCP Hop" -> updateHypixelHop();
            case "Boost" -> {
                if (mc.player.isTouchingWater()) return;
                if (!moving) {
                    boostSpeed = 0;
                } else if (mc.player.isOnGround()) {
                    referenceStrafe(Math.max(0.24f, boostSpeed));
                    mc.player.jump();
                    if (!mc.player.horizontalCollision) boostSpeed = Math.min(boostSpeed + 0.1f, 1f);
                } else {
                    referenceStrafe(Math.max(0.24f, MovementUtil.getSpeed()));
                }
            }
            case "Flag Boost" -> {
                if (flagBoostTicks >= 7 && flagBoostTicks != 9 && flagBoostTicks != 10 && flagBoostTicks < 12) {
                    stopHorizontal();
                    flagBoostTicks++;
                }
            }
            case "NCP" -> {
                if (mc.player.isTouchingWater() || !moving) return;
                if (mc.player.isOnGround()) {
                    mc.player.jump();
                    referenceStrafe(Math.max(0.47f + speedEffectLevel() * 0.1, baseMoveSpeed(0.2873)));
                } else {
                    referenceStrafe(Math.max(0.24f, MovementUtil.getSpeed()));
                }
            }
            case "Verus" -> {
                boolean speedEffect = mc.player.hasStatusEffect(StatusEffects.SPEED);
                if (mc.player.isOnGround()) {
                    if (moving) mc.player.jump();
                    referenceStrafe(speedEffect ? 0.53f : 0.48f);
                } else {
                    referenceStrafe(speedEffect ? 0.38f : 0.33f);
                }
            }
            case "Miniblox" -> {
                if (mc.player.isOnGround()) {
                    referenceStrafe(0.36f);
                    if (moving) mc.player.jump();
                } else {
                    switch (airTicks) {
                        case 3 -> setVerticalSpeed(-0.2);
                        case 5 -> {
                            referenceStrafe(0.7f);
                            setVerticalSpeed(0.3);
                        }
                        case 10 -> {
                            referenceStrafe(0.8f);
                            setVerticalSpeed(0.2);
                        }
                        case 18 -> {
                            referenceStrafe(0.6f);
                            setVerticalSpeed(0.2);
                        }
                        default -> referenceStrafe(0.3f);
                    }
                }
            }
        }
    }

    private void updateHypixelHop() {
        if (mc.player.isTouchingWater() || mc.player.isSpectator() || isScaffoldActive()) return;

        // Port the standalone branch: this project has no Hypixel motion-disabler state.
        if (mc.player.isOnGround()) {
            if (MovementUtil.isMoving()) mc.player.jump();
            referenceStrafe(speedAdjustedStrafe(0.481f, 0.036f, 0.12f));
        } else {
            var below = mc.world.getBlockState(mc.player.getBlockPos().down());
            if (below.isAir() || below.getBlock() instanceof SlabBlock || below.getBlock() instanceof StairsBlock) return;
            switch (airTicks) {
                case 1 -> referenceStrafe(baseMoveSpeed(0.2873));
                case 10 -> {
                    if (mc.player.hurtTime == 0) {
                        setVerticalSpeed(-0.28);
                        referenceStrafe(speedAdjustedStrafe(0.305f, 0.036f, 0.044f));
                    }
                }
                case 11 -> referenceStrafe(baseMoveSpeed(0.2713));
                case 12 -> stopHorizontal();
            }
        }
    }

    private void handleFlagBoostMotion(MotionEvent event) {
        if (flagBoostTicks >= 12) {
            flagBoostTicks = 0;
            return;
        }
        if (flagBoostTicks < 3) flagBoostTicks++;
        switch (flagBoostTicks) {
            case 3 -> event.setY(event.getY() - (mc.player.isOnGround() ? 1 : 3));
            case 4, 6 -> flagBoostTicks++;
            case 5 -> {
                event.setCancelled();
                referenceStrafe(vanillaSpeed.getValue());
                flagBoostTicks++;
            }
            case 9, 10 -> {
                referenceStrafe(vanillaSpeed.getValue());
                flagBoostTicks++;
            }
        }
    }

    private boolean usesAutoHop() {
        return switch (mode.getValue()) {
            case "Vanilla" -> vanillaAutoBHop.getValue();
            case "Hypixel NCP Hop" -> !mc.player.isTouchingWater() && !mc.player.isSpectator() && !isScaffoldActive();
            case "Boost", "NCP" -> !mc.player.isTouchingWater();
            case "Modern MMC", "Verus", "Miniblox" -> true;
            default -> false;
        };
    }

    private boolean isScaffoldActive() {
        Scaffold scaffold = getModule(Scaffold.class);
        ScaffoldX scaffoldX = getModule(ScaffoldX.class);
        return (scaffold != null && scaffold.isEnabled()) || (scaffoldX != null && scaffoldX.isEnabled());
    }

    private int speedEffectLevel() {
        var effect = mc.player.getStatusEffect(StatusEffects.SPEED);
        return effect == null ? 0 : effect.getAmplifier() + 1;
    }

    private double baseMoveSpeed(double base) {
        return base * (1.0 + 0.2 * speedEffectLevel());
    }

    private float speedAdjustedStrafe(float base, float firstLevelBonus, float higherLevelBonus) {
        int level = speedEffectLevel();
        return base + (level == 0 ? 0 : level == 1 ? firstLevelBonus : higherLevelBonus);
    }

    private void setVerticalSpeed(double speed) {
        mc.player.setVelocity(mc.player.getVelocity().x, speed, mc.player.getVelocity().z);
    }

    private void stopHorizontal() {
        if (mc.player != null) mc.player.setVelocity(0, mc.player.getVelocity().y, 0);
    }

    private void referenceStrafe(double speed) {
        // Krs strafe stops horizontal motion without input; the shared utility here does not.
        if (MovementUtil.isMoving()) MovementUtil.strafe(speed);
        else stopHorizontal();
    }

    private void resetAddedModes() {
        stopGrimResync();
        resetHypixelPrediction();
        oldNcp.reset();
        rewound.reset();
        resetSmoothPrediction();
        airTicks = 0;
        flagBoostTicks = 0;
        boostSpeed = 0;
    }

    private void stopMode(String previousMode) {
        if (previousMode == null) return;
        switch (previousMode) {
            case "Vanilla", "Flag Boost", "NCP", "Verus", "Boost", "Miniblox", "OldNCP", "Rewound" -> stopHorizontal();
        }
    }

    private boolean isSpeedTowering() {
        return isScaffoldActive() && mc.options.jumpKey.isPressed();
    }

    private boolean isFlyActive() {
        Fly fly = getModule(Fly.class);
        return (fly != null && fly.isEnabled())
                || (mc.player != null && mc.player.getAbilities().flying);
    }

    private boolean shouldPauseForScaffold() {
        Scaffold scaffold = getModule(Scaffold.class);
        return scaffold != null && scaffold.shouldPauseSpeed();
    }

    private boolean shouldPause() {
        return (disableWhileFlying.getValue() && isFlyActive()) || shouldPauseForScaffold();
    }

    private boolean syncMode() {
        String nextMode = shouldPause() ? null : mode.getValue();
        if (activeMode == null) {
            activeMode = nextMode;
            return activeMode != null;
        }
        if (activeMode.equals(nextMode)) return true;
        // Preserve the player's velocity when suspending Speed.
        if (nextMode != null) stopMode(activeMode);
        resetAddedModes();
        if (usesSharedTimer()) resetPredictionTimer();
        rotated = false;
        lastPredictionMode = null;
        activeMode = nextMode;
        return activeMode != null;
    }

    public boolean isPredictionRotationActive() {
        return isNativeBehaviorActive() && isPredictionMode() && rotated && !shouldPause();
    }

    public float getPredictionRotationYaw() {
        return rotationYaw;
    }

    private float getYawOffsetFromKeys() {
        if (mc.options.forwardKey.isPressed() && mc.options.leftKey.isPressed()) return 45.0F;
        if (mc.options.forwardKey.isPressed() && mc.options.rightKey.isPressed()) return -45.0F;
        if (mc.options.backKey.isPressed() && mc.options.leftKey.isPressed()) return 135.0F;
        if (mc.options.backKey.isPressed() && mc.options.rightKey.isPressed()) return -135.0F;
        if (mc.options.backKey.isPressed()) return 180.0F;
        if (mc.options.leftKey.isPressed()) return 90.0F;
        if (mc.options.rightKey.isPressed()) return -90.0F;
        return 0.0F;
    }

    private boolean canBoost() {
        if (mc.player == null || mc.world == null) return false;

        ScaffoldX scaffoldX = getModule(ScaffoldX.class);
        Scaffold scaffold = getModule(Scaffold.class);
        return !scaffoldX.isEnabled()
                && !scaffold.isEnabled()
                && MovementUtil.isForwardPressed()
                && mc.player.getHungerManager().getFoodLevel() > 6
                && !mc.player.isSneaking()
                && !mc.player.isTouchingWater()
                && !mc.player.isInLava()
                && !isInCobweb();
    }

    private boolean isPredictionMode() {
        return mode.is("Prediction") || mode.is("Prediction2");
    }

    private boolean isKillAuraEnabled() {
        return getModule(Aura.class).isEnabled();
    }

    private boolean isDiggingTargetBlock() {
        if (mc.crosshairTarget == null || mc.crosshairTarget.getType() != HitResult.Type.BLOCK) {
            return false;
        }
        return mc.options.attackKey.isPressed()
                || (mc.interactionManager != null && mc.interactionManager.isBreakingBlock());
    }

    private boolean isInCobweb() {
        Box box = mc.player.getBoundingBox();
        int minX = MathHelper.floor(box.minX);
        int maxX = MathHelper.floor(box.maxX + 1.0);
        int minY = MathHelper.floor(box.minY);
        int maxY = MathHelper.floor(box.maxY + 1.0);
        int minZ = MathHelper.floor(box.minZ);
        int maxZ = MathHelper.floor(box.maxZ + 1.0);

        for (int x = minX; x < maxX; x++) {
            for (int y = minY; y < maxY; y++) {
                for (int z = minZ; z < maxZ; z++) {
                    if (mc.world.getBlockState(new BlockPos(x, y, z)).isOf(Blocks.COBWEB)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean usesSharedTimer() {
        return !"Rewound".equals(activeMode) && !"SmoothPrediction".equals(activeMode);
    }

    private void resetPredictionTimer() {
        finished = false;
        TimerSpeedUtil.reset();
        ticks = 0;
        prediction2Timer.reset();
    }

    private void triggerRewoundFlagDisable() {
        registerRewoundFlagWatchers();
        rewoundFlagAutoToggling = true;
        try {
            setEnabled(false);
        } finally {
            rewoundFlagAutoToggling = false;
        }
        if (isEnabled()) {
            cancelRewoundFlagRestart();
        }
    }

    private void onRewoundFlagRestartTick(TickEvent event) {
        if (!rewoundFlagDisable.isWaitingReEnable()) {
            unregisterRewoundFlagWatchers();
            return;
        }
        long disableMs = rewoundDisablerAfterFlag.getValue().longValue();
        if (isEnabled() || getScriptMode() != null || !mode.is("Rewound")
                || disableMs <= 0L
                || mc.player == null || mc.world == null || !mc.player.isAlive()) {
            cancelRewoundFlagRestart();
            return;
        }
        if (mc.isPaused()) return;
        if (!rewoundFlagDisable.shouldReEnable(monotonicMillis(), disableMs)) {
            return;
        }
        unregisterRewoundFlagWatchers();
        rewoundFlagAutoToggling = true;
        try {
            setEnabled(true);
        } finally {
            rewoundFlagAutoToggling = false;
        }
    }

    private void registerRewoundFlagWatchers() {
        unregisterRewoundFlagWatchers();
        if (instance == null || instance.getEventManager() == null) return;
        rewoundFlagTickRegistration = instance.getEventManager().subscribe(
                rewoundFlagRestartOwner, TickEvent.class, 0, this::onRewoundFlagRestartTick);
        rewoundFlagWorldRegistration = instance.getEventManager().subscribe(
                rewoundFlagRestartOwner, WorldEvent.class, 0, ignored -> cancelRewoundFlagRestart());
    }

    private void unregisterRewoundFlagWatchers() {
        if (rewoundFlagTickRegistration != null) {
            rewoundFlagTickRegistration.close();
            rewoundFlagTickRegistration = null;
        }
        if (rewoundFlagWorldRegistration != null) {
            rewoundFlagWorldRegistration.close();
            rewoundFlagWorldRegistration = null;
        }
    }

    private void cancelRewoundFlagRestart() {
        unregisterRewoundFlagWatchers();
        rewoundFlagDisable.reset();
    }

    private static long monotonicMillis() {
        return System.nanoTime() / 1_000_000L;
    }
}
