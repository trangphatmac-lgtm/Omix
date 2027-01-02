package cn.omix.module.impl.combat.aura;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Angular projection of the four horizontal or eight vertical corners of a hitbox. */
record AngleRange(double low, double high, int corners) {
    AngleRange(double low, double high) { this(low, high, -1); }

    double width() { return high - low; }
    double mid() { return (low + high) * .5; }
    double at(double factor) { return lerp(low, high, factor); }
    double position(double angle) { return high == low ? .5 : (angle - low) / width(); }
    double yawPosition(double angle) {
        double t = Math.abs(wrap(angle - low)) / width();
        if (!Double.isFinite(t)) t = .5;
        return Math.abs(wrap(high - angle)) > Math.abs(wrap(high - low)) ? -t : t;
    }
    double clamp(double value) { return Math.clamp(value, low, high); }
    double clampYaw(double value) { return wrap(at(Math.clamp(yawPosition(value), 0, 1))); }
    AngleRange expand(double degrees) { return new AngleRange(low - degrees, high + degrees, corners); }
    AngleRange radius(double degrees) { return new AngleRange(mid() - degrees, mid() + degrees, corners); }
    boolean contains(double v) { return v >= low && v <= high; }

    static double delta(double from, double to) {
        double d = wrap(to - from);
        return d == -180 ? 180 : d;
    }

    static AngleRange yaw(double a, double b) {
        a %= 360;
        b %= 360;
        if (a < 0) a += 360;
        if (b < 0) b += 360;
        if (Math.abs(a - b) > 180) {
            if (a < b) a += 360;
            else b += 360;
        }
        return new AngleRange(Math.min(a, b), Math.max(a, b));
    }

    static AngleRange yaw(Vec3d from, Box b) {
        double[] angles = new double[4];
        int pair = 0;
        double longest = 0;
        for (int i = 0; i < 4; i++) {
            double x = (i < 2 ? b.minX : b.maxX) - from.x;
            double z = (i == 0 || i == 3 ? b.minZ : b.maxZ) - from.z;
            angles[i] = Math.toDegrees(Math.atan2(z, x));
        }
        for (int i = 0; i < 4; i++) {
            for (int j = i + 1; j < 4; j++) {
                double distance = Math.abs(wrap(angles[i] - angles[j]));
                if (distance > longest) {
                    longest = distance;
                    pair = i << 4 | j;
                }
            }
        }
        AngleRange range = yaw(angles[pair >> 4] - 90, angles[pair & 15] - 90);
        return new AngleRange(range.low, range.high, pair);
    }

    static AngleRange pitch(Vec3d from, Box b) {
        double lo = 1000, hi = -1000;
        int a = 0, c = 0;
        for (int i = 0; i < 8; i++) {
            double x = ((i & 3) < 2 ? b.minX : b.maxX) - from.x;
            double y = (i < 4 ? b.minY : b.maxY) - from.y;
            double z = ((i & 3) == 0 || (i & 3) == 3 ? b.minZ : b.maxZ) - from.z;
            double pitch = -Math.toDegrees(Math.atan2(y, Math.sqrt(x * x + z * z)));
            if (pitch < lo) { lo = pitch; a = i; }
            if (pitch > hi) { hi = pitch; c = i; }
        }
        return new AngleRange(lo, hi, a << 4 | c);
    }

    /** The second endpoint is scored again against the first winner, excluding duplicate values. */
    static AngleRange overlap(List<AngleRange> bounds, double pitch) {
        double first = bestEndpoint(bounds, pitch, pitch, false);
        double second = bestEndpoint(bounds, first, pitch, true);
        return new AngleRange(Math.min(first, second), Math.max(first, second));
    }

    private static double bestEndpoint(List<AngleRange> bounds, double center, double fallback, boolean skipEqual) {
        int best = -1;
        double result = fallback;
        for (int i = 0; i < bounds.size() * 2; i++) {
            AngleRange r = bounds.get(i / 2);
            double v = i % 2 == 0 ? r.low : r.high;
            if (skipEqual && v == center) continue;
            int count = 0;
            for (AngleRange b : bounds) if (b.contains(v)) count++;
            if (count > best || count == best && Math.abs(v - center) < Math.abs(result - center)) {
                result = v;
                best = count;
            }
        }
        return result;
    }
}
