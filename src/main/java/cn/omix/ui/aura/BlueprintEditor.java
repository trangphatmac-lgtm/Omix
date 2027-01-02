package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.BlueprintPreset;
import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.RotationGraph;
import imgui.ImGui;
import imgui.flag.*;

import java.io.IOException;

import static cn.omix.ui.aura.BlueprintUi.*;

/** ImGui editor shared by all Aura settings screens, with a private draft until Apply. */
final class BlueprintEditor {
    @FunctionalInterface
    interface Apply {
        void save(RotationGraph graph) throws IOException;
    }

    private static final int ROOT_FLAGS = ImGuiWindowFlags.NoDecoration | ImGuiWindowFlags.NoMove
            | ImGuiWindowFlags.NoSavedSettings | ImGuiWindowFlags.NoScrollWithMouse | ImGuiWindowFlags.NoDocking;
    private final BlueprintUi ui = new BlueprintUi();
    private final BlueprintDocument doc;
    private final BlueprintCanvas canvas;
    private final BlueprintLibrary library;
    private final BlueprintInspector inspector;
    private BlueprintMonitor monitor;
    private final Apply apply;
    private boolean details = true, close, popupWasOpen;
    private String saveError;

    BlueprintEditor(RotationGraph graph, Apply apply) {
        this.apply = apply;
        doc = new BlueprintDocument(graph);
        canvas = new BlueprintCanvas(ui, doc);
        library = new BlueprintLibrary(ui, canvas);
        inspector = new BlueprintInspector(ui, doc, canvas);
    }

    void init() { ui.init(); }
    boolean closed() { return close; }

    void render() {
        ui.resize();
        ImGui.setNextWindowPos(0, 0);
        ImGui.setNextWindowSize(ui.w * ui.scale, ui.h * ui.scale);
        ImGui.begin("##rotation-blueprint", ROOT_FLAGS);
        ui.draw = ImGui.getWindowDrawList();
        float header = ui.h < 600 ? 52 : 64;
        keys();
        toolbar(header);
        boolean inline = doc.graph.inline();
        float dock = ui.h < 600 ? inline && monitor != null ? 130 : 103 : 164;
        float side = details && !inline ? Math.min(Math.clamp(ui.w * .23f, 262, 324), ui.w * .43f) : 0;
        float workWidth = ui.w - side;
        float dockTop = Math.max(header + 66, ui.h - dock);
        float strip = dockTop - 37;
        canvas.layout(workWidth, header, strip);
        canvas.render(library.dragging, monitor == null ? null : monitor.update(doc));
        status(workWidth, strip);
        float previewWidth = inline && monitor != null ? Math.clamp(ui.w * .235f, 256, 324) : 0;
        library.render(workWidth - previewWidth, dockTop, dock);
        if (previewWidth > 0) monitor.render(ui.w - previewWidth, dockTop, previewWidth, dock);
        if (side > 0) {
            float chart = monitor == null ? 0 : monitor.render(workWidth, header, side, ui.h < 600 ? 130 : 171);
            inspector.render(workWidth, header + chart, side);
        }
        confirmExit();
        popupWasOpen = ImGui.isPopupOpen("", ImGuiPopupFlags.AnyPopup);
        ImGui.end();
    }

    private void keys() {
        var io = ImGui.getIO();
        if (popupWasOpen) return;
        // Minecraft queues key events. A short chord can arrive after GLFW has already seen Ctrl released.
        boolean ctrl = io.getKeyCtrl() || ImGui.isKeyDown(ImGuiKey.LeftCtrl) || ImGui.isKeyDown(ImGuiKey.RightCtrl);
        if (ctrl && pressed(ImGuiKey.S) && !canvas.busy() && library.dragging == null) save();
        if (io.getWantTextInput()) return;
        if (pressed(ImGuiKey.Escape)) {
            if (canvas.busy() || library.dragging != null) {
                canvas.cancel();
                library.dragging = null;
            } else requestClose();
            return;
        }
        if (canvas.busy() || library.dragging != null || ImGui.isAnyItemActive()) return;
        if (ctrl) {
            if (pressed(ImGuiKey.Z)) doc.history(io.getKeyShift());
            if (pressed(ImGuiKey.Y)) doc.history(true);
            if (pressed(ImGuiKey.F)) library.focusSearch();
            if (pressed(ImGuiKey.P)) togglePreview();
            if (pressed(ImGuiKey.I)) toggleInline();
            if (pressed(ImGuiKey.L)) canvas.autoLayout();
            if (pressed(ImGuiKey.D) && doc.selected != null && !doc.selected.terminal())
                canvas.add(doc.selected.kind, false, true);
        } else {
            if (pressed(ImGuiKey.F)) canvas.fit();
            if (pressed(ImGuiKey.Delete)) doc.delete();
        }
    }

    private static boolean pressed(int key) { return ImGui.isKeyPressed(key, false); }

    private void toggleInline() {
        doc.toggleInline();
        details = true;
    }

    private void togglePreview() {
        monitor = monitor == null ? new BlueprintMonitor(ui) : null;
        if (monitor != null) details = true;
    }

    private void toolbar(float height) {
        float mid = height * .5f, by = mid - 17;
        ui.fill(0, 0, ui.w, height, 0, PANEL);
        ui.line(0, height - 1, ui.w, height - 1, LINE, 1);
        ui.fill(17, by, 34, 34, 9, alpha(ACCENT, 29));
        ui.icon(WORKFLOW, 34, mid, 22, ACCENT);
        boolean narrow = ui.w < 1060;
        String title = narrow ? "Aura" : "Aura   /   Rotation Blueprint";
        ui.text(ui.bold, title, 63, mid, 21, TEXT);
        float titleEnd = 63 + ui.width(ui.bold, title, 21);
        if (doc.dirty()) ui.dot(titleEnd + 11, mid, 3.5f, color(NodeKind.Stage.NOISE));

        float end = ui.w - 12;
        if (ui.button("##exit", CLOSE, null, end - 34, by, 34, 34, true, false, "Close editor    Esc")) requestClose();
        end -= 46;
        if (ui.button("##save", CHECK, "Apply", end - 97, by, 97, 34, doc.invalid == null, true,
                doc.invalid == null ? "Apply and save to Default    Ctrl+S" : doc.problem)) save();
        end -= 109;
        boolean inline = doc.graph.inline();
        float inlineWidth = ui.w < 780 ? 34 : 92;
        if (ui.button("##inline", "\ue244", inlineWidth < 40 ? null : "Inline", end - inlineWidth, by, inlineWidth, 34,
                true, inline, inline ? "Move controls to the sidebar    Ctrl+I" : "Edit settings on every node    Ctrl+I")) toggleInline();
        end -= inlineWidth + 7;
        if (!inline && ui.w >= 1000) {
            if (ui.button("##details", PANEL_RIGHT, null, end - 34, by, 34, 34, true, false, "Toggle details")) {
                details = !details;
                if (!details) monitor = null;
            }
            end -= 40;
        }
        if (ui.button("##home", FIT, null, end - 34, by, 34, 34, true, false, "Fit graph    F")) canvas.fit();
        end -= 40;
        float layoutWidth = end - titleEnd >= 440 ? 130 : 34;
        if (ui.button("##layout", LAYOUT, layoutWidth > 40 ? "Auto layout" : null,
                end - layoutWidth, by, layoutWidth, 34, !canvas.busy() && library.dragging == null, false,
                "Arrange nodes from left to right    Ctrl+L")) canvas.autoLayout();
        end -= layoutWidth + 7;
        if (ui.button("##redo", REDO, null, end - 34, by, 34, 34, doc.canRedo(), false, "Redo    Ctrl+Y")) doc.history(true);
        end -= 36;
        if (ui.button("##undo", UNDO, null, end - 34, by, 34, 34, doc.canUndo(), false, "Undo    Ctrl+Z")) doc.history(false);
        end -= 49;
        ui.line(end, by + 6, end, by + 28, BORDER, 1);
        end -= 14;
        float presetX = end - 108;
        if (ui.button("##presets", PRESETS, "Presets", presetX, by, 108, 34,
                true, false, "Start from an example graph")) ImGui.openPopup("presets");
        ImGui.pushStyleVar(ImGuiStyleVar.WindowPadding, 12 * ui.scale, 10 * ui.scale);
        ImGui.setNextWindowPos(presetX * ui.scale, (by + 40) * ui.scale);
        ImGui.setNextWindowSize(200 * ui.scale, 0);
        if (ImGui.beginPopup("presets")) {
            ImGui.textDisabled("Load a preset");
            ImGui.separator();
            for (BlueprintPreset preset : BlueprintPreset.values()) {
                if (ImGui.selectable(preset.label, false, 0, 23 * ui.scale)) {
                    doc.loadPreset(preset);
                    canvas.fit();
                }
            }
            ImGui.endPopup();
        }
        ImGui.popStyleVar();
        float space = presetX - titleEnd - 47;
        if (space >= 40) {
            float previewWidth = space >= 198 ? 113 : 34;
            if (ui.button("##preview", glyph(NodeKind.WAVE), previewWidth > 40 ? "Preview" : null,
                    presetX - previewWidth - 10, by, previewWidth, 34, true, monitor != null,
                    "Simulate this draft with moving targets    Ctrl+P")) togglePreview();
            space -= previewWidth + 5;
        }
        if (space >= 80) {
            int tint = doc.invalid == null ? ACCENT : ERROR;
            String status = doc.invalid != null ? "Fix node" : doc.active.size() + " active";
            float start = titleEnd + 33;
            if (ui.hit("##valid", start, by + 4, 90, 26) && doc.invalid != null) {
                canvas.focus(doc.invalid);
                details = true;
            }
            ui.dot(start + 7, mid, 3.5f, tint);
            ui.text(ui.regular, status, start + 18, mid, 16, tint);
            if (ImGui.isItemHovered()) ui.tooltip(doc.invalid == null ?
                    "Nodes connected to Rotation Output. Disconnected nodes are skipped." : doc.problem);
        }
    }

    private void status(float width, float y) {
        ui.fill(0, y, width, 37, 0, rgb(0x15181e));
        ui.line(0, y, width, y, LINE, 1);
        if (ui.button("##out", MINUS, null, 10, y + 5, 27, 27, true, false, "Zoom out")) canvas.zoom(.85f);
        if (ui.hit("##zoom", 37, y + 5, 53, 27)) canvas.fit();
        String percent = canvas.percent() == 0 ? "<1%" : canvas.percent() + "%";
        ui.text(ui.bold, percent, 64 - ui.width(ui.bold, percent, 15) / 2, y + 18, 15, SUB);
        if (ui.button("##in", PLUS, null, 90, y + 5, 27, 27, true, false, "Zoom in")) canvas.zoom(1.18f);
        ui.line(126, y + 10, 126, y + 27, LINE, 1);
        String hint = width >= 890 ? "Drag to add or move    /    Scroll to zoom    /    Right-click a wire to disconnect"
                : "Drag to add   /   Scroll to zoom   /   Right-click to disconnect";
        String line = doc.graph.inline() ? "Drag headers to move    /    Click a settings pin to add a part    /    Double-click a header to focus" : hint;
        int fg = MUTED;
        if (saveError != null) {
            line = saveError;
            fg = ERROR;
        } else if (doc.invalid != null) {
            line = doc.problem;
            fg = ERROR;
            if (ui.hit("##error", 134, y + 2, Math.max(1, width - 185), 32)) {
                canvas.focus(doc.invalid);
                details = true;
            }
        } else if (doc.message != null && ImGui.getTime() < doc.messageUntil) {
            line = doc.message;
            fg = ACCENT;
        }
        ui.text(ui.regular, ui.fit(ui.regular, line, 15, width - 200), 142, y + 18, 15, fg);
        if (ui.button("##help", HELP, null, width - 42, y + 4, 29, 29, true, false, "Show shortcuts")) ImGui.openPopup("shortcuts");
        ImGui.pushStyleVar(ImGuiStyleVar.WindowPadding, 14 * ui.scale, 13 * ui.scale);
        if (ImGui.beginPopup("shortcuts")) {
            ImGui.textUnformatted("Drag a pin to connect. Right-click to disconnect.\n"
                    + "Drop onto a data wire to insert, or onto a compatible node to replace.\n"
                    + "Drag empty space to pan. Hold Shift to snap.\n"
                    + "Double-click a node to focus. Press F to fit.\n"
                    + "Ctrl+L arranges the graph from left to right.\n"
                    + "Ctrl+F searches all nodes. Del removes a node.\n"
                    + "Ctrl+D duplicates. Ctrl+Z and Ctrl+Y undo and redo.\n"
                    + "Ctrl+I switches between inline controls and the sidebar.\n"
                    + "Click a settings pin to add a part. Right-click a card for actions.\n"
                    + "Ctrl+P toggles a simulated rotation preview.\n"
                    + "Ctrl+S applies. Esc closes the editor.");
            ImGui.endPopup();
        }
        ImGui.popStyleVar();
    }

    private boolean save() {
        if (doc.invalid != null) {
            canvas.focus(doc.invalid);
            details = true;
            return false;
        }
        try {
            apply.save(doc.graph);
            saveError = null;
            doc.saved();
            doc.showMessage("Blueprint applied and saved to Default.");
            return true;
        } catch (IOException error) {
            saveError = "Could not save Default. Check the client log and try again.";
            return false;
        }
    }

    private void requestClose() {
        if (doc.dirty()) ImGui.openPopup("Unsaved changes");
        else close = true;
    }

    private void confirmExit() {
        float s = ui.scale;
        ImGui.setNextWindowPos(ui.w * s * .5f, ui.h * s * .5f, ImGuiCond.Always, .5f, .5f);
        ImGui.pushStyleVar(ImGuiStyleVar.WindowPadding, 20 * s, 18 * s);
        ImGui.pushStyleVar(ImGuiStyleVar.WindowRounding, 10 * s);
        if (ImGui.beginPopupModal("Unsaved changes", ImGuiWindowFlags.NoDecoration | ImGuiWindowFlags.AlwaysAutoResize)) {
            ImGui.textUnformatted("Apply your rotation changes before leaving?");
            ImGui.spacing();
            if (saveError != null) ImGui.textUnformatted(saveError);
            if (doc.invalid != null) ImGui.textUnformatted("Fix the highlighted node before applying.");
            if (ImGui.button("Keep editing", 114 * s, 32 * s)
                    || !ImGui.isWindowAppearing() && pressed(ImGuiKey.Escape)) ImGui.closeCurrentPopup();
            ImGui.sameLine();
            if (ImGui.button("Discard", 94 * s, 32 * s)) {
                ImGui.closeCurrentPopup();
                close = true;
            }
            ImGui.sameLine();
            ImGui.beginDisabled(doc.invalid != null);
            if (ImGui.button("Apply", 94 * s, 32 * s) && save()) {
                ImGui.closeCurrentPopup();
                close = true;
            }
            ImGui.endDisabled();
            ImGui.endPopup();
        }
        ImGui.popStyleVar(2);
    }
}
