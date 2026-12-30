package cn.omix.util.render.rain;

import org.junit.jupiter.api.Test;

import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.*;

class RainExposureTest {
    private final RainExposure cache = new RainExposure();
    private final Terrain world = new Terrain();

    @Test void reusesOnlyOverlappingChunksAndKeepsTextureAndWaterAligned() {
        move(0, 0, 49);
        cache.dirty = false;
        move(15.99, 15.99, 0);
        assertFalse(cache.dirty);
        move(16, 0, 7);
        assertTrue(cache.dirty);
        move(32, 16, 13);
        move(32, 0, 7);
        move(144, 0, 49); // Exactly seven chunks aliases every cache slot.
        move(-4000, 8000, 49);
        assertFalse(cache.spans.hasRemaining());
    }

    @Test void floorsNegativeCoordinatesAndMergesWaterAcrossChunkBoundaries() {
        move(0, 0, 49);
        move(-0.01, -0.01, 13);
        assertEquals(-64, cache.minX);
        assertEquals(-64, cache.minZ);
        assertEquals(IntBuffer.wrap(new int[]{62, 67, -8, 64}), cache.spans);
        move(-16, -16, 0);
        move(-16.01, -16, 7);
        assertEquals(-80, cache.minX);
        move(0, 0, 19);
    }

    @Test void movingDoesNotExtendTheAgeOfReusedChunks() {
        move(0, 0, 49);
        world.tick = 9;
        move(16, 0, 7);
        world.tick = 10;
        move(16, 0, 42);
        world.tick = 18;
        move(16, 0, 0);
        world.tick = 19;
        move(16, 0, 7);
        world.tick = 18;
        move(16, 0, 49);
        world.tick = 28;
        move(16, 0, 49);
    }

    @Test void rescansChangedLoadedAndUnloadedChunksEvenWithoutMovement() {
        move(0, 0, 49);
        cache.invalidate(7, 0); // Same slot, outside the window.
        move(0, 0, 0);
        world.centerHeight = -4;
        cache.invalidate(0, 0);
        cache.invalidate(0, 0);
        move(0, 0, 1);
        assertEquals(-4, centerHeight());
        world.loaded = false;
        cache.invalidate(0, 0);
        move(0, 0, 1, 0);
        assertEquals(-65, centerHeight());
        move(0, 0, 0);
        world.loaded = true;
        cache.invalidate(0, 0);
        move(16, 0, 8);
        assertEquals(-4, centerHeight());
    }

    @Test void changingWorldOrQualityInvalidatesWetStateAndWater() {
        move(0, 0, 49);
        world.samples = 0;
        assertFalse(cache.update(world, 0, 0, false));
        assertEquals(12544, world.samples);
        assertFalse(cache.spans.hasRemaining());
        move(0, 0, 49);
        var other = new Terrain();
        other.centerHeight = 42;
        assertTrue(cache.update(other, 0, 0, true));
        assertEquals(12544, other.samples);
        assertEquals(42, centerHeight());
        other.centerHeight = 12; // A missed event must still be corrected at expiry.
        other.tick = 10;
        other.samples = 0;
        cache.update(other, 0, 0, true);
        assertEquals(12544, other.samples);
        assertEquals(12, centerHeight());
    }

    private float centerHeight() {
        return cache.columns.get(2 * (-cache.minZ * RainExposure.SIZE - cache.minX));
    }

    private void move(double x, double z, int chunks) {
        move(x, z, chunks, chunks * 256);
    }

    private void move(double x, double z, int chunks, int samples) {
        world.lookups = world.samples = 0;
        boolean wet = cache.update(world, x, z, true);
        assertEquals(chunks, world.lookups);
        assertEquals(samples, world.samples);
        var fresh = new RainExposure();
        assertEquals(fresh.update(world, x, z, true), wet);
        assertEquals(fresh.minX, cache.minX);
        assertEquals(fresh.minZ, cache.minZ);
        assertEquals(fresh.columns, cache.columns);
        assertEquals(fresh.spans, cache.spans);
    }

    private record Chunk(int x, int z) {}

    private static final class Terrain implements RainExposure.Terrain<Chunk> {
        long tick;
        int lookups, samples, centerHeight = -8;
        boolean loaded = true;

        public long time() { return tick; }
        public int bottomY() { return -64; }

        public Chunk chunk(int cx, int cz) {
            lookups++;
            return !loaded && cx == 0 && cz == 0 ? null : new Chunk(cx, cz);
        }

        public int height(Chunk chunk, int x, int z) {
            samples++;
            int wx = chunk.x * 16 + x, wz = chunk.z * 16 + z;
            if (chunk.x == 0 && chunk.z == 0) return centerHeight;
            if (wz == 0 && wx >= -2 && wx < 0) return -8;
            return Math.floorMod(13 * wx + 7 * wz, 300) - 64;
        }

        public float exposed(Chunk chunk, int x, int y, int z, boolean cinematic) {
            return cinematic && z == 0 && x >= -2 && x < 3 ? .5F : 0;
        }
    }
}
