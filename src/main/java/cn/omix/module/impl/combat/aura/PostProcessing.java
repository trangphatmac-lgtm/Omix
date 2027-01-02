package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

final class PostProcessing {
    private double yawPhase = random() * 6, pitchPhase = random() * 6;
    private int variance, remaining, holdDuration;
    private boolean holding;
    private final MissWindow horizontal = new MissWindow(), vertical = new MissWindow();

    Aim apply(Node n, AimFrame f, Aim aim, MotionHistory history, Aim reference, Noise2 feedback) {
        Angle a = aim.angle(), start = f.start();
        Angle result = switch (n.kind) {
            case GCD -> {
                int bound = (int) (n.number("Yaw variance") / f.gcd());
                if (bound > 0) {
                    int extra = 1 + (int) (random() * bound);
                    if (random() < .5) extra = -extra;
                    variance = extra == variance ? -extra : extra;
                    a = a.add(variance * f.gcd(), 0);
                }
                yield switch (n.text("Rounding")) {
                    case "Augustus" -> new MouseSensitivity(f).fix(start, a);
                    case "Augustus default" -> new MouseSensitivity(f).defaultFix(start, a);
                    case "Truncate" -> f.quantize(a, true);
                    default -> f.quantize(a, false);
                };
            }
            case LIMIT -> n.flag("Stop inside") && aim.target().box().contains(f.eye()) ? start
                    : start.limit(a, n.number("Max yaw"), n.number("Max pitch"));
            case FIX -> fix(n, f, aim, history, reference, feedback);
            case OFFSET -> {
                yawPhase += n.number("Yaw speed");
                pitchPhase += n.number("Pitch speed");
                Parameter.Range yr = n.range("Yaw offset"), pr = n.range("Pitch offset");
                yield a.add(lerp(yr.low(), yr.high(), .5 + .5 * Math.sin(yawPhase)),
                        lerp(pr.low(), pr.high(), .5 + .5 * Math.sin(pitchPhase)));
            }
            case PITCH_WAVE -> n.flag("Only off target") && new Trace(f, aim.target()).living(aim.goal(), 6) ? a :
                    a.add(0, Math.sin(Math.toRadians(a.dy(aim.goal()) * n.number("Frequency"))) * n.number("Amplitude"));
            case OVERSHOOT -> a.add(horizontal.apply(n, start.dy(a), "Yaw miss"), vertical.apply(n, start.dp(a), "Pitch miss"));
            case SILENCE -> {
                if (remaining == 0) {
                    holding = holdDuration != 0 && !holding;
                    holdDuration = remaining = ticks(n.range(holding ? "Hold ticks" : "Active ticks"));
                }
                double amount = holding && (n.flag("Allow off target") || f.hits(aim.target(), start))
                        ? n.number("Strength") * (1 - n.number("Fade") * remaining / holdDuration) : 0;
                remaining--;
                yield a.blend(start, amount, amount);
            }
            default -> throw new IllegalArgumentException(n.kind.name());
        };
        return aim.with(result);
    }

    private static Angle fix(Node n, AimFrame f, Aim aim, MotionHistory history, Aim reference, Noise2 feedback) {
        Angle input = aim.angle(), start = f.start(), best = reference.goal();
        Target t = aim.target();
        if ("None".equals(n.text("Mode")) || !chance(n.integer("Chance %"))) return input;
        if ("OnlyWhenNeed".equals(n.text("Mode")) && t.hurtTime() > 2 && !Trace.reduceSprint(f, t, start.yaw())) return input;
        if (f.eye().distanceTo(reference.point()) > f.reach()
                && f.eye().distanceTo(clamp(f.eye(), t.box().expand(.1f))) > f.reach()) return input;

        Trace trace = new Trace(f, t);
        if (trace.living(input, f.reach())) return input;
        Trace.Body far = trace.hit(input, 6), goal = trace.hit(best, 6);
        if (far == null || !far.living() || goal == null || far.id() != goal.id()) return input;

        double max = sample(n.range("Max reach"));
        Box box = playerBox(t.feet(), .1f);
        AngleRange yaw = AngleRange.yaw(f.eye(), box), pitch = AngleRange.pitch(f.eye(), box);
        double x = yaw.yawPosition(start.yaw()), y = pitch.position(start.pitch());
        double x2 = yaw.yawPosition(best.yaw()), y2 = pitch.position(best.pitch());
        MouseSensitivity mouse = new MouseSensitivity(f);
        Angle last = null, previous = null;
        for (int i = 0; i <= 50; i++) {
            double u = i / 50.0;
            Angle projected = new Angle(wrap(yaw.at(lerp(x, x2, u))), pitch.at(lerp(y, y2, u)));
            Angle candidate = mouse.fix(start, projected);
            Trace.Body hit = trace.hit(candidate, 3);
            if (hit == null || !hit.living()) continue;
            Vec3d contact = f.ray(hit.box(), f.eye(), candidate, 3);
            if (contact == null || f.eye().distanceTo(contact) > max) continue;
            if (last == null) {
                for (int k = history.now(); k >= history.oldest(); k--) {
                    Angle a = history.frame(k).start();
                    if (last == null) {
                        if (!a.equals(candidate)) last = a;
                    } else if (!last.equals(a)) {
                        previous = a;
                        break;
                    }
                }
                if (last == null) last = start;
                if (previous == null) previous = history.previous();
            }
            double angle = interiorAngle(distance2d(last.yaw(), last.pitch(), previous.yaw(), previous.pitch()),
                    distance2d(last.yaw(), last.pitch(), candidate.yaw(), candidate.pitch()),
                    distance2d(previous.yaw(), previous.pitch(), candidate.yaw(), candidate.pitch()));
            if (angle != 0 && angle < n.number("Min angle")) continue;
            double dy = candidate.dy(best), dp = candidate.dp(best);
            // RotationUtil tests the pitch minimum even with None or Combined selected.
            if (Math.abs(dp) < n.number("Min pitch")
                    || "Separate".equals(n.text("Min distance")) && Math.abs(dy) < n.number("Min yaw")
                    || "Combined".equals(n.text("Min distance")) && Math.hypot(dy, dp) < n.number("Min combined")) continue;
            if (feedback != null) feedback.overridePitch(candidate.pitch());
            return candidate;
        }
        return input;
    }

    private static final class MissWindow {
        private double[] errors;
        private double sum, limit;
        private int index, suppress;

        double apply(Node n, double delta, String name) {
            if (suppress > 0) {
                suppress--;
                return 0;
            }
            if (errors == null) {
                errors = new double[n.integer("Buffer size")];
                limit = sample(n.range("Max miss"));
            }
            double error = delta * sample(n.range(name));
            sum += error - errors[index];
            errors[index] = error;
            index = (index + 1) % errors.length;
            if (Math.abs(sum) <= limit) return error;
            errors = null;
            sum = index = 0;
            suppress = n.integer("Suppress ticks");
            return 0;
        }
    }
}
