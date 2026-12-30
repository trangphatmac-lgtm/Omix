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
    private static final int SIDE = 7;
    static final int SIZE = SIDE * 16;
    private static final int REFRESH_TICKS = 10;
    private static final float WATER = .5F;
    final FloatBuffer columns = BufferUtils.createFloatBuffer(SIZE * SIZE * 2);
    final IntBuffer spans = BufferUtils.createIntBuffer(SIZE * SIZE * 4);
    private final Tile[] tiles = new Tile[SIDE * SIDE];
    private Terrain<?> terrain;
    private long tick, nextRefresh;
    private boolean cinematic, wet;
    int minX, minZ;
    boolean dirty;

    RainExposure() {
        for (int i = 0; i < tiles.length; i++) tiles[i] = new Tile();
    }

    // Any seven consecutive coordinates map to distinct slots, including across zero.
    private Tile tile(int cx, int cz) {
        return tiles[Math.floorMod(cz, SIDE) * SIDE + Math.floorMod(cx, SIDE)];
    }

    void invalidate(int cx, int cz) {
        Tile tile = tile(cx, cz);
        if (tile.cx == cx && tile.cz == cz) {
            tile.expires = nextRefresh = Long.MIN_VALUE;
        }
    }

    boolean update(ClientWorld current, double eyeX, double eyeZ, boolean film) {
        var source = terrain instanceof WorldTerrain t && t.world == current ? t : new WorldTerrain(current);
        return update(source, eyeX, eyeZ, film);
    }

    <C> boolean update(Terrain<C> current, double eyeX, double eyeZ, boolean film) {
        int left = (MathHelper.floor(eyeX) & ~15) - (SIDE / 2) * 16;
        int back = (MathHelper.floor(eyeZ) & ~15) - (SIDE / 2) * 16;
        long now = current.time();
        boolean reset = current != terrain || cinematic != film || now < tick;
        boolean moved = left != minX || back != minZ;
        tick = now;
        if (!reset && !moved && now < nextRefresh) return wet;

        terrain = current;
        minX = left;
        minZ = back;
        cinematic = film;
        wet = false;
        dirty = true;
        boolean water = false;
        nextRefresh = Long.MAX_VALUE;
        for (int z = 0; z < SIZE; z += 16) {
            for (int x = 0; x < SIZE; x += 16) {
                int cx = (minX + x) >> 4, cz = (minZ + z) >> 4;
                Tile tile = tile(cx, cz);
                boolean scan = reset || tile.cx != cx || tile.cz != cz || now >= tile.expires;
                if (scan) {
                    tile.scan(current, cx, cz, film);
                    // Reuse must never postpone a tile's periodic refresh.
                    tile.expires = now + REFRESH_TICKS;
                }
                // Moving the window relocates even the cached rows in the GPU texture.
                if (scan || moved) {
                    for (int row = 0; row < 16; row++) {
                        columns.put(2 * ((z + row) * SIZE + x), tile.data, row * 32, 32);
                    }
                }
                nextRefresh = Math.min(nextRefresh, tile.expires);
                wet |= tile.wet;
                water |= tile.water;
            }
        }
        spans.clear();
        if (water) collectWater();
        spans.flip();
        return wet;
    }

    private static final class Tile {
        final float[] data = new float[16 * 16 * 2];
        int cx, cz;
        long expires;
        boolean wet, water;

        <C> void scan(Terrain<C> terrain, int cx, int cz, boolean film) {
            this.cx = cx;
            this.cz = cz;
            wet = water = false;
            C chunk = terrain.chunk(cx, cz);
            int bottom = terrain.bottomY();
            int offset = 0;
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int y = chunk == null ? bottom - 1 : terrain.height(chunk, x, z);
                    float kind = y < bottom ? 0 : terrain.exposed(chunk, cx * 16 + x, y, cz * 16 + z, film);
                    data[offset++] = y;
                    data[offset++] = kind;
                    wet |= kind != 0;
                    water |= kind == WATER;
                }
            }
        }
    }

    interface Terrain<C> {
        long time();
        int bottomY();
        C chunk(int cx, int cz);
        int height(C chunk, int x, int z);
        float exposed(C chunk, int x, int y, int z, boolean cinematic);
    }

    private static final class WorldTerrain implements Terrain<WorldChunk> {
        private final ClientWorld world;
        private final BlockPos.Mutable pos = new BlockPos.Mutable();

        WorldTerrain(ClientWorld world) { this.world = world; }

        public long time() { return world.getTime(); }
        public int bottomY() { return world.getBottomY(); }

        public WorldChunk chunk(int cx, int cz) {
            return world.getChunkManager().getChunk(cx, cz, ChunkStatus.FULL, false);
        }

        public int height(WorldChunk chunk, int x, int z) {
            return chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING, x, z);
        }

        public float exposed(WorldChunk chunk, int x, int y, int z, boolean cinematic) {
            pos.set(x, y, z);
            var state = chunk.getBlockState(pos);
            boolean water = cinematic && state.isOf(Blocks.WATER) && state.getFluidState().isStill();
            if (!water && (!state.blocksMovement() || state.isIn(BlockTags.LEAVES))) return 0;
            // Test biome precipitation independently of current rain so puddles can dry after a storm.
            if (world.getBiome(pos).value().getPrecipitation(pos, world.getSeaLevel()) != Biome.Precipitation.RAIN) return 0;
            return water ? WATER : 1;
        }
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
