package injection;

import cn.omix.module.impl.render.RainReflections;
import cn.omix.util.IMinecraft;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.render.WeatherRendering;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(WeatherRendering.class)
public class MixinWeatherRendering implements IMinecraft {
    @WrapOperation(method = "addParticlesAndSound", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/world/ClientWorld;addParticleClient(Lnet/minecraft/particle/ParticleEffect;DDDDDD)V"))
    private void omix$rainImpact(ClientWorld world, ParticleEffect type, double x, double y, double z,
                                 double vx, double vy, double vz, Operation<Void> original) {
        original.call(world, type, x, y, z, vx, vy, vz);
        if (type == ParticleTypes.RAIN) {
            instance.getModuleManager().getModule(RainReflections.class).splash(world, x, y, z);
        }
    }
}
