package injection;

import cn.omix.module.impl.move.KeepSprint;
import cn.omix.module.impl.combat.Reach;
import cn.omix.module.impl.combat.AutoWeapon;
import cn.omix.module.impl.world.GhostHand;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.util.IMinecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerEntity.class)
public class MixinPlayerEntity implements IMinecraft {

    @Inject(method = "clipAtLedge", at = @At("HEAD"), cancellable = true)
    private void omix$scaffoldSafeWalk(CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this != mc.player || instance == null || instance.getModuleManager() == null) return;
        ScaffoldX scaffold = instance.getModuleManager().getModule(ScaffoldX.class);
        if (scaffold != null && scaffold.clipAtLedge()) cir.setReturnValue(true);
    }

    @Inject(method = "getAttackCooldownProgressPerTick", at = @At("HEAD"), cancellable = true)
    private void omix$autoWeaponCooldown(CallbackInfoReturnable<Float> cir) {
        if (mc.player == null || (Object) this != mc.player
                || instance == null || instance.getModuleManager() == null) return;
        AutoWeapon autoWeapon = instance.getModuleManager().getModule(AutoWeapon.class);
        if (autoWeapon == null || !autoWeapon.isNativeBehaviorActive()) return;
        double original = mc.player.getAttributeValue(EntityAttributes.ATTACK_SPEED);
        double speed = autoWeapon.getAttackSpeed(original);
        if (speed != original) cir.setReturnValue((float) (20.0 / speed));
    }

    @Inject(method = "getEntityInteractionRange", at = @At("RETURN"), cancellable = true)
    private void omix$reachDistance(CallbackInfoReturnable<Double> cir) {
        if (mc.player == null || (Object) this != mc.player
                || instance == null || instance.getModuleManager() == null) return;

        Reach reach = instance.getModuleManager().getModule(Reach.class);
        if (reach != null) {
            cir.setReturnValue(reach.getRange(cir.getReturnValue()));
        }
    }

    @Inject(method = "getBlockInteractionRange", at = @At("RETURN"), cancellable = true)
    private void omix$ghostHandDistance(CallbackInfoReturnable<Double> cir) {
        if (mc.player == null || (Object) this != mc.player || instance.getModuleManager() == null) return;

        GhostHand ghostHand = instance.getModuleManager().getModule(GhostHand.class);
        if (ghostHand != null && ghostHand.isEnabled()) {
            cir.setReturnValue(ghostHand.getInteractionDistance(cir.getReturnValue()));
        }
    }

    @Inject(method = "knockbackTarget", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/player/PlayerEntity;setSprinting(Z)V", shift = At.Shift.AFTER))
    public void onKnockbackTarget(Entity target, float strength, Vec3d playerTargetVelocity, CallbackInfo callbackInfo) {
        if (mc.player == null || mc.world == null || (Object) this != mc.player || instance.getModuleManager() == null) return;

        KeepSprint ks = instance.getModuleManager().getModule(KeepSprint.class);
        if (ks != null && ks.shouldOverrideHitSlowdown()) {
            final double multiplier = ks.getSlowFactor();
            mc.player.setVelocity(mc.player.getVelocity().x / 0.6 * multiplier, mc.player.getVelocity().y, mc.player.getVelocity().z / 0.6 * multiplier);
            mc.player.setSprinting(true);
        }
    }
}
