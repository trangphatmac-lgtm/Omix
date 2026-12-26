package cn.omix.util.render.rain;

import net.minecraft.block.Blocks;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Heightmap;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/** Seven by seven loaded chunks. Store signed block Y directly, including terrain below zero. */
final class RainExposure {
    static final int SIZE = 112;
    private static final int REFRESH_TICKS = 10;
    private static final float WATER = .5F;
    private final BlockPos.Mutable pos = new BlockPos.Mutable();
    final FloatBuffer columns = BufferUtils.createFloatBuffer(SIZE * SIZE * 2);
    final IntBuffer spans = BufferUtils.createIntBuffer(SIZE * SIZE * 4);
    private ClientWorld world;
    private long tick;
    private boolean cinematic, wet;
    int minX, minZ;
    boolean dirty;

    boolean update(ClientWorld current, double eyeX, double eyeZ, boolean film) {
        int left = (MathHelper.floor(eyeX) & ~15) - 48;
        int back = (MathHelper.floor(eyeZ) & ~15) - 48;
        long now = current.getTime();
        if (current == world && cinematic == film && left == minX && back == minZ
                && now >= tick && now - tick < REFRESH_TICKS) return wet;

        world = current;
        tick = now;
        minX = left;
        minZ = back;
        cinematic = film;
        wet = false;
        dirty = true;
        boolean water = false;
        for (int cz = 0; cz < SIZE; cz += 16) {
            for (int cx = 0; cx < SIZE; cx += 16) {
                WorldChunk chunk = world.getChunkManager().getChunk((minX + cx) >> 4, (minZ + cz) >> 4, ChunkStatus.FULL, false);
                for (int z = cz; z < cz + 16; z++) {
                    for (int x = cx; x < cx + 16; x++) {
                        int offset = 2 * (z * SIZE + x);
                        int y = chunk == null ? world.getBottomY() - 1
                                : chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING, x, z);
                        float kind = y < world.getBottomY() ? 0 : exposed(chunk, minX + x, y, minZ + z);
                        columns.put(offset, y);
                        columns.put(offset + 1, kind);
                        wet |= kind != 0;
                        water |= kind == WATER;
                    }
                }
            }
        }
        spans.clear();
        if (water) collectWater();
        spans.flip();
        return wet;
    }

    private float exposed(WorldChunk chunk, int x, int y, int z) {
        pos.set(x, y, z);
        var state = chunk.getBlockState(pos);
        boolean water = cinematic && state.isOf(Blocks.WATER) && state.getFluidState().isStill();
        if (!water && (!state.blocksMovement() || state.isIn(BlockTags.LEAVES))) return 0;
        // Test biome precipitation independently of current rain so puddles can dry after a storm.
        if (world.getBiome(pos).value().getPrecipitation(pos, world.getSeaLevel()) != Biome.Precipitation.RAIN) return 0;
        return water ? WATER : 1;
    }

    /** One strip per contiguous row of exposed water sources at the same height. */
    private void collectWater() {
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int i = 2 * (z * SIZE + x);
                if (columns.get(i + 1) != WATER) continue;
                int start = x;
                int y = (int) columns.get(i);
                while (x + 1 < SIZE && columns.get(i + 3) == WATER && columns.get(i + 2) == y) {
                    x++;
                    i += 2;
                }
                spans.put(start).put(x + 1).put(y).put(z);
            }
        }
    }
}
