package cn.omix.module.impl.combat;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.management.FriendManager;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.move.NoSlowDown;
import cn.omix.module.impl.move.Speed;
import cn.omix.module.impl.player.AntiBot;
import cn.omix.module.impl.player.Teams;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.MultiBoolValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.player.ItemUtil;
import injection.accessor.PlayerListHudAccessor;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.SilverfishEntity;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.IronGolemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

/** NeoRaven AutoBlock2. Its PRE variants also run after movement, after NoSlow. */
public final class AutoBlock extends Module {
    private final ModeValue mode = new ModeValue("Mode", "VANILLA", "VANILLA", "LEGIT", "LAG", "LAG_NEW",
            "LAG_LEGIT", "LEGIT_PRE", "LAG_PRE", "LAG_NEW_PRE", "LAG_LEGIT_PRE", "NONE");
    private final ModeValue apsMode = new ModeValue("APS-mode", "5APS", "3APS", "5APS", "7APS", "10APS", "14APS");
    private final NumberValue smartUnblockChance = new NumberValue("Smart-unblock-chance", 100, 0, 100, 1).withSuffix("%");
    private final BoolValue smartUnblock = new BoolValue("Smart-unblock", false);
    private final NumberValue smartUnblockTicks = new NumberValue("Smart-unblock-ticks", 8, 0, 15, 1).withSuffix("t");
    private final BoolValue manualLeftClick = new BoolValue("Manual-left-click", false);
    private final BoolValue requireRightClick = new BoolValue("Require-right-click", false);
    private final BoolValue requireKillAura = new BoolValue("Require-KillAura", true);
    private final BoolValue allowNoSlow = new BoolValue("Allow-NoSlow", true);
    private final BoolValue onlyUnblockWithoutNoSlow = new BoolValue("Only-unblock-without-NoSlow", true);
    private final BoolValue disableNoSlowInRange = new BoolValue("Disable-NoSlow-in-range", true);
    private final NumberValue noSlowDisableRange = new NumberValue("NoSlow-disable-range", 3.5, 0, 8, 0.01);
    private final BoolValue enableSpeedInRange = new BoolValue("Enable-Speed-in-range", false);
    private final BoolValue visualBlocking = new BoolValue("Visual-blocking", true);
    private final MultiBoolValue targets = new MultiBoolValue("Target settings",
            new BoolValue("Players", true),
            new BoolValue("Mobs", false),
            new BoolValue("Animals", false),
            new BoolValue("Bosses", false),
            new BoolValue("Friends", false),
            new BoolValue("Enemies", true),
            new BoolValue("Teammates", false),
            new BoolValue("Bots", false),
            new BoolValue("Silverfishes", false),
            new BoolValue("Golems", false));
    private final NumberValue fov = new NumberValue("FOV", 360, 1, 360, 1);
    private final NumberValue targetRange = new NumberValue("Target-range", 5, 1, 8, 0.01);

    private boolean fakeBlocking;
    private boolean pressedByUs;
    private boolean speedRequested;
    private long lastTap;
    private int tapTicks;
    private int smartTicks;
    private long lastSmartRoll;

    public AutoBlock() {
        super("AutoBlock", Category.Combat);
    }

    @Override
    public String getSuffix() {
        return mode.getValue() + " " + apsMode.getValue();
    }

    public boolean isFakeBlocking() {
        return isNativeBehaviorActive() && fakeBlocking;
    }

    public boolean isBlocking() {
        return pressedByUs;
    }

    @Override
    public void onEnable() {
        reset();
        // Release Aura's previous key or packet before taking ownership, in either enable order.
        getModule(Aura.class).unBlock();
    }

    @Override
    public void onDisable() {
        reset();
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        reset();
    }

    private void reset() {
        release();
        updateSpeed(false);
        fakeBlocking = false;
        tapTicks = smartTicks = 0;
        lastTap = lastSmartRoll = 0L;
    }

    private void updateSpeed(boolean requested) {
        // Only act on transitions so a manual toggle in range takes precedence.
        if (speedRequested == requested) return;
        speedRequested = requested;
        getModule(Speed.class).setAutoBlockActive(requested);
    }

    @EventTarget
    @EventPriority(20)
    public void onMotion(MotionEvent event) {
        if (!event.isPost()) return;
        LivingEntity target = canStart() ? nearestTarget() : null;
        updateSpeed(target != null && enableSpeedInRange.getValue());
        fakeBlocking = target != null && visualBlocking.getValue();
        if (target == null) {
            release();
            smartTicks = 0;
            lastSmartRoll = 0L;
            return;
        }

        double distanceSq = mc.player.squaredDistanceTo(target);
        boolean noSlow = getModule(NoSlowDown.class).isEnabled();
        double range = noSlowDisableRange.getValue();
        // Both NoSlow exclusions release use while keeping the optional visual pose.
        if (noSlow && (!allowNoSlow.getValue() || disableNoSlowInRange.getValue() && distanceSq <= range * range)) {
            release();
            return;
        }

        long now = System.currentTimeMillis();
        if (smartUnblock.getValue() && (!onlyUnblockWithoutNoSlow.getValue() || !noSlow)) {
            if (smartTicks > 0) {
                smartTicks--;
                release();
                return;
            }
            if (now - lastSmartRoll >= 200L && distanceSq <= 9.0 && Math.random() * 100 < smartUnblockChance.getValue()) {
                lastSmartRoll = now;
                smartTicks = smartUnblockTicks.getValue().intValue();
                release();
                return;
            }
        }

        switch (mode.getValue()) {
            case "VANILLA", "LAG", "LAG_NEW", "LAG_PRE", "LAG_NEW_PRE" -> hold();
            case "LEGIT", "LAG_LEGIT", "LEGIT_PRE", "LAG_LEGIT_PRE" -> tap(now);
            default -> release();
        }
    }

    private void tap(long now) {
        int aps = switch (apsMode.getValue()) {
            case "3APS" -> 3;
            case "5APS" -> 5;
            case "7APS" -> 7;
            case "10APS" -> 10;
            default -> 14;
        };
        if (tapTicks > 0) {
            tapTicks--;
            hold();
        } else if (now - lastTap >= 1000L / aps) {
            lastTap = now;
            tapTicks = 1;
            hold();
        } else {
            release();
        }
    }

    private void hold() {
        KeyBinding use = mc.options.useKey;
        if (pressedByUs || use.isUnbound()) return;
        pressedByUs = true;
        use.setPressed(true);
        KeyBinding.onKeyPressed(KeyBindingHelper.getBoundKeyOf(use));
    }

    private void release() {
        if (!pressedByUs) return;
        pressedByUs = false;
        mc.options.useKey.setPressed(false);
    }

    private boolean canStart() {
        if (mc.player == null || mc.world == null || mc.currentScreen != null || mode.is("NONE")
                || !ItemUtil.isSword(mc.player.getMainHandStack())) return false;
        long window = mc.getWindow().getHandle();
        if (requireRightClick.getValue()
                && GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_RIGHT) != GLFW.GLFW_PRESS) return false;
        if (manualLeftClick.getValue()
                && GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS) return false;
        Aura aura = getModule(Aura.class);
        return !requireKillAura.getValue() || aura.isEnabled() && aura.getTarget() != null;
    }

    // Aura is only a prerequisite. Use our own filters and entity positions for distance.
    private LivingEntity nearestTarget() {
        double range = targetRange.getValue();
        double bestDistance = range * range;
        LivingEntity best = null;
        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof LivingEntity living) || living == mc.player || !living.isAlive()
                    || living.deathTime != 0 || living.isRemoved()) continue;
            double distance = mc.player.squaredDistanceTo(living);
            if (distance > bestDistance || !inFov(living) || !accepted(living)) continue;
            best = living;
            bestDistance = distance;
        }
        return best;
    }

    private boolean inFov(LivingEntity entity) {
        float angle = fov.getValue();
        // 1.8's living entity collision border was 0.1 blocks.
        if (angle >= 360 || entity.getBoundingBox().expand(0.1).contains(mc.player.getEyePos())) return true;
        float yaw = (float) -Math.toDegrees(Math.atan2(entity.getX() - mc.player.getX(), entity.getZ() - mc.player.getZ()));
        return Math.abs(MathHelper.wrapDegrees(mc.player.getYaw() - yaw)) < angle / 2;
    }

    private boolean accepted(LivingEntity entity) {
        if (entity instanceof PlayerEntity player) {
            String name = player.getGameProfile().name();
            if (FriendManager.getFriends().stream().anyMatch(name::equalsIgnoreCase)) return targets.isEnabled("Friends");
            if (instance.getFriendManager().isEnemy(name)) return targets.isEnabled("Enemies");
            if (!targets.isEnabled("Teammates") && sameTeam(player)) return false;
            if (!targets.isEnabled("Bots") && (player.getId() == -170 || getModule(AntiBot.class).isBot(player))) return false;
            return targets.isEnabled("Players");
        }
        if (entity instanceof SilverfishEntity) return targets.isEnabled("Silverfishes");
        if (entity instanceof IronGolemEntity) return targets.isEnabled("Golems");
        if (entity instanceof EnderDragonEntity || entity instanceof WitherEntity) return targets.isEnabled("Bosses");
        if (entity instanceof AnimalEntity) return targets.isEnabled("Animals");
        return entity instanceof HostileEntity && targets.isEnabled("Mobs");
    }

    private boolean sameTeam(PlayerEntity player) {
        Teams teams = getModule(Teams.class);
        if (teams.isEnabled()) return teams.isTeam(player);

        // NeoRaven retains its Hypixel scoreboard-prefix check even when Teams is off.
        var own = mc.player.getScoreboardTeam();
        var other = player.getScoreboardTeam();
        var server = mc.getCurrentServerEntry();
        if (own == null || other == null || server == null || mc.isInSingleplayer()) return false;
        if (!server.address.toLowerCase(Locale.ROOT).endsWith("hypixel.net")) {
            var header = ((PlayerListHudAccessor) mc.inGameHud.getPlayerListHud()).omix$getHeader();
            if (header == null || !header.getString().toLowerCase(Locale.ROOT).contains("hypixel.net")) return false;
        }
        var sidebar = mc.world.getScoreboard().getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (sidebar != null && "THE HYPIXEL PIT".equals(Formatting.strip(sidebar.getDisplayName().getString()))) return false;
        return own.getPrefix().equals(other.getPrefix());
    }
}
