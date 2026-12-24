package injection;

import cn.omix.module.impl.combat.AutoBlock;
import cn.omix.util.IMinecraft;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.entity.PlayerLikeEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerEntityRenderer.class)
public abstract class MixinPlayerEntityRenderer implements IMinecraft {
    @Inject(method = "getArmPose(Lnet/minecraft/entity/PlayerLikeEntity;Lnet/minecraft/item/ItemStack;Lnet/minecraft/util/Hand;)Lnet/minecraft/client/render/entity/model/BipedEntityModel$ArmPose;",
            at = @At("HEAD"), cancellable = true)
    private static void omix$autoBlockPose(PlayerLikeEntity player, ItemStack stack, Hand hand,
                                          CallbackInfoReturnable<BipedEntityModel.ArmPose> result) {
        if (player == mc.player && hand == Hand.MAIN_HAND && stack.isIn(ItemTags.SWORDS)
                && instance.getModuleManager().getModule(AutoBlock.class).isFakeBlocking()) {
            result.setReturnValue(BipedEntityModel.ArmPose.BLOCK);
        }
    }
}
