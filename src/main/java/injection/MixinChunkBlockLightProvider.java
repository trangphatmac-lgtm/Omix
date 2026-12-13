package injection;

import cn.omix.music.LyricBlockLights;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntMaps;
import net.minecraft.world.chunk.light.ChunkBlockLightProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkBlockLightProvider.class)
public abstract class MixinChunkBlockLightProvider implements LyricBlockLights.Access {
    // Per-provider, so even an integrated server sharing the JVM never sees client emitters.
    @Unique private Long2IntMap omix$lyricLights = Long2IntMaps.EMPTY_MAP;

    @Override
    public void omix$setLyricLights(Long2IntMap levels) {
        omix$lyricLights = levels;
    }

    @ModifyExpressionValue(method = "getLightSourceLuminance", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/block/BlockState;getLuminance()I"))
    private int omix$lyricLuminance(int original, long pos) {
        return omix$lyricLights.isEmpty() ? original : Math.max(original, omix$lyricLights.get(pos));
    }
}
