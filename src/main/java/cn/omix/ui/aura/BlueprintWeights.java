package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.Parameter.Range;
import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import java.util.*;

/** Normalization belongs to the consuming channel. A shared layer can have different shares on two wires. */
final class BlueprintWeights {
    private final Map<Node, String> badges = new HashMap<>();
    private final Map<Node, String> hints = new HashMap<>();

    String badge(Node node) { return badges.get(node); }
    String hint(Node node) { return hints.get(node); }

    void update(Set<Node> active) {
        badges.clear();
        hints.clear();
        for (Node node : active) {
            if (node.kind == NodeKind.NOISE_3 && node.input(Pin.SOURCES) != null) {
                Map<Node, Range> yaw = new HashMap<>(), pitch = new HashMap<>();
                sources(node.input(Pin.SOURCES).from(), new HashSet<>(), yaw, pitch);
                normalize(yaw, "Yaw on Noise3 #" + node.id);
                normalize(pitch, "Pitch on Noise3 #" + node.id);
            }
            if (!node.kind.part() || node.kind == NodeKind.N3_LAYER) continue;
            for (var edge : node.links()) {
                if (edge.input().type != Pin.Type.LAYERS) continue;
                Map<Node, Range> weights = new HashMap<>();
                for (Node layer = edge.from(); layer != null; ) {
                    double value = layer.number("Weight");
                    weights.put(layer, new Range(value, value));
                    var previous = layer.input(Pin.LAYERS);
                    layer = previous == null ? null : previous.from();
                }
                normalize(weights, node.kind.title + " #" + node.id + " / " + edge.input().label);
            }
        }
    }

    private void sources(Node n, Set<Node> seen, Map<Node, Range> yaw, Map<Node, Range> pitch) {
        if (!seen.add(n)) return;
        if (n.get("Strength") instanceof Range weight) {
            // Future, Future Interval and Noob only support current pitch.
            boolean vertical = n.get("Axis") == null || n.text("Axis").toLowerCase(Locale.ROOT).endsWith("pitch");
            (vertical ? pitch : yaw).put(n, weight);
        }
        for (var link : n.links()) {
            if (link.input().type == Pin.Type.SOURCES) sources(link.from(), seen, yaw, pitch);
        }
    }

    private void normalize(Map<Node, Range> weights, String title) {
        double min = 0, max = 0;
        for (var r : weights.values()) {
            min += r.low();
            max += r.high();
        }
        for (var entry : weights.entrySet()) {
            Node node = entry.getKey();
            Range r = entry.getValue();
            String badge;
            if (r.high() == 0) badge = max == 0 ? "Input" : "Off";
            else {
                double low = r.low() == 0 ? 0 : 100 * r.low() / (max - r.high() + r.low());
                double high = 100 * r.high() / (min - r.low() + r.high());
                String a = percent(low), b = percent(high);
                badge = a.equals(b) ? a + "%" : a + "-" + b + "%";
            }
            badges.merge(node, badge, (a, b) -> a.equals(b) ? a : "Shared");
            hints.merge(node, title + "    " + badge, (a, b) -> a + "\n" + b);
        }
    }

    private static String percent(double value) {
        return java.math.BigDecimal.valueOf(Math.round(value * 100) / 100d).stripTrailingZeros().toPlainString();
    }
}
