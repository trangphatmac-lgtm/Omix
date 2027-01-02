package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;

/** One set of card measurements for drawing, arrangement and wire routing. */
final class BlueprintGeometry {
    static final float WIDTH = 186, HEADER = 38;
    private static final float ROW = 25;

    record Span(float left, float right, float y) {}

    private BlueprintGeometry() {}

    static float scaleX(boolean inline) { return inline ? 288 / WIDTH : 1; }
    static float scaleY(boolean inline) { return inline ? 1.56f : 1; }

    static float pins(Node node, boolean inline, boolean showCondition) {
        var inputs = showCondition ? node.kind.inputs : node.kind.dataInputs;
        int rows = inputs.size();
        if (inline) for (Pin pin : inputs) if (pin.channel() != null) rows--;
        return HEADER + 11 + ROW * Math.max(rows, node.kind.outputs.size());
    }

    /** Heights are in saved graph coordinates. Pins and fields are measured at unit zoom. */
    static float height(Node node, boolean inline) {
        return height(node, inline, node.input(Pin.WHEN) != null);
    }

    static float height(Node node, boolean inline, boolean showCondition) {
        float fields = inline ? BlueprintControls.height(node) : 0;
        return (pins(node, inline, showCondition) + (fields == 0 ? 24 : fields + 12)) / scaleY(inline);
    }

    static float offset(Node node, Pin pin, boolean out, boolean inline, boolean showCondition) {
        if (!out && inline && pin.channel() != null)
            return pins(node, true, showCondition) + 18 + BlueprintControls.offset(node, pin.channel());
        int row = 0;
        for (Pin other : out ? node.kind.outputs : node.kind.inputs) {
            if (pin == other) break;
            if (out || !inline || other.channel() == null) row++;
        }
        return HEADER + 17 + row * ROW;
    }

    static float port(Node node, Pin pin, boolean out, boolean inline) {
        return offset(node, pin, out, inline, node.input(Pin.WHEN) != null) / scaleY(inline);
    }

    static float clearance(Node node) {
        return Math.max(height(node, true), height(node, false));
    }
}
