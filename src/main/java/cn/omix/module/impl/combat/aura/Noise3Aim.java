package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.Noise3Settings.Mode;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.concurrent.ThreadLocalRandom;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** One independently weighted point selection method in a Noise3 axis group. */
final class Noise3Aim {
    record Context(AimFrame frame, Vec3d eye, Box box, Vec3d closest, boolean vertical, boolean first,
                   double current, double lastGoal, AngleRange expanded, AngleRange exact, HitSurface surface,
                   Noise3Pitch future, Ticker global, int tick) {
        double position(AngleRange r, double v) { return vertical ? r.position(v) : r.yawPosition(v); }
        boolean inside(double v) {
            double f = position(expanded, v);
            return f >= 0 && f <= 1;
        }
        double best() {
            Vec3d d = closest.subtract(eye);
            return vertical ? -Math.toDegrees(Math.atan2(d.y, d.horizontalLength())) : Math.toDegrees(Math.atan2(d.z, d.x)) - 90;
        }
    }

    static final class Ticker {
        private final Noise3Samples s;
        private final String p;
        private int remaining, lastTick, duration, elapsed;

        Ticker(Noise3Samples s, String prefix) {
            this.s = s;
            p = prefix;
        }

        void tick(int now) {
            if (remaining == 0) {
                lastTick = now;
                remaining = s.integer(p + "Regeneration");
                elapsed = 0;
                duration = s.node.flag(p + "Sync interpolation") ? remaining : s.integer(p + "Interpolation");
            }
            remaining--;
            elapsed++;
        }
    }

    private final Mode mode;
    private final Noise3Samples s;
    private final Node n;
    private final String p;
    final boolean restricted;
    private double phase, edge;
    private final Ticker local;
    private final Esound esound;
    private final RangeAim range;
    private int nextUpdate;
    private double oldRatio, newRatio;

    Noise3Aim(Noise3Samples samples, String axis, Mode mode) {
        this.mode = mode;
        s = samples;
        n = s.node;
        p = axis + " " + mode.label + " ";
        restricted = mode != Mode.POINT && n.flag(p + "Restrict surface");
        if (mode == Mode.NEAREST) edge = s.decimal(p + "Edge threshold");
        local = mode == Mode.RANDOM ? new Ticker(s, p) : null;
        esound = mode == Mode.ESOUND ? new Esound() : null;
        range = mode == Mode.RANGE ? new RangeAim() : null;
    }

    void resetCircle(float position, float angle) {
        if (mode != Mode.CIRCLE) return;
        phase = angle;
        s.reset(p + "Radius", position);
        s.reset(p + "Angle rate", position);
        s.reset(p + "Center variance", position);
    }

    private AngleRange bounds(Context c, boolean expanded) {
        AngleRange original = expanded ? c.expanded : c.exact;
        return restricted && mode.limiter() ? c.surface.restrict(n, p, c.vertical, original) : original;
    }

    private void advance() {
        switch (mode) {
            case POINT -> {
                s.step(p + "X variance");
                s.step(p + "Z variance");
            }
            case CIRCLE -> {
                s.step(p + "Radius");
                s.step(p + "Center variance");
                phase += Math.toRadians(s.stepped(p + "Angle rate"));
            }
            case INTERVAL, NOISE -> s.step(p + "Variance");
            default -> { }
        }
    }

    void contribute(Context c, double silence, double held, boolean keepTicking, HitSurface.Weighted mean) {
        double weight = s.stepped(p + "Strength");
        if (weight == 0) return;
        if (silence == 0 || keepTicking) advance();
        double angle = switch (mode) {
            case BEST -> best(c);
            case MID -> point(c, c.expanded.mid());
            case NEAREST -> nearest(c, c.current);
            case GOAL -> nearest(c, c.lastGoal);
            case POINT -> {
                double x = s.variance(p + "X variance", .5, .5), z = s.variance(p + "Z variance", .5, .5);
                Vec3d d = inside(c.box, x, 0, z).subtract(c.eye);
                yield Math.toDegrees(Math.atan2(d.z, d.x)) - 90;
            }
            case NOISE -> bounds(c, true).at(s.variance(p + "Variance", .5, .5));
            case FUTURE -> point(c, c.future.future);
            case INTERVAL -> point(c, c.future.interval.at(s.variance(p + "Variance", .5, .5)));
            case NOOB -> point(c, c.future.noob);
            case ESOUND -> esound.angle(c, bounds(c, true));
            case CIRCLE -> {
                double center = s.variance(p + "Center variance", 0, .5);
                double radius = s.interval(p + "Radius");
                yield bounds(c, true).at(.5 + radius * (c.vertical ? Math.sin(phase) : Math.cos(phase)) - center);
            }
            case RANDOM -> randomPoint(c);
            case RANGE -> point(c, range.angle(c));
        };
        if (!Double.isFinite(angle)) return;
        mean.add(c.vertical ? angle : wrap(angle), weight * (1 - silence));
        if (silence > 0) mean.add(held, weight * silence);
    }

    private double best(Context c) {
        double value = point(c, c.best());
        if (n.flag(p + "Avoid corner") && (c.vertical ? value != 0 : Math.abs(Math.IEEEremainder(value, 90)) <= 1e-4))
            return Double.NaN;
        return value;
    }

    private double point(Context c, double v) {
        return restricted ? c.surface.clampPoint(c.vertical, c.expanded, v) : v;
    }

    private double nearest(Context c, double angle) {
        AngleRange r = bounds(c, n.flag(p + "Expand box"));
        double position = c.position(r, angle);
        if (mode == Mode.NEAREST && n.flag(p + "Disable near edge") && (position < edge || position > 1 - edge)) {
            edge = s.decimal(p + "Edge threshold");
            return Double.NaN;
        }
        if (position >= 0 && position <= 1) return angle;
        if (c.vertical) return r.clamp(angle);
        return Math.abs(wrap(r.low() - angle)) > Math.abs(wrap(r.high() - angle)) ? r.high() : r.low();
    }

    private double randomPoint(Context c) {
        local.tick(c.tick);
        Ticker clock = n.flag(p + "Global ticker") ? c.global : local;
        if (nextUpdate <= clock.lastTick || nextUpdate > c.tick) {
            oldRatio = newRatio;
            newRatio = random();
            nextUpdate = clock.lastTick + 1;
        }
        double ratio = lerp(oldRatio, newRatio, Math.min((double) clock.elapsed / clock.duration, 1));
        return bounds(c, true).at(ratio);
    }

    private final class Esound {
        private double ratio = .5, start;
        private int duration = 6, interval = 1003, elapsed, step;
        private boolean locked;

        double angle(Context c, AngleRange r) {
            double t = c.position(r, c.current);
            elapsed++;
            if (locked && (t < 0 || t > 1) || elapsed > interval) {
                ratio = c.vertical ? jitter(.1) : t < .1 ? .7 + random() * .15 : t > .9 ? .15 + random() * .15 : .5 + jitter(.35);
                locked = false;
                start = c.current;
                elapsed = step = 0;
                interval = ThreadLocalRandom.current().nextInt(1003, 1006);
                duration = ThreadLocalRandom.current().nextInt(4, 8);
            }
            if (!locked) {
                double target = c.vertical ? r.at(r.position(c.best()) + ratio) : r.at(ratio);
                double error = c.current - c.expanded.at(ratio);
                double difference = Math.abs(c.vertical ? error : wrap(error));
                if (difference > n.number(p + "Lock tolerance") && elapsed <= duration + 2) {
                    if (step >= duration) return target;
                    double factor = (double) ++step / duration;
                    return c.vertical ? lerp(start, target, factor) : wrap(start + wrap(target - start) * factor);
                }
                locked = true;
                elapsed = 1000;
            }
            return c.current;
        }
    }

    private final class RangeAim {
        private final double threshold = s.decimal(p + "Distance");
        private final int missLimit = s.integer(p + "Ticks off target");
        private int reaim, misses;
        private double lastDistance, cached;

        double angle(Context c) {
            double distance = c.eye.distanceTo(c.closest);
            if (reaim > 0) reaim--;
            boolean refresh = c.first || reaim <= 0;
            if (!refresh && threshold < lastDistance && threshold > distance) {
                reaim = s.integer(p + "Tick offset");
                refresh = true;
            }
            if (!refresh && distance <= 3) {
                Vec3d d = c.closest.subtract(c.eye);
                double yaw = Math.toDegrees(Math.atan2(d.z, d.x)) - 90;
                Vec3d hit = c.frame.ray(c.box, c.eye, new Angle(yaw, c.lastGoal), 3);
                misses = hit == null ? misses + 1 : 0;
            } else misses = 0;
            if (refresh || misses >= missLimit) {
                misses = 0;
                reaim = s.integer(p + "Reaim anyway");
                cached = (float) (c.best() + s.decimal(p + "Rotation offset"));
            }
            lastDistance = distance;
            return cached;
        }
    }
}
