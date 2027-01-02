package cn.omix.module.impl.combat;

import cn.omix.management.movement.MovementCorrection;
import cn.omix.management.rotation.RotationRequest;
import cn.omix.event.impl.Render3DEvent;
import cn.omix.event.impl.RotationRequestEvent;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.LivingUpdateEvent;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.UpdateEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.management.RotationManager;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.combat.aura.AuraRotation;
import cn.omix.module.impl.move.KeepSprint;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.module.impl.world.Scaffold;
import cn.omix.module.impl.world.BedBreaker;
import cn.omix.module.impl.world.AntiCheat;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.module.value.impl.RangeValue;
import cn.omix.ui.aura.AuraBlueprintScreen;
import cn.omix.util.combat.MeleeDamagePredictor;
import cn.omix.util.combat.MaceSmashTiming;
import cn.omix.util.misc.MathUtil;
import cn.omix.util.misc.TimerUtil;
import cn.omix.util.network.PacketUtil;
import cn.omix.util.player.EntityUtil;
import cn.omix.util.player.RayCastUtil;
import cn.omix.util.player.RotationUtil;
import lombok.Getter;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.item.MaceItem;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Getter
public class Aura extends Module {
    private final AuraRotation blueprint = new AuraRotation();
    private final ModeValue rotationMode = new ModeValue("Rotation Mode", "Simple", "Simple", "Advance")
            .withEditor("Advance", this::openBlueprint);
    private final ModeValue targetMode = new ModeValue("Target Mode", "Single", this::simple, "Single", "Switch");
    private final NumberValue switchDelay = new NumberValue("Switch Delay", 200, 0, 1000, 50, () -> simple() && targetMode.is("Switch"));
    private final ModeValue priority = new ModeValue("Priority", "Distance", this::simple, "Distance", "Health", "Fov", "LivingTime", "Armor", "Smart");
    private final ModeValue attackMode = new ModeValue("Combat Mode", "1.8", "1.8", "1.9+");
    private final RangeValue cps = new RangeValue("CPS", 7, 10, 1, 20, 1, () -> attackMode.is("1.8")).migrateFrom("CPS");
    private final BoolValue noSwing = new BoolValue("No swing", false);
    private final BoolValue keepSwing = new BoolValue("Keep Swing", false, () -> attackMode.is("1.9+"));
    private final BoolValue cooldownBypass = new BoolValue("Cooldown Bypass", false, () -> attackMode.is("1.9+"));
    private final BoolValue onlyRotInEssential = new BoolValue("Only Rot In Essential", false, () -> attackMode.is("1.9+"));
    private final NumberValue aimBeforeAttackTicks = new NumberValue("Aim Before Attack Ticks", 2, 0, 20, 1,
            () -> attackMode.is("1.9+") && onlyRotInEssential.getValue());
    private final NumberValue aimAfterAttackTicks = new NumberValue("Aim After Attack Ticks", 2, 0, 20, 1,
            () -> attackMode.is("1.9+") && onlyRotInEssential.getValue());
    private final BoolValue weaponOnly = new BoolValue("Weapon Only", false);
    private final NumberValue attackRange = new NumberValue("Range", 3, 3, 8, .1);
    private final NumberValue blockRange = new NumberValue("Block Range", 4, 3, 8, .1);
    private final NumberValue wallRange = new NumberValue("Wall Range", 0, 0, 8, .1);
    private final NumberValue rotationRange = new NumberValue("Rotation Range", 4, 3, 8, .1);
    private final ModeValue autoBlockMode = new ModeValue("AutoBlock Mode", "None", "None", "Fake", "Use Item", "Vanilla");
    private final NumberValue rotationSpeed = new NumberValue("Rotation Speed", 180, 0, 180, 5, this::simple);
    private final ModeValue movementFixMode = new ModeValue("MovementFix Mode", "None", this::simple, "None", "Silent", "Strict");
    private final BoolValue rayCast = new BoolValue("Ray Cast", false);
    private final List<LivingEntity> targets = new ArrayList<>();
    private final TimerUtil switchTimer = new TimerUtil();
    private final TimerUtil attackTimer = new TimerUtil();
    private LivingEntity target = null;
    private float[] rotations = null;
    private int lastAuraAttackTick = -1;

    private boolean renderBlock = false;
    private boolean blocking = false;

    public Aura() {
        super("Aura", Category.Combat);
        rotationMode.onChange((previous, next) -> reset());
        autoBlockMode.onChange((previous, next) -> unBlock(previous));
    }

    private boolean simple() {
        return !rotationMode.is("Advance");
    }

    private void openBlueprint() {
        // Let the originating ClickGUI finish its selection before removed() clears its popup.
        var parent = mc.currentScreen;
        mc.send(() -> {
            if (!simple() && mc.currentScreen == parent) mc.setScreen(new AuraBlueprintScreen(parent, blueprint));
        });
    }

    @EventTarget
    public void onRender3D(Render3DEvent event) {
        if (!simple()) blueprint.renderPredictions(event);
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        if (!simple()) reset();
    }

    @Override
    public void onEnable() {
        reset();
    }

    @Override
    public void onDisable() {
        reset();
    }

    public void reset() {
        blueprint.reset();
        clearCombat();
    }

    private void clearCombat() {
        switchTimer.reset();
        attackTimer.reset();
        rotations = null;
        lastAuraAttackTick = -1;
        targets.clear();
        target = null;

        unBlock();
    }

    @EventTarget
    public void onRotationRequest(RotationRequestEvent event) {
        if (!isNativeBehaviorActive() || mc.player == null || mc.world == null) return;
        if (BedBreaker.pausesAura()) return;
        if (target == null || rotations == null) return;
        if (!simple()) {
            blueprint.submit(event, getName(), target);
            return;
        }
        event.submit(RotationRequest.builder(getName(), rotations, 400)
                .speed(rotationSpeed.getValue())
                .instant(false) // A configured zero still uses the original speed + random smoothing.
                .movementCorrection(movementFixMode.is("None") ? MovementCorrection.None
                        : movementFixMode.is("Silent") ? MovementCorrection.Silent : MovementCorrection.Strict)
                .build());
    }

    @EventTarget
    public void onUpdate(UpdateEvent event) {
        if (BedBreaker.pausesAura()) {
            reset();
            return;
        }
        if (mc.player == null || check()) {
            if (!simple()) reset();
            return;
        }

        updateTargets();
        if (targets.isEmpty()) {
            if (simple()) reset();
            else {
                blueprint.observe();
                clearCombat();
            }
            return;
        }

        if (simple()) {
            selectTarget();
        } else {
            target = blueprint.select(targets, target, attackRange.getValue());
            if (target == null) {
                // A filter or an If input may reject every candidate. Yield to BedBreaker too.
                targets.clear();
                rotations = null;
                unBlock();
                return;
            }
        }

        AutoWeapon autoWeapon = getModule(AutoWeapon.class);
        if (autoWeapon != null) autoWeapon.onTarget(target);

        if (target != null) {
            if (canAttack(target)) {
                if (keepSwing.getValue() && !noSwing.getValue()) {
                    mc.player.handSwinging = true;
                }

                if (attackMode.is("1.9+")
                        && mc.player.getAttackCooldownProgress(.5f) < 1
                        && !canBypassCooldown(target)) {
                    return;
                }

                if (attackTimer.hasTimeElapsed(700L / getCps())) {
                    KeepSprint keepSprint = getModule(KeepSprint.class);
                    if (target instanceof PlayerEntity && keepSprint != null && keepSprint.prepareAttack()) {
                        return;
                    }
                    doAttack(target);
                    attackTimer.reset();
                }
            }
        }
    }

    @EventTarget
    public void onMotion(MotionEvent event) {
        if (mc.player == null || check()) return;

        if (event.isPost()) {
            if (target != null) {
                if (canBlock(target)) {
                    doBlock();
                } else {
                    unBlock();
                }
            }
        }
    }

    @EventTarget
    public void onLivingUpdate(LivingUpdateEvent event) {
        if (mc.player == null || check()) {
            rotations = null;
            return;
        }

        if (target != null
                && RotationUtil.getDistanceToEntity(target) <= rotationRange.getValue()
                && shouldRotate()) {
            rotations = simple() ? RotationUtil.nearestRotation(target.getBoundingBox()) : blueprint.rotations(target);
        } else {
            rotations = null;
        }
    }

    private void selectTarget() {
        if (target == null || targets.isEmpty()) {
            switchTimer.setTime(0);
        }

        if (targetMode.is("Switch")) {
            if (switchTimer.hasTimeElapsed(switchDelay.getValue().longValue())) {
                int candidateCount = targets.size();
                if (priority.is("Smart")) {
                    AntiCheat antiCheat = getModule(AntiCheat.class);
                    int cheaterCount = 0;
                    while (cheaterCount < candidateCount && isDetectedCheater(targets.get(cheaterCount), antiCheat)) {
                        cheaterCount++;
                    }
                    if (cheaterCount > 0) candidateCount = cheaterCount;
                }
                int index = candidateCount > 1 ? (int) (Math.random() * candidateCount) : 0;
                target = targets.isEmpty() ? null : targets.get(index);
                switchTimer.reset();
            }
        } else {
            target = targets.isEmpty() ? null : targets.getFirst();
        }

        setSuffix(targetMode.getValue());
    }

    private boolean canAttack(LivingEntity target) {
        if (!canUseAuraAttack()) {
            return false;
        }

        if (!isInAttackRange(target)) {
            return false;
        }

        if (rayCast.getValue() && !RayCastUtil.overEntity(target)) {
            return false;
        }

        Criticals criticals = getModule(Criticals.class);
        return criticals == null || !criticals.shouldDeferAttack(target);
    }

    /** Projectile support yields as soon as Aura has an eligible melee attack. */
    public boolean isAttackingForProjectileAura() {
        return isNativeBehaviorActive() && !check() && target != null && canAttack(target);
    }

    private boolean isInAttackRange(LivingEntity target) {
        Vec3d bestPoint = RotationUtil.getNearestPointBB(target.getBoundingBox());
        boolean canSee = RotationUtil.isVisible(bestPoint);
        float range = canSee ? attackRange.getValue() : wallRange.getValue();

        return RotationUtil.getDistanceToEntity(target) <= range;
    }

    private boolean shouldRotate() {
        if (!canUseAuraAttack()) {
            return false;
        }

        if (!attackMode.is("1.9+") || !onlyRotInEssential.getValue()) {
            return true;
        }

        if (target == null || !isInAttackRange(target)) {
            return false;
        }

        int ticksSinceAttack = lastAuraAttackTick < 0
                ? Integer.MAX_VALUE
                : mc.player.age - lastAuraAttackTick;
        if (ticksSinceAttack >= 0 && ticksSinceAttack <= aimAfterAttackTicks.getValue().intValue()) {
            return true;
        }

        if (canBypassCooldown(target)) {
            return true;
        }

        float cooldownTicks = mc.player.getAttackCooldownProgressPerTick();
        float cooldownProgress = mc.player.getAttackCooldownProgress(.5f);
        float ticksUntilAttack = (1.0f - cooldownProgress) * cooldownTicks;
        return ticksUntilAttack <= aimBeforeAttackTicks.getValue() + 1.0e-3f;
    }

    private boolean canBypassCooldown(LivingEntity target) {
        if (!cooldownBypass.getValue() || mc.player == null || target == null) return false;
        AutoWeapon autoWeapon = getModule(AutoWeapon.class);
        ItemStack weapon = autoWeapon == null ? mc.player.getMainHandStack() : autoWeapon.getAttackWeapon(target);
        return MaceSmashTiming.canBypassCooldown(weapon.getItem() instanceof MaceItem,
                MaceItem.shouldDealAdditionalDamage(mc.player), mc.player.isOnGround(), mc.player.getVelocity().y)
                || MeleeDamagePredictor.canKill(mc.player, target);
    }

    public boolean canBlock(LivingEntity target) {
        if (autoBlockMode.is("None") || target == null || getModule(AutoBlock.class).isEnabled()) return false;

        if (!isHoldingSword()) return false;

        return RotationUtil.getDistanceToEntity(target) <= blockRange.getValue();
    }

    private void doAttack(LivingEntity entity) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;

        mc.interactionManager.attackEntity(mc.player, entity);
        if (noSwing.getValue()) {
            // Keep the modern attack -> swing packet order without a local swing animation.
            PacketUtil.sendPacket(new HandSwingC2SPacket(Hand.MAIN_HAND));
        } else {
            mc.player.swingHand(Hand.MAIN_HAND);
        }
        lastAuraAttackTick = mc.player.age;
    }

    private void doBlock() {
        if (mc.player == null || mc.world == null || autoBlockMode.is("None") || target == null) return;

        switch (autoBlockMode.getValue()) {
            case "Use Item" :
                mc.options.useKey.setPressed(true);
                blocking = true;
                break;

            case "Vanilla" :
                PacketUtil.sendSequencedPacket(sequence -> new PlayerInteractItemC2SPacket(Hand.MAIN_HAND, sequence, RotationManager.currentRotations[0], RotationManager.currentRotations[1]));
                blocking = true;
                break;
        }

        renderBlock = true;
    }

    void unBlock() {
        unBlock(autoBlockMode.getValue());
    }

    private void unBlock(String mode) {
        renderBlock = false;
        if (!blocking) return;
        blocking = false;
        switch (mode) {
            case "Use Item" -> mc.options.useKey.setPressed(false);
            case "Vanilla" -> PacketUtil.sendPacket(new PlayerActionC2SPacket(
                    PlayerActionC2SPacket.Action.RELEASE_USE_ITEM, BlockPos.ORIGIN, Direction.DOWN));
        }
    }

    private void updateTargets() {
        if (mc.player == null || mc.world == null) return;

        targets.clear();
        for (LivingEntity entity : instance.getTargetManager().getTargets()) {
            if (filter(entity)) {
                targets.add(entity);
            }
        }

        if (simple() && !targets.isEmpty()) {
            targets.sort(sortTargets(priority.getValue()));
        }

        setSuffix(simple() ? targetMode.getValue() : "Advance");
    }

    public Comparator<LivingEntity> sortTargets(final String priority) {
        return switch (priority) {
            case "Health" -> Comparator.comparingDouble(entity -> entity.getHealth() + entity.getAbsorptionAmount());
            case "Fov" -> Comparator.comparingDouble(RotationUtil::getRotationDifference);
            case "LivingTime" -> Comparator.comparingInt((LivingEntity entity) -> entity.age).reversed();
            case "Armor" -> Comparator.comparingInt(LivingEntity::getArmor);
            case "Smart" -> {
                AntiCheat antiCheat = getModule(AntiCheat.class);
                yield Comparator.comparingInt((LivingEntity entity) -> isDetectedCheater(entity, antiCheat) ? 0 : 1)
                        .thenComparingDouble(entity -> entity.getHealth() + entity.getAbsorptionAmount()
                                + 100.0 - MeleeDamagePredictor.predictDamage(mc.player, entity)
                                + mc.player.squaredDistanceTo(entity) / 1000.0);
            }
            default -> Comparator.comparingDouble(RotationUtil::getDistanceToEntity);
        };
    }

    private boolean isDetectedCheater(LivingEntity entity, AntiCheat antiCheat) {
        return entity instanceof PlayerEntity player && antiCheat != null && antiCheat.isCheater(player.getUuid());
    }

    public boolean filter(LivingEntity entity) {
        if (mc.player == null || mc.world == null) return false;

        if (!EntityUtil.isSelected(entity)) {
            return false;
        }

        if (RotationUtil.getDistanceToEntity(entity) > rotationRange.getValue()) {
            return false;
        }

        return !entity.isDead() && entity.isAlive() && entity.getHealth() > 0;
    }

    private boolean check() {
        if (mc.player == null || mc.world == null) return true;
        if (mc.currentScreen instanceof AuraBlueprintScreen) return true;
        if (BedBreaker.pausesAura()) return true;

        if ((getModule(ScaffoldX.class).isEnabled() && getModule(ScaffoldX.class).isCanRotation())
                || (getModule(Scaffold.class).isEnabled() && getModule(Scaffold.class).isCanRotation())) {
            return true;
        }

        return !mc.player.isAlive() || mc.player.isSpectator();
    }

    private long getCps() {
        long min = (long) cps.getLower();
        long max = (long) cps.getUpper();
        Velocity velocity = getModule(Velocity.class);

        if (velocity.isAttacking()) {
            return MathUtil.getRandomInRange(min - 5, max - 5);
        }

        return MathUtil.getRandomInRange(min, max);
    }

    private boolean isHoldingSword() {
        if (mc.player == null) return false;

        return mc.player.getMainHandStack().isIn(ItemTags.SWORDS);
    }

    private boolean canUseAuraAttack() {
        if (mc.player == null || isEatingGoldenApple()) return false;
        return !weaponOnly.getValue() || mc.player.getMainHandStack().isIn(ItemTags.WEAPON_ENCHANTABLE);
    }

    private boolean isEatingGoldenApple() {
        if (mc.player == null || !mc.player.isUsingItem()) return false;

        return mc.player.getActiveItem().isOf(Items.GOLDEN_APPLE)
                || mc.player.getActiveItem().isOf(Items.ENCHANTED_GOLDEN_APPLE);
    }
}
