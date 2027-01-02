package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.NoiseLayers.Layer;
import cn.omix.module.impl.combat.aura.NoiseLayers.Rate;
import cn.omix.module.impl.combat.aura.Parameter.Range;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import java.util.List;

import static cn.omix.module.impl.combat.aura.BlueprintPreset.after;
import static cn.omix.module.impl.combat.aura.NodeKind.*;
import static cn.omix.module.impl.combat.aura.Noise3Settings.*;
import static cn.omix.module.impl.combat.aura.NoiseLayers.Type.*;
import static cn.omix.module.impl.combat.aura.Pin.*;

/** A complete, editable Noise3 example. Each group feeds the same solver and mouse history. */
final class Noise3Preset {
    private final RotationGraph graph = new RotationGraph();

    RotationGraph create() {
        Node tick = graph.add(TICK, 0, 0);
        Node score = after(graph, tick, CANDIDATES, SCORE, CANDIDATES, 260, 0);
        score.set("Formula", "distance + fov / 110\n + health * 0.025 - current * 0.12");
        Node lock = after(graph, score, RANKED, LOCK, CANDIDATES, 520, 0);
        lock.set("Delay ticks", new Range(2, 4));
        lock.set("Margin", .16);
        Node best = after(graph, lock, TARGET, BEST, TARGET, 780, 0);
        best.set("Horizontal %", 78);
        best.set("Vertical %", 82);

        Node solver = after(graph, best, POINT, NOISE_3, SUBJECT, 1040, 0);
        motion(solver);
        forecast(solver);
        sources(graph.attach(solver, SOURCES, N3_SOURCES));
        axes(solver);

        Node fix = after(graph, solver, ROTATION, FIX, ROTATION, 1300, 0);
        Node minimum = graph.attach(fix, MINIMA, FIX_MINIMA);
        minimum.set("Min distance", "Combined");
        minimum.set("Min combined", .65);
        Node gcd = after(graph, fix, ROTATION, GCD, ROTATION, 1560, 0);
        after(graph, gcd, ROTATION, OUTPUT, ROTATION, 1820, 0);
        return graph;
    }

    private void motion(Node solver) {
        Node pitch = overshoot(solver, PITCH, .035, .7);
        Node yaw = overshoot(pitch, YAW, .065, 1.25);
        yaw.set("Apply to speed", true);
        Node sync = graph.attach(yaw, MOTION, N3_RESYNC);
        sync.set("Resync rate", new Range(.36, .62));
        sync.set("Resync on goal %", 85);
        sync.set("Resync recheck ticks", new Range(2, 4));
        sync.set("Resync delay ms", new Range(17, 50));

        Node smooth = graph.attach(sync, MOTION, N3_SMOOTH);
        smooth.set("Additional smoothing", true);
        smooth.set("Yaw smoothing", new Range(.22, .38));
        smooth.set("Pitch smoothing", new Range(.36, .52));
        Node jitter = graph.attach(smooth, MOTION, N3_DISTURBANCE);
        jitter.set("Disturbance", .085);
        jitter.set("Remove near noise %", 78);
        jitter.set("Recheck ticks", new Range(2, 5));
        layers(jitter, DISTURBANCE, sinus(2, 1.6), noise(5, 3, 7.5), noise(1, 12, 18));

        Node brake = graph.attach(jitter, MOTION, N3_DECEL);
        brake.set("Pre decel", new Range(.88, 1.06));
        brake.set("Post decel", new Range(1.12, 1.38));
        brake.set("Fast decel", new Range(1.7, 2.3));
        brake.set("Fast threshold", 12);
        layers(brake, POST_DECEL, sinus(3, .55), noise(2, 1.4, 2.8));

        Node speed = graph.attach(brake, MOTION, N3_SPEED);
        speed.set("Aim speed", new Range(16, 24));
        speed.set("Initial speed", new Range(24, 32));
        speed.set("Large speed", new Range(34, 45));
        speed.set("Large turn", 34);
        layers(speed, AIM_SPEED, sinus(4, .65), noise(3, 1.3, 3.8), sinus(1, 4.1));
        // The opening and large-turn speeds share a profile, each with its own sampler.
        layers(speed, INITIAL_SPEED, sinus(2, .85), noise(1, 2, 4));
        graph.connect(speed.input(INITIAL_SPEED).from(), LAYERS, speed, LARGE_SPEED);
    }

    private Node overshoot(Node next, String axis, double amount, double limit) {
        Node part = graph.attach(next, MOTION, N3_OVERSHOOT);
        part.set("Axis", axis);
        part.set("Miss strength", new Range(-amount, amount));
        part.set("Sharpness", 1.2);
        layers(part, MISS, sinus(2, 1.8), noise(3, 3.2, 6.4));
        Node buffer = graph.attach(part, BUFFER, N3_BUFFER);
        buffer.set("Absolute miss", true);
        buffer.set("Buffer size", 12);
        buffer.set("Max miss", new Range(limit, limit + .35));
        buffer.set("Suppress ticks", new Range(3, 6));
        return part;
    }

    private void forecast(Node solver) {
        Node filter = graph.attach(solver, FORECAST, N3_FILTER);
        filter.set("Filter angle", 18);
        filter.set("Instant filter angle", 14);
        filter.set("Yaw fast threshold", 3.5);
        filter.set("Pitch fast threshold", 2.5);
        Node error = graph.attach(filter, FORECAST, N3_FAILURE);
        error.set("Apply split fail ticks", true);
        error.set("Player fail ticks", new Range(-1, 0));
        error.set("Target fail ticks", new Range(0, 1));
        Node offsets = graph.attach(error, FORECAST, N3_OFFSETS);
        offsets.set("Knowledge offset", new Range(0, 1));
        offsets.set("Input offset", new Range(-1, 0));
        Node timing = graph.attach(offsets, FORECAST, N3_TIMING);
        timing.set("Reaction ticks", new Range(2, 3));
        timing.set("Time offset", new Range(0, 1));
        timing.set("Lookahead", new Range(1, 2));
        timing.set("Apply lookahead cap", true);
    }

    /** A/B supply yaw, C/D supply pitch. Each pair is normalized together, not per input. */
    private void sources(Node join) {
        Node best = source(join, SOURCE_A, N3_BEST, YAW, 30, 42);
        Node nearest = source(best, SOURCES, N3_NEAREST, YAW, 12, 18);
        nearest.set("Disable near edge", true);
        nearest.set("Edge threshold", new Range(.08, .14));
        Node surface = graph.attach(nearest, SURFACE, N3_SURFACE);
        surface.set("Restriction %", 85);
        surface.set("Min surface", 4);
        Node anchor = source(nearest, SOURCES, N3_ESOUND, YAW, 5, 9);
        anchor.set("Lock tolerance", 1.1);
        Node circle = source(anchor, SOURCES, N3_CIRCLE, YAW, 4, 8);
        circle.set("Radius", new Range(.08, .22));
        circle.set("Angle rate", new Range(4, 9));
        circle.set("Center variance", 12);
        layers(circle, RADIUS, sinus(3, .45), noise(1, .7, 1.8));
        layers(circle, ANGLE_RATE, noise(1, 1.1, 2.2));

        Node mid = source(join, SOURCE_B, N3_MID, PRED_YAW, 25, 39);
        layers(mid, STRENGTH, sinus(3, .52), noise(2, 1.1, 2.4));
        Node point = source(mid, SOURCES, N3_POINT, PRED_YAW, 6, 10);
        point.set("X variance", 35);
        point.set("Z variance", 20);
        source(point, SOURCES, N3_RANDOM, PRED_YAW, 2, 5).set("Global ticker", true);

        Node range = source(join, SOURCE_C, N3_RANGE, PITCH, 8, 16);
        range.set("Distance", new Range(2.65, 2.95));
        range.set("Rotation offset", new Range(-1, 1));
        Node reaim = graph.attach(range, REAIM, N3_REAIM);
        reaim.set("Ticks off target", new Range(2, 3));
        reaim.set("Reaim anyway", new Range(9, 15));
        Node future = source(range, SOURCES, N3_FUTURE, PITCH, 16, 22);
        future.set("Delay", new Range(0, 1));
        Node jump = source(future, SOURCES, N3_NOOB, PITCH, 4, 8);
        jump.set("Delay", new Range(1, 2));
        Node interval = source(jump, SOURCES, N3_INTERVAL, PITCH, 21, 29);
        interval.set("Variance", 24);
        layers(interval, VARIANCE, sinus(2, .4), noise(3, 1, 2.2));

        Node goal = source(join, SOURCE_D, N3_GOAL, PRED_PITCH, 12, 18);
        Node center = source(goal, SOURCES, N3_MID, PRED_PITCH, 14, 24);
        Node variance = source(center, SOURCES, N3_NOISE, PRED_PITCH, 5, 9);
        variance.set("Variance", 27);
        layers(variance, VARIANCE, noise(4, .7, 1.8), sinus(1, 2.1));
        source(variance, SOURCES, N3_RANDOM, PRED_PITCH, 2, 4).set("Global ticker", true);
    }

    private Node source(Node next, Pin input, NodeKind kind, String axis, int low, int high) {
        Node node = graph.attach(next, input, kind);
        if (node.get("Axis") != null) node.set("Axis", axis);
        node.set("Strength", new Range(low, high));
        return node;
    }

    private void axes(Node solver) {
        Node pitch = graph.attach(solver, AXES, N3_BOUNDS);
        pitch.set("Axis", PITCH);
        pitch.set("Offset", .09);
        pitch.set("Outside size", 16);
        layers(pitch, OFFSET_LAYERS, sinus(1, .45), noise(2, .8, 2.3));
        Node yaw = graph.attach(pitch, AXES, N3_BOUNDS);
        yaw.set("Offset", .16);
        yaw.set("Outside size", 11);
        layers(yaw, OFFSET_LAYERS, noise(1, .5, 1.7));
        Node ticker = graph.attach(yaw, AXES, N3_TICKER);
        ticker.set("Regeneration", new Range(4, 8));
        ticker.set("Sync interpolation", true);
        Node clock = ticker;
        for (String axis : List.of(PRED_PITCH, PRED_YAW, GLOBAL)) {
            clock = graph.attach(clock, AXES, N3_SILENCE);
            clock.set("Axis", axis);
            if (!axis.equals(GLOBAL)) clock.set("Sync silence", true);
        }
        Node envelope = graph.attach(clock, ENVELOPE, N3_ENVELOPE);
        envelope.set("Silent interval", new Range(1, 2));
        envelope.set("Loud interval", new Range(6, 10));
        envelope.set("Silence strength", new Range(.22, .4));
        envelope.set("Silence decrease", new Range(.1, .3));
    }

    private void layers(Node node, Pin pin, Layer... layers) {
        graph.exposeLayers(node, pin, new NoiseLayers(List.of(layers)));
    }

    private static Layer sinus(double weight, double frequency) {
        return new Layer(Sinus, weight, false, Rate.fixed(frequency), Rate.fixed(1));
    }

    private static Layer noise(double weight, double low, double high) {
        return new Layer(Noise, weight, true, Rate.fixed(1), new Rate(low, high, Sinus, .38, 1, 1.25));
    }
}
