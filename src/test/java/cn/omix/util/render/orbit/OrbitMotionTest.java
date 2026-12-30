package cn.omix.util.render.orbit;

import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrbitMotionTest {
    private final OrbitMotion motion = new OrbitMotion();

    private void update(long millis, long key, double x) {
        Vec3d[] desired = new Vec3d[OrbitMotion.COUNT];
        for (int i = 0; i < desired.length; i++) desired[i] = new Vec3d(x, i, 0);
        motion.update(millis * 1_000_000L, key, desired, 1);
    }

    @BeforeEach
    void moveAtTenMetersPerSecond() {
        update(1000, 1, 0);
        update(1050, 1, .5);
    }

    @Test
    void continuousRetargetCarriesVelocityThenSettles() {
        update(1060, 2, .5);
        assertEquals(.5, motion.points[0].x, 1e-9);
        update(1140, 2, .5); // 25% of the 320 ms flight
        assertEquals(.95, motion.points[0].x, 1e-9);
        update(1380, 2, .5);
        assertEquals(.5, motion.points[0].x, 1e-9);
    }

    @ParameterizedTest
    @ValueSource(longs = {950, -10})
    void retargetAfterTimeJumpDropsVelocityAndRestartsTrails(long elapsedMillis) {
        long now = 1050 + elapsedMillis;
        update(now, 2, .5);
        assertEquals(0, motion.progress(now * 1_000_000L));
        for (int i = 0; i < OrbitMotion.COUNT; i++) {
            assertEquals(1, motion.trails[i].size());
            var sample = motion.trails[i].getFirst();
            assertEquals(now * 1_000_000L, sample.time());
            assertEquals(new Vec3d(.5, i, 0), sample.point());
        }
        update(now + 80, 2, .5);
        for (Vec3d point : motion.points) assertEquals(.5, point.x, 1e-9);
    }

    @Test
    void gapBeforeRetargetDoesNotTurnDisplacementIntoVelocity() {
        update(2000, 1, 3);
        assertEquals(3, motion.trails[0].getFirst().point().x, 1e-9);
        update(2010, 2, 5);
        update(2090, 2, 5);
        assertEquals(3.3125, motion.points[0].x, 1e-9); // Smoothstep alone at 25%
    }

    @Test
    void gapDuringFlightDropsLaunchVelocityWithoutRetargeting() {
        update(1060, 2, .5);
        update(1311, 2, .5);
        assertEquals(.5, motion.points[0].x, 1e-9);
    }

    @Test
    void exactly250MillisKeepsTrailsAndUpdatesVelocity() {
        update(1300, 1, 1);
        assertTrue(motion.trails[0].size() > 1);
        update(1310, 2, 1);
        update(1390, 2, 1);
        assertEquals(1.09, motion.points[0].x, 1e-9); // 2 m/s over the last 250 ms
    }
}
