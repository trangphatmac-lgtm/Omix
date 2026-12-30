package injection;

import cn.omix.module.impl.world.WorldTweaks;
import cn.omix.util.render.CustomSky;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.SkyRendering;
import net.minecraft.client.render.state.SkyRenderState;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SkyRendering.class)
public class MixinSkyRendering {
    @Unique private CustomSky omix$sky;

    @Inject(method = "updateRenderState", at = @At("TAIL"))
    private void omix$selectSky(ClientWorld world, float tickProgress, Camera camera, SkyRenderState state, CallbackInfo ci) {
        omix$sky = CustomSky.active(world);
        if (omix$sky == null) return;
        if (camera.getSubmersionType() != CameraSubmersionType.NONE) {
            omix$sky = null;
            return;
        }
        state.sunriseAndSunsetColor = 0;
    }

    @Inject(method = "renderTopSky", at = @At("HEAD"), cancellable = true)
    private void omix$renderSky(CallbackInfo ci) {
        if (omix$sky == null) return;
        WorldTweaks module = WorldTweaks.getActive();
        if (module == null) return;
        omix$sky.draw(module);
        ci.cancel();
    }

    @Inject(method = "renderStars", at = @At("HEAD"), cancellable = true)
    private void omix$renderStars(CallbackInfo ci) {
        WorldTweaks module = WorldTweaks.getActive();
        if (module != null && !module.stars.getValue()) ci.cancel();
    }

    @Inject(method = "renderMoon", at = @At("HEAD"), cancellable = true)
    private void omix$renderMoon(CallbackInfo ci) {
        WorldTweaks module = WorldTweaks.getActive();
        if (module != null && !module.moon.getValue()) ci.cancel();
    }

    @Inject(method = "renderSun", at = @At("HEAD"), cancellable = true)
    private void omix$renderSun(CallbackInfo ci) {
        WorldTweaks module = WorldTweaks.getActive();
        // Golden Hour draws its own low sun and halo in the sky shader.
        if (module != null && (!module.sun.getValue() || omix$sky == CustomSky.GOLDEN_HOUR)) ci.cancel();
    }
}
