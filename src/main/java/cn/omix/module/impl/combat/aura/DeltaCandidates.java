package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.Parameter.Range;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Vec3d;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** The disk, hit counts and last two unsnapped rotations belong to one node, across target switches. */
final class DeltaCandidates {
    private static final class Offset {
        final float y, p, deviation;
        int hits;

        Offset(float y, float p) {
            this.y = y;
            this.p = p;
            deviation = (float) Math.sqrt(y * y + p * p);
        }
    }

    private final Node n;
    private final boolean polar;
    private final Offset[] disk, hits;
    private Offset delta;
    private Plane previous, last;
    private double polarYaw = 10, lastOutlier = Double.NaN;
    private int delay, sinceReset;

    DeltaCandidates(Node n) {
        this.n = n;
        polar = n.kind == NodeKind.POLAR_TEST;
        float radius = (float) (polar ? n.number("Radius") : n.range("Inner radius").high());
        disk = new Offset[1 + n.integer("Samples")];
        hits = new Offset[disk.length];
        delta = disk[0] = new Offset(0, 0);
        for (int i = 1; i < disk.length; i++) {
            double theta = 2 * Math.PI * random(), r = Math.sqrt(random());
            disk[i] = new Offset((float) (r * Math.cos(theta)) * radius, (float) (r * Math.sin(theta)) * radius);
        }
        if (!polar) delay = ticks(n.range("Outlier delay"));
    }

    Angle apply(AimFrame f, Aim aim) {
        Angle a = aim.angle(), start = f.start(), goal = aim.goal();
        Target target = aim.target();
        if (!polar && last == null) {
            String type = n.text("Random type");
            float y = (float) a.yaw() + Randomize.noise(type, 2, a.pitch());
            float p = (float) a.pitch() + Randomize.noise(type, 2, y);
            last = new Plane(y, p);
            return advancedResult(f, aim, y, p);
        }

        Trace trace = new Trace(f, target);
        MouseSensitivity mouse = new MouseSensitivity(f);
        Angle raw = mouse.fix(start, goal);
        boolean on = trace.living(raw, f.reach());
        if (!polar && n.flag("Reduced rotate") && chance(n.integer("Reduce chance %"))) {
            boolean aligned = Math.abs(a.yaw() - start.yaw()) < 5 && Math.abs(a.pitch() - start.pitch()) < 5;
            if (on ? trace.selected(start, f.reach()) : aligned || trace.selected(start, 200)) {
                previous = last;
                last = new Plane(start.yaw(), start.pitch());
                return start;
            }
        }
        if (on && (polar || n.flag("Smart rotate")) && target.hurtTime() > 3 && Trace.reduceSprint(f, target, raw.yaw())) on = false;
        if (polar && Math.abs(wrap(polarYaw - goal.yaw())) > n.number("Turn threshold")) on = false;
        int count = 0;
        if (on) {
            for (Offset d : disk) {
                Angle ray = mouse.fix(start, a.add(d.y, d.p));
                if (trace.living(ray, polar ? 3 : f.reach())) hits[count++] = d;
            }
        }
        Offset[] pool = count == 0 ? disk : hits;
        if (count == 0) count = disk.length;
        if (polar) {
            polarYaw = goal.yaw();
            return polar(pool, count, start, a);
        }

        delta = rank(pool, count, (float) a.yaw(), (float) a.pitch());
        delta.hits++;
        previous = last;
        last = new Plane((float) a.yaw() + delta.y, (float) a.pitch() + delta.p);
        double pitch = last.y();
        sinceReset++;
        if (!on && n.flag("Pitch outliers") && sinceReset > delay) {
            delay = ticks(n.range("Outlier delay"));
            sinceReset = 0;
            AngleRange range = AngleRange.pitch(f.eye(), target.box().expand(.1f));
            double lo = Math.max(-90, range.low() - outlier()), hi = Math.min(90, range.high() + outlier());
            pitch = Math.abs(pitch - lo) < Math.abs(pitch - hi) ? lo : hi;
        }
        return advancedResult(f, aim, last.x(), pitch);
    }

    private static Angle advancedResult(AimFrame f, Aim aim, double y, double p) {
        Vec3d d = aim.point().subtract(f.eye());
        if (d.x != 0 || d.z != 0) return new Angle(y, p);
        return new Angle(aim.angle().yaw(), d.y == 0 ? aim.angle().pitch() : p);
    }

    private double outlier() {
        Range bounds = n.range("Outlier degrees");
        double value = sample(bounds);
        if (n.flag("Avoid repeat outliers") && bounds.low() != bounds.high()) {
            for (int i = 0; i < 30 && value == lastOutlier; i++) value = sample(bounds);
        }
        return lastOutlier = value;
    }

    private static Angle polar(Offset[] pool, int count, Angle start, Angle a) {
        Offset winner = pool[0];
        double best = -1;
        for (int i = 0; i < count; i++) {
            Offset c = pool[i];
            double dist = distance2d((float) a.yaw() + c.y, (float) a.pitch() + c.p, start.yaw(), start.pitch());
            double score = 1 - Math.min(dist, 20) / 20;
            if (score >= best) {
                best = score;
                winner = c;
            }
        }
        return a.add(winner.y, winner.p);
    }

    /** Compare the six successive filters lexicographically, preserving the original stable sort on ties. */
    private Offset rank(Offset[] pool, int count, float y, float p) {
        double radius = n.range("Inner radius").low(), minY = n.number("Min yaw offset"), minP = n.number("Min pitch offset");
        double maxY = n.number("Max yaw step"), maxP = n.number("Max pitch step");
        double minStep = n.number("Min step"), minAngle = 180 - n.number("Max turn");
        Range changeY = n.range("Yaw change"), changeP = n.range("Pitch change");
        Offset winner = pool[0];
        int bestLevel = 6;
        double bestScore = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            Offset c = pool[i];
            float nextY = y + c.y, nextP = p + c.p;
            double dist = distance2d(nextY, nextP, last.x(), last.y());
            int level = 5;
            double score = c.hits;
            if (c.deviation >= radius) {
                boolean threshold = Math.abs(c.y) > minY && Math.abs(c.p) > minP;
                double dy = Math.abs((double) c.y - delta.y), dp = Math.abs((double) c.p - delta.p);
                if (dist > minStep && within(dy, changeY, 1.4) && within(dp, changeP, 1.4)) {
                    float angle = angle(nextY, nextP, dist);
                    if (threshold && angle > minAngle && within(dy, changeY, 1) && within(dp, changeP, 1)) {
                        // The plus signs in this test are intentional. The distance test uses the actual next rotation.
                        level = Math.abs(last.x() - y + c.y) < maxY && Math.abs(last.y() - p + c.p) < maxP ? 0 : 1;
                        score = dist;
                    } else {
                        level = threshold ? 2 : 3;
                        score = 180f - angle;
                    }
                } else if (threshold) {
                    level = 4;
                    score = dist;
                }
            }
            if (level < bestLevel || level == bestLevel && score < bestScore) {
                bestLevel = level;
                bestScore = score;
                winner = c;
            }
        }
        return winner;
    }

    private static boolean within(double d, Range r, double scale) {
        return d > r.low() && d < r.high() * scale;
    }

    private float angle(float y, float p, double b) {
        if (previous == null || b < .25) return 0;
        double a = distance2d(last.x(), last.y(), previous.x(), previous.y());
        double c = distance2d(y, p, previous.x(), previous.y());
        return (float) interiorAngle(a, b, c);
    }
}
