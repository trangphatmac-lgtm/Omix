package injection;

import cn.omix.util.render.CustomSky;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.fog.AtmosphericFogModifier;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AtmosphericFogModifier.class)
public class MixinAtmosphericFogModifier {
    @Inject(method = "getFogColor", at = @At("HEAD"), cancellable = true)
    private void omix$skyFog(ClientWorld world, Camera camera, int viewDistance, float tickProgress,
                             CallbackInfoReturnable<Integer> cir) {
        CustomSky sky = CustomSky.active(world);
        if (sky != null) cir.setReturnValue(sky.fogColor);
    }
}
