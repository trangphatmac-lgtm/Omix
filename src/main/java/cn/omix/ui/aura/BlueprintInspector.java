package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import imgui.ImGui;
import imgui.flag.ImGuiCol;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiStyleVar;
import imgui.flag.ImGuiWindowFlags;

import java.util.Arrays;
import java.util.List;

import static cn.omix.ui.aura.BlueprintUi.*;

final class BlueprintInspector {
    private final BlueprintUi ui;
    private final BlueprintDocument doc;
    private final BlueprintCanvas canvas;
    private final BlueprintControls controls;
    private final BlueprintMenu menu;
    private Node shown;

    BlueprintInspector(BlueprintUi ui, BlueprintDocument doc, BlueprintCanvas canvas) {
        this.ui = ui;
        this.doc = doc;
        this.canvas = canvas;
        controls = new BlueprintControls(ui, doc);
        menu = new BlueprintMenu(ui, doc, canvas);
    }

    void render(float x, float top, float width) {
        Node node = doc.selected;
        float header = 54;
        ui.fill(x, top, width, ui.h - top, 0, PANEL);
        ui.line(x, top, x, ui.h, LINE, 1);
        ui.icon("\ue244", x + 26, top + 27, 19, SUB);
        ui.text(ui.bold, "Details", x + 44, top + 27, 19, TEXT);
        ui.line(x, top + header, ui.w, top + header, LINE, 1);
        if (node != null) {
            if (ui.button("##defaults", RESET, null, ui.w - 114, top + 11, 32, 32,
                    !node.kind.parameters.isEmpty(), false, "Restore node defaults")) doc.defaults();
            if (ui.button("##copy", COPY, null, ui.w - 79, top + 11, 32, 32,
                    !node.terminal(), false, "Duplicate node    Ctrl+D")) canvas.add(node.kind, false, true);
            if (ui.button("##remove", DELETE, null, ui.w - 44, top + 11, 32, 32,
                    !node.terminal(), false, "Delete node    Del")) doc.delete();
        }
        node = doc.selected;
        ui.at(x + 1, top + header + 1);
        ImGui.pushStyleVar(ImGuiStyleVar.WindowPadding, 18 * ui.scale, 15 * ui.scale);
        ImGui.beginChild("##properties", (width - 1) * ui.scale, (ui.h - top - header - 1) * ui.scale,
                false, ImGuiWindowFlags.AlwaysUseWindowPadding | ImGuiWindowFlags.NoSavedSettings);
        ui.draw = ImGui.getWindowDrawList();
        if (node != shown) {
            shown = node;
            ImGui.setScrollY(0);
            doc.endChange();
        }
        if (node == null) guide();
        else {
            ImGui.pushID(node.id);
            properties(node);
            ImGui.popID();
        }
        ImGui.endChild();
        ImGui.popStyleVar();
        ui.draw = ImGui.getWindowDrawList();
    }

    private void properties(Node n) {
        NodeKind kind = n.kind;
        int accent = kind.part() ? color(kind.outputs.getFirst().type) : color(kind.stage);
        float x = ImGui.getCursorScreenPosX() / ui.scale, y = ImGui.getCursorScreenPosY() / ui.scale;
        ui.fill(x, y, 34, 34, 8, alpha(accent, 29));
        ui.icon(glyph(kind), x + 17, y + 17, 21, accent);
        ui.text(ui.bold, kind.family(), x + 45, y + 7, 14, accent);
        float titleWidth = ImGui.getContentRegionAvailX() / ui.scale - 45;
        float size = ui.width(ui.bold, kind.title, 21) > titleWidth ? 18 : 21;
        ui.text(ui.bold, ui.fit(ui.bold, kind.title, size, titleWidth), x + 45, y + 26, size, TEXT);
        ImGui.dummy(1, 39 * ui.scale);
        paragraph(kind.description, SUB);
        if (doc.weights.hint(n) != null) paragraph(doc.weights.hint(n), accent);
        if (doc.invalid == n)
            paragraph(doc.detail, ERROR);
        else if (doc.invalid == null && !doc.active.contains(n)) paragraph("Disconnected from Rotation Output.", color(NodeKind.Stage.NOISE));
        ImGui.spacing();
        if (!n.terminal()) {
            List<NodeKind> choices = Arrays.stream(NodeKind.values()).filter(k -> doc.graph.canReplace(n, k)).toList();
            if (choices.size() > 1) {
                caption("Node type");
                ImGui.setNextItemWidth(-1);
                if (ImGui.beginCombo("##kind", kind.title)) {
                    for (NodeKind choice : choices) {
                        if (ImGui.selectable(choice.title, choice == kind)) doc.replace(choice);
                        if (choice == kind) ImGui.setItemDefaultFocus();
                    }
                    ImGui.endCombo();
                }
                if (ImGui.isItemHovered(ImGuiHoveredFlags.DelayShort)) ui.tooltip("Switch algorithms while keeping all existing links.");
                ImGui.spacing();
            }
        }
        if (n != doc.selected) return;
        if (!kind.parameters.isEmpty()) {
            ImGui.separator();
            ImGui.spacing();
            controls.sidebar(n);
        }
        if (kind == NodeKind.SCORE) {
            if (doc.invalid != n && n.formulaError() != null) paragraph(n.formulaError(), ERROR);
            caption("Target metrics");
            paragraph("distance, health, absorption, fov, livingTime, armor, hurtTime, speed, current, visible, charge", MUTED);
            caption("Functions");
            paragraph("abs, sqrt, log, sin, cos, min, max, pow, clamp, if", MUTED);
            caption("Example");
            paragraph("visible ? distance + health * 0.2 : 100", SUB);
        }
        if (!n.links().isEmpty() || kind.inputs.stream().anyMatch(Pin::component)) {
            ImGui.separator();
            ImGui.spacing();
            caption("Inputs");
            for (Pin pin : kind.inputs) {
                var link = n.input(pin);
                if (link == null && !pin.component()) continue;
                float left = ImGui.getCursorScreenPosX() / ui.scale, cy = ImGui.getCursorScreenPosY() / ui.scale + 12;
                float width = ImGui.getContentRegionAvailX() / ui.scale;
                boolean click = ImGui.invisibleButton("##source" + pin, width * ui.scale, 24 * ui.scale);
                int tint = color(link == null ? pin.type : link.output().type);
                boolean hover = ImGui.isItemHovered();
                if (hover) ui.fill(left - 5, cy - 13, width + 10, 26, 5, HOVER);
                ui.dot(left + 5, cy, 4, tint);
                if (link == null) ui.dot(left + 5, cy, 2.5f, PANEL);
                ui.text(ui.regular, pin.label, left + 16, cy, 15, SUB);
                String action;
                if (link != null) action = link.from().kind.title;
                else if (pin.type == Pin.Type.LAYERS && kind != NodeKind.N3_LAYER) {
                    int count = doc.graph.defaultLayers(n, pin).layers().size();
                    action = count == 1 ? "+ 1 layer" : "+ " + count + " layers";
                } else action = "+ Add";
                String source = ui.fit(ui.regular, action, 15, width - ui.width(ui.regular, pin.label, 15) - 28);
                ui.text(ui.regular, source, left + width - ui.width(ui.regular, source, 15), cy, 15,
                        hover ? TEXT : link == null ? tint : MUTED);
                if (click) {
                    if (link == null) menu.open(n, pin);
                    else canvas.focus(link.from());
                }
            }
            menu.render();
        }
    }

    private void guide() {
        caption("Editing the graph");
        paragraph("Select a node to edit it here. Toggle Inline or press Ctrl+I to put controls on each card.", SUB);
        ImGui.spacing();
        caption("Connections");
        paragraph("Drag between matching pins. Outputs can feed several inputs. Drag a number to reveal optional If inputs. Values below 0.5 disable that node.", SUB);
        for (Pin pin : List.of(Pin.CANDIDATES, Pin.TARGET, Pin.POINT, Pin.ROTATION, Pin.VALUE)) {
            paragraph(pin.label, color(pin.type));
        }
        ImGui.spacing();
        paragraph("Click a settings pin to attach a compatible part. Each pink Layers wire carries a weighted stack.", SUB);
        paragraph("Right-click a wire to disconnect it. Drag a compatible node onto a data wire to insert it.", SUB);
        paragraph("Only nodes connected to Rotation Output will run.", MUTED);
    }

    private void caption(String text) { paragraph(text, SUB); }

    private void paragraph(String text, int color) {
        ImGui.pushStyleColor(ImGuiCol.Text, color);
        ImGui.pushTextWrapPos(0);
        ImGui.textUnformatted(text);
        ImGui.popTextWrapPos();
        ImGui.popStyleColor();
    }
}
