package injection;

import cn.omix.module.impl.render.AntiDebuff;
import cn.omix.module.impl.world.WorldTweaks;
import cn.omix.util.render.CustomSky;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.resource.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(WorldRenderer.class)
public class MixinWorldRenderer {

    @Inject(method = "reload(Lnet/minecraft/resource/ResourceManager;)V", at = @At("TAIL"))
    private void omix$reloadSky(ResourceManager resources, CallbackInfo ci) {
        CustomSky.reload(resources);
    }

    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void omix$renderClouds(CallbackInfo ci) {
        WorldTweaks module = WorldTweaks.getActive();
        if (module != null && !module.clouds.getValue()) ci.cancel();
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
