package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import java.security.SecureRandom;
import java.util.concurrent.ThreadLocalRandom;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Randomizers applied after the path has chosen its angular step. */
final class Randomize {
    private static final SecureRandom SECURE = new SecureRandom();
    private double phase;
    private DeltaCandidates candidates;

    Aim apply(Node n, AimFrame f, Aim aim) {
        Angle result = switch (n.kind) {
            case NONE -> aim.angle();
            case LEGIT_TEST -> f.camera();
            case BASIC, DOUBLED, ONLY_ROTATION, HYBRID -> offsets(n, f, aim);
            case CIRCLE -> circle(n, f, aim);
            case ADVANCED, POLAR_TEST -> {
                if (candidates == null) candidates = new DeltaCandidates(n);
                yield candidates.apply(f, aim);
            }
            default -> throw new IllegalArgumentException(n.kind.name());
        };
        return aim.with(result);
    }

    private Angle offsets(Node n, AimFrame f, Aim aim) {
        Angle a = aim.angle();
        if (n.kind == NodeKind.ONLY_ROTATION) {
            double yaw = aim.yawLimit() < 0 ? n.number("Fallback limit") : aim.yawLimit();
            double pitch = aim.pitchLimit() < 0 ? n.number("Fallback limit") : aim.pitchLimit();
            if (Math.abs(f.start().dy(aim.goal())) <= yaw && Math.abs(f.start().dp(aim.goal())) <= pitch) return a;
        }
        String type = n.text("Random type");
        double strength = (float) n.number("Strength");
        float yaw = (float) a.yaw(), pitch = (float) a.pitch();
        if (n.kind == NodeKind.DOUBLED) {
            return new Angle(doubled(type, strength, yaw, pitch), doubled(type, strength, pitch, yaw));
        }
        float y = noise(type, strength, pitch);
        boolean hybrid = n.kind == NodeKind.HYBRID;
        float p = noise(type, strength, hybrid ? yaw : yaw + y);
        if (hybrid) {
            Trace trace = new Trace(f, aim.target());
            if (trace.hit(a, f.reach()) != null) {
                for (int i = 1; i < 10; i++) {
                    double dy = (double) y / i, dp = (double) p / i;
                    Angle candidate = new Angle((float) (yaw + dy), (float) (pitch + dp));
                    if (trace.hit(candidate, f.reach()) != null) return new Angle(yaw + (float) dy, pitch + (float) dp);
                }
                return a;
            }
        }
        return new Angle(yaw + y, pitch + p);
    }

    private static float doubled(String type, double strength, float angle, float other) {
        float a = noise(type, strength, other), b = noise(type, strength, other);
        float c = noise(type, strength, other), d = noise(type, strength, other);
        angle += secure(Math.min(a, b), Math.max(a, b));
        angle += secure(Math.min(c, d), Math.max(c, d));
        return angle;
    }

    private static float secure(double min, double max) {
        return min == max ? (float) min : (float) (min + SECURE.nextFloat() * (float) (max - min));
    }

    static float noise(String type, double strength, double other) {
        return switch (type) {
            case "Random" -> (float) ThreadLocalRandom.current().nextDouble(-strength, strength);
            case "SecureRandom" -> secure(-strength, strength);
            case "Gaussian" -> (float) (ThreadLocalRandom.current().nextGaussian() * strength);
            case "Intave" -> (float) ((float) (secure(1, 2) * strength) * Math.sin((float) other * Math.PI));
            default -> throw new IllegalArgumentException(type);
        };
    }

    private Angle circle(Node n, AimFrame f, Aim aim) {
        phase = phase > 360 ? 0 : phase + sample(n.range("Radians / tick"));
        double y = Math.sin(phase), p = Math.cos(phase);
        Trace trace = new Trace(f, aim.target());
        float yaw = (float) aim.angle().yaw(), pitch = (float) aim.angle().pitch();
        if (!trace.living(f.start().blend(aim.goal(), 1, 1), f.reach())) {
            double radius = n.number("Off target radius");
            return new Angle((float) (yaw + y * radius), (float) (pitch + p * radius));
        }
        MouseSensitivity mouse = new MouseSensitivity(f);
        int consecutive = 0;
        for (float r = (float) n.number("Radius"); r >= 0; r -= .1f) {
            Angle candidate = new Angle(yaw + (float) (y * r), pitch + (float) (p * r));
            if (trace.living(mouse.fix(f.start(), candidate), f.reach())) {
                if (++consecutive >= 2) return candidate;
            } else consecutive = 0;
        }
        return aim.angle();
    }
}
