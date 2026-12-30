package injection;

import cn.omix.Client;
import cn.omix.module.impl.render.AntiDebuff;
import cn.omix.module.impl.render.RainReflections;
import net.minecraft.block.BlockState;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(WorldRenderer.class)
public class MixinWorldRenderer {

    @Inject(method = "updateBlock", at = @At("HEAD"))
    private void omix$invalidateRain(BlockView world, BlockPos pos, BlockState oldState, BlockState newState,
                                     int flags, CallbackInfo ci) {
        if (oldState == newState || Client.instance == null || Client.instance.getModuleManager() == null) return;
        var rain = Client.instance.getModuleManager().getModule(RainReflections.class);
        if (rain != null) rain.invalidateChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    @Inject(method = "canDrawEntityOutlines", at = @At("HEAD"), cancellable = true)
    private void omix$sigmaRearOutline(CallbackInfoReturnable<Boolean> cir) {
        if (cn.omix.util.sigma.SigmaRearView.isRendering()) cir.setReturnValue(false);
    }

    @Inject(method = "hasBlindnessOrDarkness", at = @At("HEAD"), cancellable = true)
    private void hasBlindnessOrDarkness(Camera camera, CallbackInfoReturnable<Boolean> cir) {
        if (AntiDebuff.isActive()) {
            cir.setReturnValue(false);
        }
    }

}
