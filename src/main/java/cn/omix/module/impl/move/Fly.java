package cn.omix.module.impl.move;

import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.LivingUpdateEvent;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.MoveEvent;
import cn.omix.event.impl.MoveInputEvent;
import cn.omix.event.impl.MoveMathEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.Render2DEvent;
import cn.omix.event.impl.TickEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.combat.TPAura;
import cn.omix.module.impl.combat.TargetStrafe;
import cn.omix.module.impl.exploits.Disabler;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.script.api.Registration;
import cn.omix.util.misc.TimerSpeedUtil;
import cn.omix.util.network.PacketUtil;
import cn.omix.util.player.MovementUtil;
import cn.omix.util.player.fly.GrimFlyState;
import cn.omix.util.player.fly.SentinelAFlyCycleState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EntityPosition;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.s2c.common.CommonPingS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ThreadLocalRandom;

public final class Fly extends Module {
    public final ModeValue mode = new ModeValue("Mode", "Vanilla", "Vanilla", "SentinelA", "SentinelC", "Grim", "Resync", "NCP", "NCPSetback", "Rewound");
    private final NumberValue horizontalSpeed = new NumberValue("Horizontal Speed", 3.5F, .1F, 10, .1F, () -> mode.is("Vanilla") || mode.is("SentinelA") || mode.is("SentinelC"));
    private final NumberValue verticalSpeed = new NumberValue("Vertical Speed", .7F, .1F, 5, .1F, () -> mode.is("Vanilla") || mode.is("SentinelA") || mode.is("SentinelC"));
    private final NumberValue sentinelAMaxFlyTime = new NumberValue("Max Fly Time", 5000F, 0F, 20000F, 100F, () -> mode.is("SentinelA"));
    private final NumberValue sentinelARestartDelay = new NumberValue("Restart Delay", 200F, 0F, 5000F, 50F,
            () -> mode.is("SentinelA") && sentinelAMaxFlyTime.getValue() > 0F);
    private final ModeValue grimMode = new ModeValue("Grim Mode", "Flat", () -> mode.is("Grim"), "Flat", "Free", "Always");
    private final BoolValue velocityHud = new BoolValue("Velocity HUD", true, () -> mode.is("Grim"));
    private final BoolValue selectMaxVelocity = new BoolValue("Select Max Velocity", false,
            () -> mode.is("Grim") && grimMode.is("Free"));
    final NumberValue resyncSpeed = new NumberValue("Resync Speed", 20F, 4F, 80F, 1F, () -> mode.is("Resync"));
    final BoolValue resyncHover = new BoolValue("Resync Hover", true, () -> mode.is("Resync"));
    final BoolValue resyncHoverBoost = new BoolValue("Resync Hover Boost", true,
            () -> mode.is("Resync") && resyncHover.getValue());
    final BoolValue resyncAutoJump = new BoolValue("Resync Auto Jump", true, () -> mode.is("Resync"));
    private final BoolValue ncpWaitUntilDamage = new BoolValue("Wait Until Damage", false, () -> mode.is("NCP"));
    private final NumberValue ncpSpeed = new NumberValue("NCP Speed", 4.2F, 3.5F, 5.5F, .1F, () -> mode.is("NCP"));
    private final NumberValue ncpDecay = new NumberValue("NCP Decay", 159F, 159F, 600F, 1F, () -> mode.is("NCP"));
    private final NumberValue ncpBoostTimer = new NumberValue("NCP Boost Timer", 2F, 1F, 3.5F, .1F, () -> mode.is("NCP"));
    private final NumberValue ncpBoostTicks = new NumberValue("NCP Boost Ticks", 15F, 1F, 40F, 1F, () -> mode.is("NCP"));
    private final BoolValue ncpTimer = new BoolValue("NCP Timer", false, () -> mode.is("NCP"));
    private final NumberValue setbackSpeed = new NumberValue("NCPSetback Speed", 1F, .1F, 5F, .1F, () -> mode.is("NCPSetback"));
    private final NumberValue setbackDuration = new NumberValue("NCPSetback Duration", 3000F, 500F, 10000F, 100F, () -> mode.is("NCPSetback"));
    private final NumberValue setbackTimer = new NumberValue("NCPSetback Timer", 2F, 1F, 5F, .1F, () -> mode.is("NCPSetback"));
    final NumberValue rewoundSpeed = new NumberValue("Rewound Speed", 1F, .5F, 5F, .05F, () -> mode.is("Rewound"));
    final ModeValue rewoundDamage = new ModeValue("Rewound Damage", "Normal", () -> mode.is("Rewound"), "Normal", "Wait", "None");
    final BoolValue rewoundTimer = new BoolValue("Rewound Timer", true, () -> mode.is("Rewound"));
    final NumberValue rewoundTimerSpeed = new NumberValue("Rewound Timer Speed", 2F, .5F, 10F, .05F,
            () -> mode.is("Rewound") && rewoundTimer.getValue());
    final NumberValue rewoundTimerDuration = new NumberValue("Rewound Timer Duration", 500F, 5F, 2000F, 5F,
            () -> mode.is("Rewound") && rewoundTimer.getValue());
    final BoolValue rewoundDrop = new BoolValue("Rewound Drop", true, () -> mode.is("Rewound"));
    final NumberValue rewoundDropSpeed = new NumberValue("Rewound Drop Speed", 4F, .5F, 10F, .1F,
            () -> mode.is("Rewound") && rewoundDrop.getValue());
    final BoolValue rewoundDisabler = new BoolValue("Rewound Disabler", true, () -> mode.is("Rewound"));
    final BoolValue rewoundPearl = new BoolValue("Rewound Ender Pearl", true,
            () -> mode.is("Rewound") && rewoundDisabler.getValue());
    final BoolValue rewoundFireball = new BoolValue("Rewound Fireball", true,
            () -> mode.is("Rewound") && rewoundDisabler.getValue());
    final BoolValue rewoundPacket = new BoolValue("Rewound Packet", true,
            () -> mode.is("Rewound") && rewoundDisabler.getValue());
    final NumberValue rewoundHorizontal = new NumberValue("Rewound Horizontal Speed", 4F, .5F, 10F, .1F,
            () -> mode.is("Rewound") && rewoundDisabler.getValue());
    final NumberValue rewoundVertical = new NumberValue("Rewound Vertical Speed", 2F, .5F, 10F, .1F,
            () -> mode.is("Rewound") && rewoundDisabler.getValue());
    final BoolValue rewoundProgress = new BoolValue("Rewound Progress", true,
            () -> mode.is("Rewound") && rewoundDisabler.getValue());
    final ModeValue rewoundBobbing = new ModeValue("Rewound Bobbing", "None", () -> mode.is("Rewound"),
            "None", "Normal only", "Always");
    private RewoundFlightMode rewound;
    private ResyncFlightMode resync;
    private final GrimFlyState grim = new GrimFlyState();
    private final SentinelAFlyCycleState sentinelACycle = new SentinelAFlyCycleState();
    private final Object sentinelARestartOwner = new Object();
    private Registration sentinelATickRegistration;
    private Registration sentinelAWorldRegistration;
    private boolean sentinelAAutoToggling;
    private final Queue<CommonPingS2CPacket> grimPackets = new ArrayDeque<>();
    private ClientPlayNetworkHandler grimConnection;
    private ClientWorld grimWorld;
    private ClientPlayerEntity grimPlayer;
    private int tick;
    private int sentinelCCooldown;
    private enum SetbackStage { JUMP, FREEZE, FLY }
    private volatile SetbackStage setbackStage = SetbackStage.JUMP;
    private int setbackAirTicks;
    private long setbackFlightStart;
    private int ncpPhase;
    private int ncpBoostTick = Integer.MAX_VALUE;
    private double ncpMoveSpeed;
    private Double ncpMotionY;
    private volatile boolean ncpDamageReceived;
    private volatile boolean ncpCorrection;

    public Fly() {
        super("Fly", Category.Move);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (isNativeBehaviorActive() && resync != null) resync.onPlayerPostTick();
        });
        mode.onChange((previous, current) -> {
            cancelSentinelARestart();
            if (!isNativeBehaviorActive()) return;
            stopFlightMode();
            resetGrim(true);
            if (mc.player != null && (previous.equalsIgnoreCase("NCP") || previous.equalsIgnoreCase("NCPSetback"))) {
                Vec3d velocity = mc.player.getVelocity();
                mc.player.setVelocity(0.0, velocity.y, 0.0);
            }
            resetNcp();
            startFlightMode();
        });
        grimMode.onChange((previous, current) -> {
            if (isNativeBehaviorActive() && mode.is("Grim")) resetGrim(true);
        });
    }

    @Override
    public void onEnable() {
        tick = 0;
        sentinelCCooldown = 0;
        if (!sentinelAAutoToggling) {
            cancelSentinelARestart();
        } else {
            sentinelACycle.reset();
        }
        resetGrim(false);
        resetNcp();
        startFlightMode();
    }

    @Override
    public void onDisable() {
        if (!sentinelAAutoToggling) {
            cancelSentinelARestart();
        }
        resetGrim(true);
        resetNcp();
        instance.getPacketManager().getBlink().dispatch(this);
        if (rewound != null || resync != null) {
            if (resync != null && mc.player != null) mc.player.getAbilities().flying = false;
            stopFlightMode();
            return;
        }
        if (mc.player != null && (mode.is("NCP") || mode.is("NCPSetback"))) {
            Vec3d velocity = mc.player.getVelocity();
            mc.player.setVelocity(0.0, velocity.y, 0.0);
        } else {
            MovementUtil.stop();
        }
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (resync != null) resync.onPlayerUpdate();
    }

    @EventTarget
    public void onMoveMath(MoveMathEvent event) {
        if (resync != null) resync.onMoveMath(event);
    }

    @EventTarget
    public void onMotion(MotionEvent event) {
        if (mc.player == null || (resync == null && check())) return;
        setSuffix(mode.getValue());
        if (resync != null) {
            resync.onMotion(event);
            return;
        }

        if (mode.is("Grim")) {
            if (event.isPre() && grimContext() && grim.onMotion(grimMode.getValue(), selectMaxVelocity.getValue(),
                    mc.player.getY(), mc.player.getVelocity().y,
                    mc.options.jumpKey.isPressed(), mc.options.sneakKey.isPressed())) {
                grimConnection.sendPacket(new ClientCommandC2SPacket(mc.player, ClientCommandC2SPacket.Mode.START_FALL_FLYING));
            }
            return;
        }
        if (mode.is("NCP") || mode.is("NCPSetback") || mode.is("Rewound")) return;

        TPAura tpAura = getModule(TPAura.class);
        if (mode.is("SentinelA") && tpAura != null && tpAura.isBlinkAttackActive()) {
            return;
        }

        TargetStrafe ts = getModule(TargetStrafe.class);
        boolean strafing = ts.isEnabled() && ts.getTarget() != null && (!ts.getSpace().getValue() || mc.options.jumpKey.isPressed());

        double targetY = 0.0;
        if (!strafing) {
            if (mc.options.jumpKey.isPressed()) {
                targetY = verticalSpeed.getValue().doubleValue();
            } else if (mc.options.sneakKey.isPressed()) {
                targetY = -verticalSpeed.getValue().doubleValue();
            }
        }

        switch (mode.getValue()) {
            case "Vanilla" -> {
                if (!strafing) {
                    mc.player.setVelocity(0.0, targetY, 0.0);
                } else {
                    mc.player.setVelocity(mc.player.getVelocity().x, 0.0, mc.player.getVelocity().z);
                }
                MovementUtil.strafe(horizontalSpeed.getValue().doubleValue());
            }

            case "SentinelA" -> {
                if (sentinelACycle.shouldDisableForRestart(monotonicMillis(), sentinelAMaxFlyTime.getValue().longValue())) {
                    triggerSentinelARestart();
                    return;
                }
                if (tick++ % 6 == 0) {
                    instance.getPacketManager().getBlink().start(this);
                    mc.player.setVelocity(strafing ? mc.player.getVelocity().x : 0.0, mc.player.getVelocity().y, strafing ? mc.player.getVelocity().z : 0.0);
                    MovementUtil.strafe(horizontalSpeed.getValue().doubleValue());
                } else if (!MovementUtil.isMoving()) {
                    mc.player.setVelocity(0.0, mc.player.getVelocity().y, 0.0);
                } else {
                    instance.getPacketManager().getBlink().dispatch(this);
                }
                mc.player.setVelocity(mc.player.getVelocity().x, targetY, mc.player.getVelocity().z);
            }
        }
    }

    @EventTarget
    public void onLivingUpdate(LivingUpdateEvent event) {
        if (mc.player != null && mode.is("NCP")) {
            tickNcp();
            return;
        }
        if (mc.player != null && mode.is("NCPSetback")) {
            tickSetback();
            return;
        }
        if (mc.player == null || !mode.is("SentinelC")) return;

        if (sentinelCCooldown > 0) {
            sentinelCCooldown--;
        }

        if (mc.player.isOnGround() || sentinelCCooldown > 0) return;

        double motionY;
        if (mc.options.sneakKey.isPressed()) {
            motionY = -0.4;
        } else if (mc.options.jumpKey.isPressed()) {
            motionY = 0.42;
        } else {
            motionY = 0.2;
        }

        mc.player.setVelocity(mc.player.getVelocity().x, motionY, mc.player.getVelocity().z);
        MovementUtil.strafe(ThreadLocalRandom.current().nextDouble(0.33, 0.34));
        sentinelCCooldown = 6;
    }

    @EventTarget
    public void onMove(MoveEvent event) {
        if (event.getType() == MovementType.SELF && mc.player != null && mode.is("NCP")) {
            if (waitingForNcpDamage()) return;
            double y = ncpMotionY == null ? event.getY() : ncpMotionY;
            if (ncpMotionY != null) {
                Vec3d velocity = mc.player.getVelocity();
                mc.player.setVelocity(velocity.x, y, velocity.z);
                ncpMotionY = null;
            }
            setStrafe(event, Math.max(ncpMoveSpeed, ncpBaseMoveSpeed()));
            event.setY(y);
            return;
        }
        if (event.getType() == MovementType.SELF && mc.player != null && mode.is("NCPSetback")) {
            if (setbackStage == SetbackStage.JUMP) return;
            double speed = setbackSpeed.getValue();
            double y = 0.0;
            if (setbackStage == SetbackStage.FLY) {
                boolean jump = mc.player.input.playerInput.jump();
                boolean sneak = mc.player.input.playerInput.sneak();
                if (jump && !sneak) y = speed;
                else if (sneak && !jump) y = -speed;
                setStrafe(event, speed);
            } else {
                event.setX(0.0);
                event.setZ(0.0);
            }
            event.setY(y);
            mc.player.setVelocity(event.getX(), y, event.getZ());
            return;
        }
        if (mc.player == null || !mode.is("SentinelC")) return;

        if (!MovementUtil.isMoving()) {
            event.setX(0.0);
            event.setZ(0.0);
            return;
        }

        double speed = Math.hypot(event.getX(), event.getZ());
        double direction = MovementUtil.getDirection();
        event.setX(-Math.sin(direction) * speed);
        event.setZ(Math.cos(direction) * speed);
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent event) {
        if (resync != null) resync.onMoveInput(event);
        if (mode.is("NCPSetback") && setbackStage == SetbackStage.JUMP
                && mc.player != null && mc.player.isOnGround()) event.setJumping(true);
    }

    @EventTarget
    public void onPacket(PacketEvent event) {
        if (mc.player == null || event.isCancelled()) return;
        if (mode.is("NCP")) {
            if (event.getType() == PacketEvent.Type.Received) {
                if (event.getPacket() instanceof EntityDamageS2CPacket damage
                        && damage.entityId() == mc.player.getId()) ncpDamageReceived = true;
                else if (event.getPacket() instanceof EntityVelocityUpdateS2CPacket velocity
                        && velocity.getEntityId() == mc.player.getId()) event.setCancelled();
                else if (event.getPacket() instanceof PlayerPositionLookS2CPacket) ncpCorrection = true;
            }
        } else if (mode.is("NCPSetback") && setbackStage == SetbackStage.FREEZE) {
            if (event.getType() == PacketEvent.Type.Received
                    && event.getPacket() instanceof PlayerPositionLookS2CPacket) setbackStage = SetbackStage.FLY;
            else if (event.getType() == PacketEvent.Type.Send
                    && event.getPacket() instanceof PlayerMoveC2SPacket) event.setCancelled();
        }
    }

    private boolean waitingForNcpDamage() {
        return ncpPhase <= 1 && ncpWaitUntilDamage.getValue() && !ncpDamageReceived;
    }

    private void tickNcp() {
        if (ncpCorrection) {
            ncpCorrection = false;
            ncpMoveSpeed = ncpBaseMoveSpeed();
            ncpBoostTick = Integer.MAX_VALUE;
        }
        if (ncpPhase == 0) {
            ncpSelfDamage();
            ncpPhase = 1;
            return;
        }
        if (waitingForNcpDamage()) return;
        if (ncpPhase == 1) {
            ncpMoveSpeed = ncpBaseMoveSpeed(.3);
            ncpPhase = 2;
            return;
        } else if (ncpPhase == 2) {
            ncpMoveSpeed = ncpCurrentSpeed() * 2.149;
            ncpMotionY = .3999;
            ncpPhase = 3;
            return;
        } else if (ncpPhase == 3) {
            ncpMoveSpeed = ncpBaseMoveSpeed() * ncpSpeed.getValue();
            ncpBoostTick = 0;
            ncpPhase = 4;
        } else {
            ncpMoveSpeed = ncpCurrentSpeed() - ncpCurrentSpeed() / ncpDecay.getValue();
            ncpMotionY = 0.0;
            if (!mc.world.getBlockCollisions(mc.player,
                    mc.player.getBoundingBox().offset(0.0, -1.0E-4, 0.0)).iterator().hasNext()) {
                mc.player.setPosition(mc.player.getX(), mc.player.getY() - 1.0E-14, mc.player.getZ());
            }
        }
        float normal = ncpTimer.getValue() ? 1.0766F : 1F;
        float boost = ncpBoostTimer.getValue();
        int ticks = ncpBoostTicks.getValue().intValue();
        float speed = ncpBoostTick < ticks && boost > normal
                ? boost - (boost - normal) * ncpBoostTick / ticks : normal;
        if (ncpBoostTick < Integer.MAX_VALUE) ncpBoostTick++;
        TimerSpeedUtil.setTemporaryOverride(this, speed);
    }

    private void tickSetback() {
        if (setbackStage == SetbackStage.JUMP) {
            setbackAirTicks = mc.player.isOnGround() ? 0 : setbackAirTicks + 1;
            if (setbackAirTicks >= 3) setbackStage = SetbackStage.FREEZE;
        } else if (setbackStage == SetbackStage.FLY) {
            if (setbackFlightStart == 0L) setbackFlightStart = System.currentTimeMillis();
            if (System.currentTimeMillis() - setbackFlightStart >= setbackDuration.getValue().longValue()) {
                setEnabled(false);
            } else {
                TimerSpeedUtil.setTemporaryOverride(this, setbackTimer.getValue());
            }
        }
    }

    private double ncpCurrentSpeed() {
        return mc.player.horizontalCollision || !MovementUtil.isMoving() ? ncpBaseMoveSpeed() : ncpMoveSpeed;
    }

    private double ncpBaseMoveSpeed() { return ncpBaseMoveSpeed(.2873); }

    private double ncpBaseMoveSpeed(double base) {
        var speed = mc.player.getStatusEffect(StatusEffects.SPEED);
        var slowness = mc.player.getStatusEffect(StatusEffects.SLOWNESS);
        int speedLevel = speed == null ? 0 : speed.getAmplifier() + 1;
        int slownessLevel = slowness == null ? 0 : slowness.getAmplifier() + 1;
        return base * (1.0 + .2 * speedLevel) / (1.0 + .2 * slownessLevel);
    }

    private void ncpSelfDamage() {
        double offset = .425;
        int iterations = (int) Math.ceil(3.0 / offset);
        Vec3d pos = new Vec3d(mc.player.getX(), mc.player.getY(), mc.player.getZ());
        for (int i = 0; i <= iterations; i++) {
            PacketUtil.sendPacketNoEvent(new PlayerMoveC2SPacket.PositionAndOnGround(
                    pos.add(0.0, offset, 0.0), false, mc.player.horizontalCollision));
            PacketUtil.sendPacketNoEvent(new PlayerMoveC2SPacket.PositionAndOnGround(
                    pos, i == iterations, mc.player.horizontalCollision));
        }
    }

    private void setStrafe(MoveEvent event, double speed) {
        if (!MovementUtil.isMoving()) {
            event.setX(0.0);
            event.setZ(0.0);
            return;
        }
        double direction = MovementUtil.getDirection();
        event.setX(-Math.sin(direction) * speed);
        event.setZ(Math.cos(direction) * speed);
    }

    private void resetNcp() {
        TimerSpeedUtil.clearTemporaryOverride(this);
        ncpPhase = 0;
        ncpBoostTick = Integer.MAX_VALUE;
        ncpMoveSpeed = 0.0;
        ncpMotionY = null;
        ncpDamageReceived = false;
        ncpCorrection = false;
        setbackStage = SetbackStage.JUMP;
        setbackAirTicks = 0;
        setbackFlightStart = 0L;
    }

    private boolean check() {
        return getModule(Disabler.class).isWaiting();
    }

    /** Called at client-thread packet application, after cancelled receives have been filtered. */
    public static Fly activeGrim() {
        if (instance == null || instance.getModuleManager() == null) return null;
        Fly fly = instance.getModuleManager().getModule(Fly.class);
        return fly != null && fly.isNativeBehaviorActive() && fly.mode.is("Grim") ? fly : null;
    }

    public boolean receiveGrimPacket(Packet<?> packet) {
        if (!grimContext()) return false;
        if (packet instanceof CommonPingS2CPacket ping) {
            grimPackets.add(ping);
            return true;
        }
        if (packet instanceof PlayerPositionLookS2CPacket correction) {
            if (grimMode.is("Free")) {
                double y = EntityPosition.apply(EntityPosition.fromEntity(mc.player), correction.change(),
                        correction.relatives()).position().y;
                grim.captureCorrectionHeight(y);
            }
            releaseGrimPackets();
        }
        return false;
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        cancelSentinelARestart();
        resetGrim(false);
        resetNcp();
        if (resync != null) resync.reset();
        if (rewound != null) setEnabled(false);
    }

    private void startFlightMode() {
        if (!mode.is("Rewound") && !mode.is("Resync")) return;
        // A live switch from SentinelA must release its hold before the new mode starts.
        if (instance.getPacketManager() != null) instance.getPacketManager().getBlink().dispatch(this);
        if (mode.is("Resync")) {
            resync = new ResyncFlightMode(this);
            return;
        }
        rewound = new RewoundFlightMode(this);
        instance.getEventManager().register(rewound);
        rewound.start();
    }

    private void stopFlightMode() {
        if (resync != null) {
            ResyncFlightMode previous = resync;
            resync = null;
            previous.stop();
        }
        if (rewound != null) {
            instance.getEventManager().unregister(rewound);
            rewound.stop();
            rewound = null;
        }
    }

    ResyncView resyncView() {
        return resync == null ? null : resync.view();
    }

    public boolean receiveFlightPacket(Packet<?> packet) {
        if (!isNativeBehaviorActive()) return false;
        if (resync != null) return resync.receive(packet);
        if (rewound != null) rewound.receive(packet);
        return mode.is("Grim") && receiveGrimPacket(packet);
    }

    public boolean useRewoundBobbing() {
        return rewound != null && rewound.bobbing();
    }

    public static boolean blocksRewoundInput() {
        if (instance == null || instance.getModuleManager() == null) return false;
        Fly fly = instance.getModuleManager().getModule(Fly.class);
        return fly != null && fly.rewound != null && fly.rewound.blinking();
    }

    private void triggerSentinelARestart() {
        registerSentinelARestartWatchers();
        sentinelAAutoToggling = true;
        try {
            setEnabled(false);
        } finally {
            sentinelAAutoToggling = false;
        }
        if (isEnabled()) {
            cancelSentinelARestart();
        }
    }

    private void onSentinelARestartTick(TickEvent event) {
        if (!sentinelACycle.isWaitingReEnable()) {
            unregisterSentinelARestartWatchers();
            return;
        }
        if (isEnabled() || getScriptMode() != null || !mode.is("SentinelA")
                || sentinelAMaxFlyTime.getValue() <= 0F
                || mc.player == null || mc.world == null || !mc.player.isAlive()) {
            cancelSentinelARestart();
            return;
        }
        if (mc.isPaused()) return;
        if (!sentinelACycle.shouldReEnable(monotonicMillis(), sentinelARestartDelay.getValue().longValue())) {
            return;
        }
        unregisterSentinelARestartWatchers();
        sentinelAAutoToggling = true;
        try {
            setEnabled(true);
        } finally {
            sentinelAAutoToggling = false;
        }
    }

    private void registerSentinelARestartWatchers() {
        unregisterSentinelARestartWatchers();
        if (instance == null || instance.getEventManager() == null) return;
        sentinelATickRegistration = instance.getEventManager().subscribe(
                sentinelARestartOwner, TickEvent.class, 0, this::onSentinelARestartTick);
        sentinelAWorldRegistration = instance.getEventManager().subscribe(
                sentinelARestartOwner, WorldEvent.class, 0, ignored -> cancelSentinelARestart());
    }

    private void unregisterSentinelARestartWatchers() {
        if (sentinelATickRegistration != null) {
            sentinelATickRegistration.close();
            sentinelATickRegistration = null;
        }
        if (sentinelAWorldRegistration != null) {
            sentinelAWorldRegistration.close();
            sentinelAWorldRegistration = null;
        }
    }

    private void cancelSentinelARestart() {
        unregisterSentinelARestartWatchers();
        sentinelACycle.reset();
    }

    private static long monotonicMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    @EventTarget
    public void onRender2D(Render2DEvent event) {
        if (mc.player == null || !mode.is("Grim") || !velocityHud.getValue()) return;
        var velocity = mc.player.getVelocity();
        String text = String.format(Locale.US, "x: %.3f y: %.3f z: %.3f", velocity.x, velocity.y, velocity.z);
        int x = (mc.getWindow().getScaledWidth() - mc.textRenderer.getWidth(text)) / 2;
        int y = mc.getWindow().getScaledHeight() / 2 + 30;
        event.getContext().drawText(mc.textRenderer, text, x, y, 0xFFFFFFFF, true);
    }

    private boolean grimContext() {
        if (grimConnection != mc.getNetworkHandler() || grimWorld != mc.world || grimPlayer != mc.player) {
            grimPackets.clear();
            grim.reset();
            grimConnection = mc.getNetworkHandler();
            grimWorld = mc.world;
            grimPlayer = mc.player;
        }
        return grimConnection != null && grimWorld != null && grimPlayer != null;
    }

    private void releaseGrimPackets() {
        if (!grimContext()) return;
        CommonPingS2CPacket packet;
        while ((packet = grimPackets.poll()) != null) {
            packet.apply(grimConnection);
        }
    }

    private void resetGrim(boolean releasePackets) {
        if (!mc.isOnThread()) {
            mc.execute(() -> resetGrim(releasePackets));
            return;
        }
        if (releasePackets) releaseGrimPackets();
        grimPackets.clear();
        grim.reset();
        grimConnection = null;
        grimWorld = null;
        grimPlayer = null;
    }
}
