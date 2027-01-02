package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Vec3d;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** UNoise3RotationEngine. Every instance owns its scheduler, caches, mouse and random clocks. */
final class Noise3 {
    private final Noise3Prediction prediction;
    private final Noise3Mouse mouse;
    private final Noise3Points points;
    private final boolean provided, debug;
    private int targetId, remaining;
    private Angle cached;
    private Vec3d lastPlayer, lastTarget;

    Noise3(Node n) {
        Noise3Samples samples = new Noise3Samples(n);
        prediction = new Noise3Prediction(samples);
        mouse = new Noise3Mouse(samples);
        points = new Noise3Points(samples);
        provided = n.text("Point selection").equals("Provided");
        debug = n.flag("Debug prediction");
    }

    Aim solve(AimFrame f, Aim input, MotionHistory h) {
        Target t = input.target();
        Angle start = new Angle(wrap(f.start().yaw()), f.start().pitch());
        Angle actual = mouse.actual();
        if (actual == null || t.id() != targetId || Math.abs(start.dy(actual)) > 1 || Math.abs(start.dp(actual)) > 1) {
            mouse.initialize(start, h.previous());
            points.reset(start);
            prediction.reset(h.now());
            cached = null;
            if (targetId != t.id()) lastPlayer = lastTarget = null;
            targetId = t.id();
        }
        prediction.update(h, t);
        if (debug) {
            Vec3d player = prediction.pitch.player(), target = prediction.pitch.target();
            if (lastPlayer != null) h.debug.add(new MotionHistory.Debug(t, lastTarget, target, lastPlayer, player));
            lastPlayer = player;
            lastTarget = target;
        }

        if (cached != null && prediction.deadline >= h.now() && remaining > 0) remaining--;
        else {
            if (provided) {
                cached = input.angle();
                points.reset(cached);
            } else cached = points.select(h, input, prediction);
            remaining = prediction.lookahead;
            mouse.clearCap();
        }

        Angle goal = cached;
        if (mouse.move(goal, prediction.yaw.rate(), !provided && prediction.lookahead > 0 ? remaining : -1)) {
            if (remaining > 0) prediction.force = true;
            remaining = 0;
            cached = null;
        }
        return input.selected(f, goal, mouse.actual());
    }
}
