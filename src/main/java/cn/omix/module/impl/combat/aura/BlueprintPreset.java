package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import static cn.omix.module.impl.combat.aura.NodeKind.*;
import static cn.omix.module.impl.combat.aura.Pin.*;

public enum BlueprintPreset {
    STARTER("Starter"), MIX("Mixture"), PREDICTION("Prediction / Noise3"),
    BEZIER_AIM("Bezier / Noise2"), CUSTOM("Scoring"), CONDITIONAL("Branch"), LAYERS_DEMO("Noise3 / Layers"),
    NOISE3_ADVANCED("Noise3 / Advanced");

    public final String label;
    BlueprintPreset(String label) { this.label = label; }

    public RotationGraph create() {
        if (this == NOISE3_ADVANCED) return new Noise3Preset().create();
        RotationGraph graph = new RotationGraph();
        boolean split = this == MIX || this == CONDITIONAL;
        Node tick = graph.add(TICK, 0, this == CONDITIONAL ? 165 : 0);
        Node rank = after(graph, tick, CANDIDATES, this == CUSTOM ? SCORE : PRIORITY, CANDIDATES, split ? 275 : 244, 0);
        if (this == LAYERS_DEMO) {
            Node a = graph.add(N3_LAYER, 0, 191);
            a.set("Weight", 2);
            a.set("Sinus Frequency", .7);
            Node b = after(graph, a, LAYERS, N3_LAYER, LAYERS, 250, 191);
            b.set("Wave", "Noise");
            b.set("Weight", 1);
            b.set("Noise Rate of change", 5);
            Node speed = after(graph, b, LAYERS, N3_SPEED, AIM_SPEED, 500, 149);
            Node solver = after(graph, rank, TARGET, NOISE_3, SUBJECT, 750, 40);
            graph.connect(speed, MOTION, solver, MOTION);
            after(graph, solver, ROTATION, OUTPUT, ROTATION, 1000, 40);
            return graph;
        }
        Node point = after(graph, rank, TARGET, this == CUSTOM ? NEAREST : BEST, TARGET, split ? 560 : 488, 0);
        Node end;
        if (split) {
            Node a = after(graph, point, POINT, SIGMOID, AIM, 850, 0);
            Node b = after(graph, point, POINT, ACCELERATION, AIM, 850, 165);
            Node mix = after(graph, a, ROTATION, MIXTURE, ROT_A, 130, 383);
            graph.connect(b, ROTATION, mix, ROT_B);
            if (this == CONDITIONAL) {
                Node gate = after(graph, tick, CHARGE, BRANCH, VALUE, 560, 165);
                graph.connect(gate, YES, a, WHEN);
                graph.connect(gate, NO, b, WHEN);
            } else {
                Node weight = after(graph, rank, TARGET, MEASURE, TARGET, 560, 165);
                graph.connect(weight, VALUE, mix, WEIGHT);
            }
            end = mix;
        } else if (this == PREDICTION || this == BEZIER_AIM) {
            Node smart = after(graph, point, POINT, SMART, POINT, 732, 0);
            end = after(graph, smart, POINT, this == PREDICTION ? NOISE_3 : NOISE_2, SUBJECT, 122, 220);
            end.x = 244;
            end.y = 355;
            if (this == PREDICTION) {
                Node best = graph.add(N3_BEST, 0, 157);
                Node mid = after(graph, best, SOURCES, N3_MID, SOURCES, 244, 157);
                Node interval = after(graph, mid, SOURCES, N3_INTERVAL, SOURCES, 488, 157);
                Node goal = after(graph, interval, SOURCES, N3_GOAL, SOURCES, 732, 157);
                graph.connect(goal, SOURCES, end, SOURCES);
                best.set("Strength", new Parameter.Range(35, 45));
                mid.set("Axis", "Predicted yaw");
                mid.set("Strength", new Parameter.Range(55, 65));
                interval.set("Strength", new Parameter.Range(55, 65));
                goal.set("Axis", "Predicted pitch");
                goal.set("Strength", new Parameter.Range(35, 45));
                Node timing = graph.add(N3_TIMING, -45, end.y + 15);
                graph.connect(timing, FORECAST, end, FORECAST);
                timing.set("Lookahead", new Parameter.Range(1, 2));
            } else {
                end.x = 488;
                end.y = 211;
                graph.connect(graph.add(N2_PREDICTION, 0, 163), N2_LEAD, end, N2_LEAD);
                graph.connect(graph.add(N2_BEZIER, 0, 339), N2_CURVE, end, N2_CURVE);
                graph.connect(graph.add(N2_RECORDING, 244, 316), N2_JITTER, end, N2_JITTER);
            }
        } else {
            Node path = after(graph, point, POINT, this == CUSTOM ? SIGMOID : ACCELERATION, AIM, 732, 0);
            end = after(graph, path, ROTATION, this == CUSTOM ? CIRCLE : HYBRID, ROTATION, 122, 220);
        }
        float spacing = split ? 327 : 244;
        Node post = after(graph, end, ROTATION, GCD, ROTATION, end.x + spacing, end.y);
        after(graph, post, ROTATION, OUTPUT, ROTATION, post.x + spacing, post.y);
        return graph;
    }

    static Node after(RotationGraph graph, Node from, Pin out, NodeKind kind, Pin in, float x, float y) {
        Node node = graph.add(kind, x, y);
        graph.connect(from, out, node, in);
        return node;
    }
}
