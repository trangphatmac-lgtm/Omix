package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import imgui.ImGui;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiStyleVar;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Click a part input for a type-filtered picker. Right-click a card for actions in either layout. */
final class BlueprintMenu {
    private final BlueprintUi ui;
    private final BlueprintDocument doc;
    private final BlueprintCanvas canvas;
    private Node node;
    private Pin input;
    private final Set<Node> existing = new HashSet<>();

    BlueprintMenu(BlueprintUi ui, BlueprintDocument doc, BlueprintCanvas canvas) {
        this.ui = ui;
        this.doc = doc;
        this.canvas = canvas;
    }

    void open(Node owner, Pin pin) {
        doc.selected = node = owner;
        input = pin;
        existing.clear();
        if (pin != null && pin.type != Pin.Type.LAYERS && pin.type != Pin.Type.PART) {
            if (owner.kind.part()) {
                for (Node n : doc.graph.nodes()) {
                    if (n.kind != NodeKind.NOISE_3) continue;
                    Set<Node> branch = new HashSet<>();
                    collect(n, branch);
                    if (branch.contains(owner)) existing.addAll(branch);
                }
            }
            if (existing.isEmpty()) collect(owner, existing);
        }
        ImGui.openPopup("##node-menu");
    }

    private void collect(Node n, Set<Node> visited) {
        if (!visited.add(n)) return;
        for (var edge : n.links()) if (edge.input().type == input.type) collect(edge.from(), visited);
    }

    /** Keep the picker valid even when adding another instance of an axis-specific mode. */
    private String unusedAxis(NodeKind kind) {
        if (kind == NodeKind.N3_SOURCES || kind == NodeKind.N3_LAYER) return "";
        var scopes = kind.parameters.stream().filter(p -> p.name().equals("Axis")).findFirst();
        List<String> choices = scopes.isPresent() ? scopes.get().choices() : List.of("");
        for (String axis : choices) {
            boolean used = existing.stream().anyMatch(n -> n.kind == kind && (axis.isEmpty() || axis.equals(n.get("Axis"))));
            if (!used) return axis;
        }
        return null;
    }

    void render() {
        if (node == null) return;
        float scale = ui.scale;
        ImGui.pushStyleVar(ImGuiStyleVar.WindowPadding, 12 * scale, 10 * scale);
        ImGui.pushStyleVar(ImGuiStyleVar.ItemSpacing, 9 * scale, 8 * scale);
        ImGui.setNextWindowSizeConstraints(215 * scale, 0, 330 * scale, (ui.h - 34) * scale);
        if (ImGui.beginPopup("##node-menu")) {
            if (doc.graph.find(node.id) != node) ImGui.closeCurrentPopup();
            else if (input != null) parts();
            else actions();
            ImGui.endPopup();
        } else {
            node = null;
            existing.clear();
        }
        ImGui.popStyleVar(2);
    }

    private void parts() {
        ImGui.textDisabled(node.kind.title + "   /   " + (input.channel() == null ? input.label : input.channel()));
        ImGui.separator();
        var link = node.input(input);
        if (link == null && input.type == Pin.Type.LAYERS && node.kind != NodeKind.N3_LAYER) {
            int count = doc.graph.defaultLayers(node, input).layers().size();
            if (ImGui.menuItem(count == 1 ? "Edit default layer" : "Edit all " + count + " default layers")) {
                doc.expose(node, input);
                canvas.reveal(doc.selected);
                return;
            }
            if (ImGui.isItemHovered()) ui.tooltip("Create separate nodes with the original layer settings.");
        }
        if (link == null || input.type != Pin.Type.PART) {
            for (NodeKind kind : NodeKind.values()) {
                if (!kind.part() || !input.accepts(kind.outputs.getFirst())) continue;
                String axis = unusedAxis(kind);
                if (axis == null) continue;
                if (ImGui.menuItem("Add " + kind.title, axis)) {
                    doc.attach(node, input, kind, axis);
                    canvas.reveal(doc.selected);
                    return;
                }
                if (ImGui.isItemHovered(ImGuiHoveredFlags.DelayShort)) ui.tooltip(kind.description);
            }
        }
        if (link != null) {
            ImGui.separator();
            if (ImGui.menuItem("Go to " + link.from().kind.title)) canvas.focus(link.from());
            if (ImGui.menuItem("Disconnect")) doc.disconnect(link);
        }
    }

    private void actions() {
        ImGui.textDisabled(node.kind.title + "   #" + node.id);
        ImGui.separator();
        if (ImGui.menuItem("Focus")) canvas.focus(node);
        if (ImGui.menuItem("Reset settings", "", false, !node.kind.parameters.isEmpty())) doc.defaults();
        if (node.terminal()) return;
        var choices = Arrays.stream(NodeKind.values()).filter(k -> k != node.kind && doc.graph.canReplace(node, k)).toList();
        if (!choices.isEmpty() && ImGui.beginMenu("Replace with")) {
            for (NodeKind kind : choices) {
                if (ImGui.menuItem(kind.title)) doc.replace(kind);
            }
            ImGui.endMenu();
        }
        ImGui.separator();
        if (ImGui.menuItem("Duplicate", "Ctrl+D")) canvas.add(node.kind, false, true);
        if (ImGui.menuItem("Delete", "Del")) doc.delete();
    }
}
