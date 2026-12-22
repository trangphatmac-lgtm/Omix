package cn.omix.module.impl.world;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.*;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.move.LongJump;
import cn.omix.module.impl.world.scaffoldx.ScaffoldSession;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.MultiBoolValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.module.value.impl.RangeValue;
import cn.omix.util.world.ScaffoldMutex;
import net.minecraft.client.option.Perspective;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;

/** OpenOnyx's Scaffold (DelayModule), using the Omix module and rotation lifecycle. */
public final class ScaffoldX extends Module {
    public final ModeValue technique = new ModeValue("Technique", "Normal",
            "Normal", "Expand", "GodBridge", "Breezily", "HypixelKeepY", "HypixelSprint");
    // OpenOnyx hides some settings unconditionally. Keep their defaults accessible in Omix.
    private final BoolValue advanced = new BoolValue("Show advanced", false);
    public final RangeValue delay = new RangeValue("Delay", 0, 0, 0, 40, 1, advanced::getValue);
    public final NumberValue minDistance = new NumberValue("Min distance", 0, 0, .25F, .01F, advanced::getValue);

    public final BoolValue autoBlock = new BoolValue("Auto block", true);
    public final BoolValue alwaysHold = new BoolValue("Always hold block", false, autoBlock::getValue);
    public final NumberValue resetDelay = new NumberValue("Slot reset delay", 5, 0, 40, 1, autoBlock::getValue);
    public final NumberValue reserve = new NumberValue("Do not use below count", 1, 0, 64, 1, autoBlock::getValue);
    public final BoolValue prediction = new BoolValue("Prediction", false, advanced::getValue);
    public final NumberValue backoff = new NumberValue("Bootstrap backoff", .2F, 0, .4F, .01F, () -> advanced.getValue() && prediction.getValue());
    public final NumberValue cutoff = new NumberValue("Prediction cutoff distance", .05F, 0, .3F, .01F, () -> advanced.getValue() && prediction.getValue());
    public final NumberValue warmup = new NumberValue("Warmup placements", 2, 0, 4, 1, () -> advanced.getValue() && prediction.getValue());

    public final ModeValue rotationMode = new ModeValue("Rotation mode", "Stabilized", this::normal,
            "Center", "Random", "Stabilized", "NearestRotation", "EdgePoint");
    public final BoolValue sneak = new BoolValue("Sneak", false, this::normal);
    public final RangeValue blocksToSneak = new RangeValue("Blocks to sneak", 0, 0, 0, 10, 1, this::sneakEnabled);
    public final RangeValue edgeDistance = new RangeValue("Edge distance", .01, .05, .01, 1.3, .01, this::sneakEnabled);
    public final BoolValue sneakGround = new BoolValue("Sneak only on ground", true, this::sneakEnabled);
    public final BoolValue telly = new BoolValue("Telly", false, this::normal);
    public final ModeValue jumpAim = new ModeValue("Jump aim", "Free look", this::tellyEnabled, "Look down", "Free look");
    public final NumberValue straightTicks = new NumberValue("Straight ticks", 0, 0, 5, 1, this::tellyEnabled);
    public final RangeValue jumpDelay = new RangeValue("Jump delay", 0, 0, 0, 10, 1, this::tellyEnabled);
    public final BoolValue down = new BoolValue("Down", false, () -> normal() && advanced.getValue());
    public final BoolValue stabilize = new BoolValue("Stabilize movement", true, this::normal);
    public final NumberValue length = new NumberValue("Length", 4, 1, 10, 1, () -> technique.is("Expand"));
    public final MultiBoolValue godModes = new MultiBoolValue("Modes", this::godBridge,
            new BoolValue("Jump", true), new BoolValue("Sneak", false),
            new BoolValue("Stop input", false), new BoolValue("Backwards", false));
    public final NumberValue forceSneak = new NumberValue("Force sneak below count", 3, 0, 10, 1, this::godBridge);
    public final RangeValue sneakTime = new RangeValue("Sneak time", 1, 1, 1, 10, 1, this::godBridge);
    public final RangeValue breezeEdge = new RangeValue("Breezily edge distance", .45, .5, .25, .5, .01,
            () -> technique.is("Breezily"));

    public final ModeValue style = new ModeValue("Rotation style", "Diagonal", this::keepYAdvanced,
            "Diagonal", "Back", "Normal", "Offset");
    public final NumberValue offset = new NumberValue("Rotation offset", .15F, 0, 1, .01F,
            () -> keepYAdvanced() && style.is("Offset"));
    public final BoolValue aimCheck = new BoolValue("Aim check", true, this::keepYAdvanced);
    public final BoolValue strict = new BoolValue("Strict aim check", true, this::keepYAdvanced);
    public final NumberValue straightBlocks = new NumberValue("Straight jump blocks", 0, 0, 3, 1, this::keepYAdvanced);
    public final NumberValue diagonalBlocks = new NumberValue("Diagonal jump blocks", 0, 0, 3, 1, this::keepYAdvanced);
    public final NumberValue straightDelay = new NumberValue("Straight air delay", 1, 0, 4, 1, this::keepYAdvanced);
    public final NumberValue diagonalDelay = new NumberValue("Diagonal air delay", 1, 0, 4, 1, this::keepYAdvanced);
    public final BoolValue rightClick = new BoolValue("Keep Y on right click", false, this::keepYAdvanced);
    public final NumberValue idleSpeed = new NumberValue("Idle aim speed", 100, 1, 180, 1, this::keepY);

    public final ModeValue sameY = new ModeValue("Same Y", "Off", "Off", "On", "Falling", "Hypixel", "Hypixel2");
    public final BoolValue spaceClimb = new BoolValue("Space climb", false, () -> sameY.is("On"));
    public final ModeValue tower = new ModeValue("Tower", "None", "None", "Watchdog");
    public final ModeValue safeWalk = new ModeValue("Safe walk", "Safe", "None", "Safe", "On edge");
    public final RangeValue walkDistance = new RangeValue("Distance", .1, .15, .05, .5, .01, this::onEdge);
    public final RangeValue walkKeep = new RangeValue("Keep", 1, 2, 1, 20, 1, this::onEdge);
    public final ModeValue walkMode = new ModeValue("On edge mode", "Stop", this::onEdge, "Stop", "Invert", "Center");
    public final RangeValue walkSneak = new RangeValue("On edge sneak", 0, 0, 0, 20, 1, this::onEdge);
    public final BoolValue walkJump = new BoolValue("On edge jump", false, this::onEdge);
    public final ModeValue swing = new ModeValue("Swing", "Do not hide",
            "Do not hide", "Hide for both", "Hide for client", "Hide for server");

    public final ModeValue smoothing = new ModeValue("Angle smooth", "Linear", "Linear", "Acceleration", "Sigmoid");
    public final RangeValue horizontal = new RangeValue("Horizontal turn speed", 180, 180, 0, 180, .01, () -> smoothing.is("Linear"));
    public final RangeValue vertical = new RangeValue("Vertical turn speed", 180, 180, 0, 180, .01, () -> smoothing.is("Linear"));
    public final RangeValue sigmoidHorizontal = new RangeValue("Sigmoid horizontal turn speed", 180, 180, 0, 180, .01, this::sigmoid);
    public final RangeValue sigmoidVertical = new RangeValue("Sigmoid vertical turn speed", 180, 180, 0, 180, .01, this::sigmoid);
    public final NumberValue sharpness = new NumberValue("Slowdown sharpness", 10, 0, 20, .1F, this::sigmoid);
    public final NumberValue halfSpeed = new NumberValue("Half speed distance", .3F, 0, 1, .01F, this::sigmoid);
    public final RangeValue yawAcceleration = new RangeValue("Yaw acceleration", 20, 25, 1, 180, .01, this::accelerated);
    public final RangeValue pitchAcceleration = new RangeValue("Pitch acceleration", 20, 25, 1, 180, .01, this::accelerated);
    public final BoolValue accelerationError = new BoolValue("Acceleration error", true, this::accelerated);
    public final NumberValue yawError = new NumberValue("Yaw error", .1F, .01F, 1, .01F, () -> accelerated() && accelerationError.getValue());
    public final NumberValue pitchError = new NumberValue("Pitch error", .1F, .01F, 1, .01F, () -> accelerated() && accelerationError.getValue());
    public final BoolValue constantError = new BoolValue("Constant error", true, this::accelerated);
    public final NumberValue yawConstant = new NumberValue("Constant yaw error", .1F, .01F, 1, .01F, () -> accelerated() && constantError.getValue());
    public final NumberValue pitchConstant = new NumberValue("Constant pitch error", .1F, .01F, 1, .01F, () -> accelerated() && constantError.getValue());
    public final BoolValue dynamic = new BoolValue("Dynamic acceleration", false, this::accelerated);
    public final NumberValue distanceFactor = new NumberValue("Distance factor", -1.393F, -2, 2, .001F, this::dynamicAcceleration);
    public final RangeValue crossYaw = new RangeValue("Yaw crosshair acceleration", 17, 20, 1, 180, .01, this::dynamicAcceleration);
    public final RangeValue crossPitch = new RangeValue("Pitch crosshair acceleration", 17, 20, 1, 180, .01, this::dynamicAcceleration);
    public final BoolValue deceleration = new BoolValue("Sigmoid deceleration", false, this::accelerated);
    public final NumberValue decelSharpness = new NumberValue("Deceleration slowdown sharpness", 10, 0, 20, .1F,
            () -> accelerated() && deceleration.getValue());
    public final NumberValue decelHalf = new NumberValue("Deceleration half speed distance", .3F, 0, 1, .01F,
            () -> accelerated() && deceleration.getValue());
    public final ModeValue correction = new ModeValue("Movement correction", "Silent", "Off", "Strict", "Silent", "Change look");
    public final NumberValue threshold = new NumberValue("Reset threshold", 2, 1, 180, 1);
    public final NumberValue resetTicks = new NumberValue("Ticks until reset", 5, 1, 30, 1);
    private final BoolValue considerInventory = new BoolValue("Consider inventory", false, advanced::getValue);
    public final NumberValue variance = new NumberValue("Rotation variance", .3F, 0, 3, .05F);

    public final BoolValue sprintControl = new BoolValue("Sprint control", false);
    public final ModeValue sprintMode = new ModeValue("Sprint mode", "Do not change", sprintControl::getValue,
            "Do not change", "Force sprint", "Force no sprint", "Keep Y");
    public final NumberValue jumpChance = new NumberValue("Jump forward chance", 100, 0, 100, 1, this::keepSprint);
    public final NumberValue maxFlick = new NumberValue("Max flick", 75, 0, 180, 1, this::keepSprint);
    public final BoolValue blinkJump = new BoolValue("Blink jump", true, () -> advanced.getValue() && keepSprint());
    public final BoolValue acceleration = new BoolValue("Acceleration", false, advanced::getValue);
    public final NumberValue multiplier = new NumberValue("Speed multiplier", .6F, .1F, 3, .01F, () -> advanced.getValue() && acceleration.getValue());
    public final BoolValue accelerationGround = new BoolValue("Acceleration only on ground", false, () -> advanced.getValue() && acceleration.getValue());
    public final BoolValue strafe = new BoolValue("Strafe", false, advanced::getValue);
    public final NumberValue speed = new NumberValue("Speed", .247F, 0, 5, .001F, () -> advanced.getValue() && strafe.getValue());
    public final BoolValue hypixel = new BoolValue("Hypixel", false, () -> advanced.getValue() && strafe.getValue());
    public final BoolValue strafeGround = new BoolValue("Strafe only on ground", false, () -> advanced.getValue() && strafe.getValue());
    public final BoolValue strafeJump = new BoolValue("Strafe on jump", false, advanced::getValue);
    public final RangeValue straightSpeed = new RangeValue("Straight speed", .48, .49, .1, 1, .01, () -> advanced.getValue() && strafeJump.getValue());
    public final RangeValue diagonalSpeed = new RangeValue("Diagonal speed", .48, .49, .1, 1, .01, () -> advanced.getValue() && strafeJump.getValue());
    public final BoolValue clutch = new BoolValue("Clutch", true, advanced::getValue);
    public final NumberValue clutchSpeed = new NumberValue("Clutch speed", 90, 1, 180, 1, () -> advanced.getValue() && clutch.getValue());
    public final NumberValue clutchDistance = new NumberValue("Clutch distance", .2F, .05F, .6F, .01F, () -> advanced.getValue() && clutch.getValue());
    public final BoolValue onlyStuckInEssential = new BoolValue("Only stuck in essential", false,
            () -> advanced.getValue() && clutch.getValue());
    public final NumberValue clutchEyeTick = new NumberValue("Clutch Eye Tick", 2, 1, 20, 1,
            () -> advanced.getValue() && clutch.getValue());
    public final NumberValue clutchHeightTick = new NumberValue("Clutch Height Tick", 3, 1, 20, 1,
            () -> advanced.getValue() && clutch.getValue());
    public final NumberValue clutchGroundDistance = new NumberValue("Clutch Ground Distance", 3, 1, 20, 1,
            () -> advanced.getValue() && clutch.getValue());
    public final NumberValue clutchStuckTime = new NumberValue("Clutch Stuck Time (s)", 5.0F, .5F, 30.0F, .5F,
            () -> advanced.getValue() && clutch.getValue());
    public final BoolValue edgeSafety = new BoolValue("Edge safety", true);
    private final BoolValue autoF5 = new BoolValue("Auto F5", false);
    private final BoolValue disableOnDeath = new BoolValue("Disable on death", true);

    private ScaffoldSession session;
    private Perspective previousCamera;

    public ScaffoldX() {
        super("ScaffoldX", Category.World);
        technique.onChange((oldMode, newMode) -> {
            setSuffix(newMode);
            endSession(true);
        });
    }

    public boolean normal() { return technique.is("Normal"); }
    public boolean godBridge() { return technique.is("GodBridge"); }
    public boolean keepY() { return technique.is("HypixelKeepY"); }
    public boolean sprintBridge() { return technique.is("HypixelSprint"); }
    public boolean sneakEnabled() { return normal() && sneak.getValue(); }
    public boolean tellyEnabled() { return normal() && telly.getValue(); }
    public boolean onEdge() { return safeWalk.is("On edge"); }
    public boolean keepSprint() { return sprintControl.getValue() && sprintMode.is("Keep Y"); }
    private boolean keepYAdvanced() { return keepY() && advanced.getValue(); }
    private boolean accelerated() { return smoothing.is("Acceleration"); }
    private boolean dynamicAcceleration() { return accelerated() && dynamic.getValue(); }
    private boolean sigmoid() { return smoothing.is("Sigmoid"); }

    @Override
    public void onEnable() {
        ScaffoldMutex.activate(getModule(Scaffold.class));
        setSuffix(technique.getValue());
        updateCamera();
        if (ready()) session = new ScaffoldSession(this);
    }

    @Override
    public void onDisable() {
        reset(true);
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        reset(false);
    }

    private void reset(boolean restoreStuck) {
        endSession(restoreStuck);
        restoreCamera();
    }

    private void endSession(boolean restoreStuck) {
        if (session != null) session.close(restoreStuck);
        session = null;
    }

    private void updateCamera() {
        if (!autoF5.getValue()) {
            restoreCamera();
        } else if (previousCamera == null && mc.options != null && mc.world != null) {
            previousCamera = mc.options.getPerspective();
            mc.options.setPerspective(Perspective.THIRD_PERSON_BACK);
        }
    }

    private void restoreCamera() {
        if (previousCamera != null && mc.options.getPerspective() == Perspective.THIRD_PERSON_BACK) {
            mc.options.setPerspective(previousCamera);
        }
        previousCamera = null;
    }

    private boolean ready() {
        return mc.player != null && mc.world != null && mc.interactionManager != null && mc.player.isAlive();
    }

    private boolean active() {
        if (session == null || !ready() || !session.currentPlayer()) return false;
        if (considerInventory.getValue() && mc.currentScreen instanceof HandledScreen<?>) return false;
        LongJump jump = getModule(LongJump.class);
        return jump == null || !jump.isUsingItemThisTick();
    }

    public boolean isCanRotation() {
        return active() && session.hasRotation();
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (!ready()) {
            if (mc.player != null && mc.player.isDead() && disableOnDeath.getValue()) setEnabled(false);
            else reset(false);
            return;
        }
        updateCamera();
        if (session == null || !session.currentPlayer()) {
            endSession(false);
            session = new ScaffoldSession(this);
        }
        session.tick(active());
    }

    @EventTarget
    public void onRotationRequest(RotationRequestEvent event) {
        if (active()) session.request(event);
    }

    @EventTarget
    public void onRotationApplied(RotationAppliedEvent event) {
        if (active()) session.place();
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent event) {
        if (active()) session.input(event);
    }

    @EventTarget
    @EventPriority(1000)
    public void onJump(JumpEvent event) {
        if (active()) session.jump(event);
    }

    @EventTarget
    public void onTravel(MoveMathEvent event) {
        if (active()) session.travel();
    }

    @EventTarget
    @EventPriority(1000)
    public void onRenderRotation(RenderRotationEvent event) {
        if (sprintBridge() && active()) session.render(event);
    }

    public boolean clipAtLedge() {
        return isNativeBehaviorActive() && active() && safeWalk.is("Safe") && !session.descending();
    }

    public boolean holdingSlot(int serverSlot) {
        return isNativeBehaviorActive() && active() && session.holdingSlot(serverSlot);
    }

    public void applySprint() {
        if (isNativeBehaviorActive() && sprintControl.getValue() && active()) session.sprint();
    }

    @EventTarget
    @EventPriority(0)
    public void onPacket(PacketEvent event) {
        if (session != null && event.getType() == PacketEvent.Type.Send && !event.isCancelled()
                && (event.getPacket() instanceof PlayerInteractBlockC2SPacket
                || event.getPacket() instanceof PlayerInteractItemC2SPacket)) session.stopBlink();
    }

    @EventTarget
    public void onCorrection(PlayerPositionLookEvent event) {
        if (session != null) session.stopBlink();
    }
}
