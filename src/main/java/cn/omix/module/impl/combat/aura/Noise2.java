package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;

import static cn.omix.module.impl.combat.aura.AimFrame.*;
import static cn.omix.module.impl.combat.aura.AngleRange.delta;

/** BezierRotationEngine and BezierRotationStepper, one instance per Noise2 node. */
final class Noise2 {
    private static final double UNIT = .15;
    private final java.util.Random stepNoise = new java.util.Random();
    private Noise2Prediction prediction;
    private RecordedJitter recording;
    private Curve curve;
    private Plane offset;
    private double velocityYaw, velocityPitch, previousPitchFactor = .5;
    private float radiusPhase, yawPhase, pitchPhase;
    private int targetId;
    private double forcedPitch = Double.NaN;

    void overridePitch(double pitch) {
        curve = null;
        forcedPitch = pitch;
    }

    Aim solve(Node n, AimFrame f, Aim input, MotionHistory h) {
        Target target = input.target();
        // PlayerRotationHandler also resynchronizes the position (but not velocity) after output fixes.
        Angle current = new Angle(wrap(f.start().yaw()), f.start().pitch());
        if (prediction == null) {
            prediction = new Noise2Prediction(h.now());
            velocityYaw = delta(h.previous().yaw(), current.yaw()) / UNIT / 3;
            velocityPitch = h.previous().dp(current) / UNIT / 3;
            if (n.flag("Recorded mouse jitter") && !n.text("Recorded pattern").isBlank()) {
                recording = new RecordedJitter(n.text("Recorded pattern"));
            }
            targetId = target.id();
            radiusPhase = (float) jitter(100);
        }
        if (target.id() != targetId) {
            targetId = target.id();
            curve = null;
            offset = null;
            forcedPitch = Double.NaN;
            radiusPhase = (float) jitter(100);
        }
        AngleRange pitch = h.overlap(target, current.pitch());
        Noise2Prediction.Bounds bounds = prediction.update(n, h, target, current.yaw());
        if (!Double.isFinite(forcedPitch) && bounds.stationary() && (curve == null || curve.progress >= 1)) curve = Curve.stationary();
        yawPhase += n.number("Yaw offset speed %") * .002;
        pitchPhase += n.number("Pitch offset speed %") * .002;
        int duration = (int) Math.round(n.range("Lookahead").low());
        if (curve != null && curve.progress < 1 && random() >= .01) {
            curve.advance(Math.min(1, curve.progress + 1.0 / (duration + 1)));
        } else {
            curve = build(n, f, input, current, bounds, pitch, duration);
        }
        Angle result = step(n, current);
        if (recording != null) result = recording.apply(n, f, result);
        return input.selected(f, curve.stationary ? current : curve.end.angle(), result);
    }

    private Curve build(Node n, AimFrame f, Aim input, Angle current, Noise2Prediction.Bounds prediction,
                        AngleRange pitch, int duration) {
        Plane start = new Plane(current.yaw(), current.pitch());
        AngleRange yaw = prediction.yaw();
        double heading = 0;
        if (curve != null) {
            Plane at = curve.eval(curve.progress);
            Plane tangent = at.subtract(curve.eval(curve.previous));
            start = new Plane(wrap(at.x()), at.y());
            heading = Math.atan2(tangent.y(), tangent.x());
            if (!curve.stationary && prediction.widened() && Math.abs(wrap(curve.yaw.mid() - yaw.mid())) < 15) {
                Box expanded = input.target().box().expand(.1f);
                if (clamp(f.eye(), expanded).distanceTo(f.eye()) > 3) {
                    if (n.flag("Hold yaw out of reach")) yaw = curve.yaw;
                    if (n.flag("Hold pitch out of reach")) pitch = curve.pitch;
                }
            }
        }

        double span = Math.min(Math.abs(wrap(yaw.width())), pitch.width());
        double radius = span * lerp(.3, .8, Math.abs(Simplex.noise(radiusPhase, 0))) / 2;
        radiusPhase += .025f;
        double angle = heading + Math.toRadians(jitter(n.number("Aimpoint angle")));
        Plane next = new Plane(Math.cos(angle) * radius, Math.sin(angle) * radius);
        offset = offset == null ? next : offset.blend(next, sample(n.range("On target")));
        double yf = yaw.yawPosition(wrap(yaw.mid() + offset.x()));
        double pf = lerp(pitch.position(pitch.mid() + offset.y()), Math.clamp(pitch.position(start.y()), 0, 1), .2);
        double smoothed = lerp(pf, previousPitchFactor, .5);
        previousPitchFactor = pf;
        double goalYaw = wrap(yaw.at(yf)) + interpolate(n.range("Yaw offset"), Math.abs(Simplex.noise(yawPhase, 3.23f)));
        double goalPitch = pitch.at(smoothed) + interpolate(n.range("Pitch offset"), Math.abs(Simplex.noise(pitchPhase, -5.34f)));
        goalPitch = lerp(goalPitch, input.angle().pitch(), sample(n.range("Best pitch mix")));

        if (Double.isFinite(forcedPitch)) {
            goalPitch = forcedPitch;
            forcedPitch = Double.NaN;
        }
        Plane move = new Plane(delta(start.x(), wrap(goalYaw)), goalPitch - start.y());
        double bend = sample(n.range("Orthogonal scale")) * move.length() * (random() < .5 ? -1 : 1);
        double max = n.number("Max bend");
        Plane control = start.add(move.times(lerp(.4, .6, random()))).add(move.normal().times(Math.clamp(bend, -max, max)));
        return new Curve(start, control, start.add(move), n.flag("Ease out"), yaw, pitch, prediction.slope(), duration);
    }

    private static final class Curve {
        final Plane start, control, end;
        final boolean cubic, stationary;
        final AngleRange yaw, pitch;
        final double slope, increment;
        double previous, progress;

        Curve(Plane start, Plane control, Plane end, boolean cubic, AngleRange yaw, AngleRange pitch, double slope, int duration) {
            this.start = start;
            this.control = control;
            this.end = end;
            this.cubic = cubic;
            this.yaw = yaw;
            this.pitch = pitch;
            this.slope = slope;
            stationary = yaw == null;
            increment = 1.0 / (duration + 1);
            progress = stationary ? 0 : increment;
        }

        static Curve stationary() { return new Curve(Plane.ZERO, Plane.ZERO, Plane.ZERO, false, null, null, 0, 0); }
        void advance(double t) { previous = progress; progress = t; }

        Plane eval(double t) {
            if (stationary) return Plane.ZERO;
            Plane right = control.blend(end, t);
            Plane left = start.blend(control, t).blend(right, t);
            return cubic ? left.blend(right.blend(end, t), t) : left;
        }

        Angle closest(Angle current, boolean adapt) {
            double best = 1000, bestT = progress;
            Plane nearest = eval(Math.clamp(progress, 0, 1));
            for (double t = progress; t <= 1; t += .01) {
                Plane p = eval(t);
                double x = delta(current.yaw(), p.x()), y = current.pitch() - p.y();
                double d = x * x + y * y;
                if (d < best) {
                    best = d;
                    bestT = t;
                    nearest = p;
                }
            }
            if (adapt) advance(bestT + increment);
            return nearest.angle();
        }
    }

    private Angle step(Node n, Angle current) {
        Angle next = curve.closest(current, n.flag("Adapt curve"));
        Angle end = curve.end.angle();
        double y = current.yaw(), p = current.pitch();
        double signY = Math.signum(delta(y, next.yaw())), signP = Math.signum(next.pitch() - p);
        double speed = n.number("Aim speed %") / 100 * 8 + 2;
        double brake = speed * (.5 + n.number("Pre decel %") / 100 * 4);
        double post = 1 + n.number("Post decel %") / 100 * 4;
        boolean snappedY = false, snappedP = false;
        for (int i = 0; i < 3; i++) {
            double dy = curve.stationary ? 0 : delta(y, next.yaw()) / UNIT;
            double dp = curve.stationary ? 0 : (next.pitch() - p) / UNIT;
            double ey = curve.stationary ? 0 : delta(y, end.yaw()) / UNIT;
            double ep = curve.stationary ? 0 : (end.pitch() - p) / UNIT;
            if (Math.signum(ey) != Math.signum(dy)) ey = dy;
            if (Math.signum(ep) != Math.signum(dp)) ep = dp;
            double carry = Math.signum(curve.slope) == Math.signum(dy) ? Math.abs(curve.slope / UNIT / 3) : 0;
            double rateY = Math.min(carry + Math.sqrt(2) * Math.sqrt(brake * Math.abs(ey)), Math.abs(ey));
            double rateP = Math.min(Math.sqrt(2) * brake * Math.sqrt(Math.abs(ep) / (2 * brake - 1)), Math.abs(ep));
            double ay = accelerate(dy, velocityYaw, rateY, speed, post);
            double ap = accelerate(dp, velocityPitch, rateP, speed, post);
            if (!snappedY) {
                velocityYaw += ay;
                y = wrap(y + velocityYaw * UNIT);
                if (!curve.stationary && Math.signum(delta(y, next.yaw())) != signY && Math.signum(velocityYaw) == signY) {
                    y = next.yaw();
                    velocityYaw = carry * Math.signum(curve.slope);
                    snappedY = true;
                }
            }
            if (!snappedP) {
                velocityPitch += ap;
                p = Math.clamp(p + velocityPitch * UNIT, -90, 90);
                if (!curve.stationary && Math.signum(next.pitch() - p) != signP && Math.signum(velocityPitch) == signP) {
                    p = next.pitch();
                    velocityPitch = 0;
                    snappedP = true;
                }
            }
        }
        return new Angle(y, p);
    }

    private double accelerate(double remaining, double velocity, double rate, double speed, double post) {
        double direction = Math.signum(remaining);
        double cap = speed * (direction != Math.signum(velocity) ? post : 1) * (stepNoise.nextDouble() * .2 + .8);
        double difference = rate * direction - velocity;
        if ((Math.signum(difference) != direction || remaining == 0) && Math.signum(velocity) == direction) return difference;
        return Math.clamp(difference, -cap, cap);
    }
}
