package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

import static cn.omix.module.impl.combat.aura.AimFrame.*;
import static cn.omix.module.impl.combat.aura.Noise3Settings.*;

/** Combine the currently visible and predicted hitboxes, independently for each axis. */
final class Noise3Points {
    private final Noise3Samples s;
    private final Node n;
    private final Axis yaw, pitch, predYaw, predPitch;
    private final Silence global;
    private final Noise3Aim.Ticker ticker;
    private final Noise3Pitch future;
    private Angle last;
    private boolean first;

    Noise3Points(Noise3Samples samples) {
        s = samples;
        n = s.node;
        yaw = new Axis(YAW, false, false);
        pitch = new Axis(PITCH, true, false);
        predYaw = new Axis(PRED_YAW, false, true);
        predPitch = new Axis(PRED_PITCH, true, true);
        global = new Silence(GLOBAL, true);
        ticker = new Noise3Aim.Ticker(s, GLOBAL + " ");
        future = new Noise3Pitch(s);
    }

    void reset(Angle current) {
        last = current;
        first = true;
        future.reset();
        global.reset();
        float phase = (float) jitter(5), angle = (float) jitter(Math.PI);
        for (Axis a : List.of(yaw, predYaw, pitch, predPitch)) {
            a.held = a.vertical ? current.pitch() : current.yaw();
            a.silence.reset();
            for (Noise3Aim mode : a.modes) mode.resetCircle(phase, angle);
        }
    }

    Angle select(MotionHistory h, Aim input, Noise3Prediction prediction) {
        AimFrame f = h.frame();
        Target t = input.target();
        double distance = Noise3Prediction.minDistance(h, t, 4);
        if (pitch.needsFuture) future.update(h, t, last.pitch(), distance);
        boolean fast = Math.abs(prediction.yaw.rate()) > n.number("Yaw fast threshold")
                || Math.abs(prediction.pitch.rate()) > n.number("Pitch fast threshold");
        global.advance(0);
        ticker.tick(h.now());
        HitSurface current = yaw.restrict || pitch.restrict ? HitSurface.sample(f, t, f.eye(), t.box().expand(.1f)) : null;
        Vec3d predictedEye = prediction.pitch.player().add(0, f.eyeHeight(), 0);
        HitSurface predicted = null;
        if (predYaw.restrict || predPitch.restrict) {
            if (current != null && predictedEye.equals(f.eye()) && prediction.pitch.target().equals(t.feet())) predicted = current;
            else predicted = HitSurface.sample(f, t, predictedEye, t.at(prediction.pitch.target(), true));
        }
        HitSurface.Weighted y = new HitSurface.Weighted(false), p = new HitSurface.Weighted(true);
        yaw.add(h, t, f.eye(), t.feet(), current, fast, distance, y);
        predYaw.add(h, t, prediction.yaw.player().add(0, f.eyeHeight(), 0), prediction.yaw.target(), predicted, fast, distance, y);
        pitch.add(h, t, f.eye(), t.feet(), current, fast, distance, p);
        predPitch.add(h, t, predictedEye, prediction.pitch.target(), predicted, fast, distance, p);
        first = false;
        Angle point = new Angle(wrap(y.result(input.angle().yaw())), p.result(input.angle().pitch()));
        if (n.flag("Smart aim")) point = HitSurface.avoidBlock(f, t, point);
        if (!point.finite()) point = f.start();
        s.step("Yaw Offset");
        s.step("Pitch Offset");
        last = new Angle(wrap(point.yaw() + s.strength("Yaw Offset", 0)), point.pitch() + s.strength("Pitch Offset", 0));
        if (yaw.factor == 0) yaw.held = last.yaw();
        if (predYaw.factor == 0) predYaw.held = last.yaw();
        if (pitch.factor == 0) pitch.held = last.pitch();
        if (predPitch.factor == 0) predPitch.held = last.pitch();
        return last;
    }

    private final class Axis {
        final List<Noise3Aim> modes = new ArrayList<>();
        final String boundsPrefix;
        final boolean vertical, predicted;
        final Silence silence;
        boolean restrict, needsFuture;
        double held, factor;

        Axis(String name, boolean vertical, boolean predicted) {
            boundsPrefix = (vertical ? PITCH : YAW) + " ";
            this.vertical = vertical;
            this.predicted = predicted;
            silence = new Silence(name, false);
            for (Mode mode : Mode.values()) {
                if (!mode.supports(vertical, predicted) || n.range(name + " " + mode.label + " Strength").high() == 0) continue;
                Noise3Aim aim = new Noise3Aim(s, name, mode);
                modes.add(aim);
                restrict |= aim.restricted;
                needsFuture |= mode == Mode.FUTURE || mode == Mode.INTERVAL || mode == Mode.NOOB;
            }
        }

        void add(MotionHistory h, Target t, Vec3d eye, Vec3d pos, HitSurface surface,
                 boolean fast, double distance, HitSurface.Weighted mean) {
            if (modes.isEmpty()) return;
            AimFrame f = h.frame();
            Box box = t.at(pos, true), small = t.at(pos, false);
            AngleRange expanded = vertical ? AngleRange.pitch(eye, box) : AngleRange.yaw(eye, box);
            AngleRange exact = vertical ? AngleRange.pitch(predicted ? f.eye() : eye, small) : AngleRange.yaw(eye, small);
            if (distance > 3.1 && n.flag(boundsPrefix + "Out of reach size")) {
                expanded = exact = expanded.radius(n.number(boundsPrefix + "Outside size") * .5);
            } else if (n.flag(boundsPrefix + "Constant bounds")) {
                expanded = exact = expanded.radius(n.number(boundsPrefix + "Size") * .5);
            }
            double current = vertical ? f.start().pitch() : wrap(f.start().yaw());
            double goal = vertical ? last.pitch() : last.yaw();
            Noise3Aim.Context c = new Noise3Aim.Context(f, eye, box, clamp(eye, box), vertical, first, current, goal,
                    expanded, exact, surface, future, ticker, h.now());
            factor = silence.advance(global.value);
            if (fast || factor > 0 && !silence.offTarget && (!c.inside(goal) || !c.inside(held))) factor = 0;
            for (Noise3Aim mode : modes) mode.contribute(c, factor, held, silence.ticking, mean);
        }
    }

    private final class Silence {
        final String p;
        final boolean enabled, sync, ticking, offTarget;
        private boolean active;
        private int ticks, duration;
        private double decrease, strength, value;

        Silence(String name, boolean common) {
            p = name + " ";
            enabled = common || n.flag(p + "Silence");
            sync = !common && n.flag(p + "Sync silence");
            String source = sync ? GLOBAL + " " : p;
            ticking = n.flag(source + "Keep ticking");
            offTarget = n.flag(source + "Silent off target");
        }

        void reset() {
            ticks = Math.max(2, s.integer(p + "Loud interval"));
            strength = value = 0;
            active = false;
        }

        double advance(double shared) {
            if (!enabled) return 0;
            if (sync) return shared;
            if (ticks > 0) ticks--;
            if (ticks == 0) {
                active = !active;
                if (!active) {
                    ticks = s.integer(p + "Loud interval");
                    active = ticks == 0;
                }
                if (active) {
                    duration = ticks = s.integer(p + "Silent interval");
                    decrease = s.decimal(p + "Silence decrease");
                    strength = s.decimal(p + "Silence strength");
                }
            }
            value = active ? (1 - (double) ticks / duration * decrease) * strength : 0;
            return value;
        }
    }
}
