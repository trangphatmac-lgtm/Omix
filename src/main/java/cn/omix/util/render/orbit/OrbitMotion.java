package cn.omix.util.render.orbit;

import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.Deque;

/** NeoRaven's three independent paths share a world-space history across hand and world passes. */
public final class OrbitMotion {
    public static final int COUNT = 3;
    static final int MAX_SAMPLES = 160;
    private static final long SAMPLE_NS = 8_333_333L;
    private static final long FLIGHT_NS = 320_000_000L;
    private static final long GAP_NS = 250_000_000L;

    record Sample(Vec3d point, long time) {}

    final Vec3d[] points = new Vec3d[COUNT];
    final Deque<Sample>[] trails;
    private final Vec3d[] from = new Vec3d[COUNT];
    private final Vec3d[] velocity = new Vec3d[COUNT];
    private final Vec3d[] launchVelocity = new Vec3d[COUNT];
    private final Vec3d[] before = new Vec3d[COUNT];
    private long key, changed, previousTime, sampled;

    @SuppressWarnings("unchecked")
    public OrbitMotion() {
        trails = (Deque<Sample>[]) new Deque<?>[COUNT];
        for (int i = 0; i < COUNT; i++) trails[i] = new ArrayDeque<>();
    }

    static Vec3d weapon(int orb, double seconds, double speed, double radius, long seed) {
        double t = seconds * speed * 2.1;
        long s = seed + orb * 0x632BE59BD9B4E019L;
        return new Vec3d(
                radius * (.34 * noise(s, t) + .10 * noise(s + 11, t * 1.63 + 7.4)),
                radius * (.038 * noise(s + 23, t * .71 + 2.3) + .012 * noise(s + 31, t * 1.27 + 9.1)),
                radius * (.23 * noise(s + 47, t * .89 + 4.8) + .07 * noise(s + 59, t * 1.49 + 1.2)));
    }

    private static double random(long seed, long index) {
        long x = seed + index * 0x9E3779B97F4A7C15L;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL;
        return ((x ^ (x >>> 31)) >>> 11) * 0x1.0p-52 - 1;
    }

    // Catmull-Rom keeps the drift velocity continuous between random waypoints.
    private static double noise(long seed, double time) {
        long n = (long) Math.floor(time);
        double t = time - n;
        double a = random(seed, n - 1), b = random(seed, n), c = random(seed, n + 1), d = random(seed, n + 2);
        return .5 * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t * t
                + (-a + 3 * b - 3 * c + d) * t * t * t);
    }

    public static Vec3d home(int orb, double seconds, double speed, double radius, double height) {
        double a = seconds * 2.8 * speed + orb * Math.TAU / COUNT;
        return new Vec3d(radius * Math.cos(a), height * (.53 + .36 * Math.sin(a + orb * .48)), radius * Math.sin(a));
    }

    public static Vec3d strike(int orb, double seconds, double speed, double radius, double height) {
        double a = seconds * 3.8 * speed + orb * Math.TAU / COUNT;
        double x = radius * Math.sin(a), z = radius * .72 * Math.sin(2 * a);
        double angle = seconds * .28 + orb * .8, c = Math.cos(angle), s = Math.sin(angle);
        return new Vec3d(x * c - z * s, height * (.5 + .37 * Math.sin(a)), x * s + z * c);
    }

    public void clear() {
        previousTime = sampled = changed = 0;
        for (int i = 0; i < COUNT; i++) {
            points[i] = from[i] = velocity[i] = launchVelocity[i] = before[i] = null;
            trails[i].clear();
        }
    }

    public boolean settledAt(long destination, long now) {
        return points[0] != null && key == destination && now - changed >= FLIGHT_NS;
    }

    public double progress(long now) {
        return Math.clamp((now - changed) / (double) FLIGHT_NS, 0, 1);
    }

    public void update(long now, long destination, Vec3d[] desired, double lifetime) {
        long elapsed = now - previousTime;
        boolean resetHistory = points[0] == null || elapsed < 0 || elapsed > GAP_NS;
        if (resetHistory) {
            // Drop stale velocity before retargeting or continuing a flight.
            for (int i = 0; i < COUNT; i++) velocity[i] = launchVelocity[i] = Vec3d.ZERO;
        }

        if (points[0] == null) {
            key = destination;
            changed = now - FLIGHT_NS;
            for (int i = 0; i < COUNT; i++) {
                points[i] = from[i] = desired[i];
            }
        } else if (key != destination) {
            key = destination;
            changed = now;
            System.arraycopy(points, 0, from, 0, COUNT);
            System.arraycopy(velocity, 0, launchVelocity, 0, COUNT);
        }

        // Preserve outgoing velocity on retarget, then meet the moving destination smoothly.
        double t = progress(now), blend = t * t * (3 - 2 * t), carry = .32 * t * (1 - t) * (1 - t);
        for (int i = 0; i < COUNT; i++) {
            before[i] = points[i];
            points[i] = from[i].lerp(desired[i], blend).add(launchVelocity[i].multiply(carry));
            if (!resetHistory && elapsed > 0) {
                velocity[i] = points[i].subtract(before[i]).multiply(1e9 / elapsed);
            }
        }
        if (resetHistory) {
            for (var trail : trails) trail.clear();
            sampled = now - SAMPLE_NS;
            previousTime = now;
        }
        for (long time = sampled + SAMPLE_NS; time <= now; time += SAMPLE_NS) {
            double k = now == previousTime ? 1 : Math.clamp((time - previousTime) / (double) elapsed, 0, 1);
            for (int i = 0; i < COUNT; i++) trails[i].addLast(new Sample(before[i].lerp(points[i], k), time));
            sampled = time;
        }
        long oldest = now - (long) (lifetime * 1e9);
        for (var trail : trails) {
            while (!trail.isEmpty() && (trail.peekFirst().time() < oldest || trail.size() > MAX_SAMPLES)) {
                trail.removeFirst();
            }
        }
        previousTime = now;
    }
}
