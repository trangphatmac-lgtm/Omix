package cn.omix.music;

import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntMaps;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.light.ChunkLightingView;

import java.util.List;

/** Temporary emitters on the client world's block light provider. Never set blocks or touch sky light. */
public final class LyricBlockLights {
    public interface Access {
        void omix$setLyricLights(Long2IntMap levels);
    }

    private ChunkLightingView provider;
    private Long2IntMap levels = Long2IntMaps.EMPTY_MAP;
    private long nextUpdate;

    boolean ready(ChunkLightingView current, long now) {
        return provider != current || now >= nextUpdate;
    }

    void update(ChunkLightingView current, List<MusicLyricLights.Source> sources, double strength, long now) {
        if (provider != current) clear();
        if (sources.isEmpty()) {
            clear();
            return;
        }
        if (!(current instanceof Access)) throw new IllegalStateException("Unsupported client block light provider");
        var next = new Long2IntOpenHashMap(sources.size());
        // Compress the 0..3 slider into Minecraft's 15 levels. Default .3 emits level 8.
        double brightness = 16.5 * strength / (strength + .3);
        for (var source : sources) {
            int level = (int) Math.round(brightness * source.alpha());
            long key = source.block().asLong();
            if (level > next.get(key)) next.put(key, level);
        }
        provider = current;
        replace(next);
        nextUpdate = now + 100_000_000L;
    }

    private void replace(Long2IntMap next) {
        // Publish the entire new set before scheduling either removal or propagation.
        ((Access) provider).omix$setLyricLights(next);
        for (long key : levels.keySet()) {
            if (!next.containsKey(key)) provider.checkBlock(BlockPos.fromLong(key));
        }
        for (var entry : next.long2IntEntrySet()) {
            var pos = BlockPos.fromLong(entry.getLongKey());
            int level = entry.getIntValue();
            // The server can replace a whole light section while a lyric remains stationary.
            if (levels.get(entry.getLongKey()) != level || provider.getLightLevel(pos) < level) provider.checkBlock(pos);
        }
        levels = next;
    }

    void clear() {
        if (provider != null) {
            replace(Long2IntMaps.EMPTY_MAP);
            provider = null;
        }
    }
}
