package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.Parameter;
import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import imgui.ImGui;
import imgui.flag.ImGuiCol;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiSliderFlags;
import imgui.flag.ImGuiStyleVar;
import imgui.type.ImString;

import java.util.HashMap;
import java.util.Map;

import static cn.omix.module.impl.combat.aura.NodeKind.*;
import static cn.omix.ui.aura.BlueprintUi.*;

/** The inspector and canvas edit the same values with the same bounds and undo lifetime. */
final class BlueprintControls {
    private static final String REPEAT = " • no repeats";
    private static final float ROW = 29, FORMULA = 85;
    private final BlueprintUi ui;
    private final BlueprintDocument doc;
    private final Map<Integer, ImString> formulas = new HashMap<>();
    private final float[] number = new float[2];

    BlueprintControls(BlueprintUi ui, BlueprintDocument doc) {
        this.ui = ui;
        this.doc = doc;
    }

    private static boolean visible(Node n, Parameter field) {
        String key = field.name();
        if (key.endsWith(REPEAT)) return false;
        if (n.kind == N3_LAYER && field.section().contains("/")) {
            String wave = n.text("Wave");
            if (!key.startsWith(wave + " ")) return false;
            if (!n.flag("Dynamic interval")) return field.section().endsWith("/Fixed");
            if (!field.section().endsWith("/Dynamic")) return false;
            if (key.endsWith("Mod. frequency")) return n.text(wave + " Modulator").equals("Sinus");
            if (key.endsWith("Mod. rate")) return n.text(wave + " Modulator").equals("Noise");
            return true;
        }
        return switch (key) {
            case "Height B" -> n.flag("Split height");
            case "Pitch B" -> n.text("Blend").equals("Per axis");
            case "Period ticks" -> n.kind == WAVE ? !n.text("Wave").equals("Constant") : n.text("Blend").equals("Alternate");
            case "Weight B" -> n.input(Pin.WEIGHT) == null && n.usesWeight();
            case "Outlier degrees", "Outlier delay", "Avoid repeat outliers" -> n.flag("Pitch outliers");
            case "Reduce chance %" -> n.flag("Reduced rotate");
            case "Step" -> n.text("Pattern").equals("Pattern1");
            case "Interval ticks" -> n.kind != DRIFT || n.text("Pattern").equals("IntaveTest");
            case "Jitter" -> n.kind != NOISE_1 || !n.flag("Test jitter");
            case "Min yaw" -> n.text("Min distance").equals("Separate");
            case "Min combined" -> n.text("Min distance").equals("Combined");
            case "Margin" -> n.text("Mode").equals("Hold");
            case "Delay ticks" -> n.kind != LOCK || !n.text("Mode").equals("Single");
            case "Recorded mode", "Multiplier", "Air multiplier", "Recorded pattern" -> n.flag("Recorded mouse jitter");
            case "Correction delay", "Extra accuracy" -> n.number("Correction %") > 0;
            case "Player fail ticks", "Target fail ticks" -> n.flag("Apply split fail ticks");
            case "Pitch smoothing", "Yaw smoothing" -> n.flag("Additional smoothing");
            case "Min surface", "Restriction %", "Unrestricted %", "Blocks only %", "Min block surface", "Limit to hitbox" ->
                    n.flag("Restrict surface");
            case "Size" -> n.flag("Constant bounds");
            case "Outside size" -> n.flag("Out of reach size");
            case "Edge threshold" -> n.flag("Disable near edge");
            case "Silence" -> !n.text("Axis").equals("Global");
            case "Sync silence" -> !n.text("Axis").equals("Global") && n.flag("Silence");
            case "Interpolation", "Sync interpolation", "Regeneration" ->
                    (n.kind != N3_RANDOM || !n.flag("Global ticker"))
                            && (!key.equals("Interpolation") || !n.flag("Sync interpolation"));
            default -> true;
        };
    }

    static float height(Node n) { return offset(n, null); }

    static float offset(Node n, String channel) {
        float h = 0;
        for (Parameter p : n.kind.parameters) {
            if (p.name().equals(channel)) return h;
            if (visible(n, p)) h += p.name().equals("Formula") ? FORMULA : ROW;
        }
        return h;
    }

    private static String hint(Node node, Parameter p) {
        return switch (p.name()) {
            case "Apply lookahead cap" -> "Use the computed limit in each mouse step. Augustus uses base acceleration.";
            case "Apply split fail ticks" -> "Pass player and target fail ticks to the filter. Augustus only applies the shared offset.";
            case "Ease out" -> node.kind == N2_BEZIER ? "Use a cubic Bezier with the last control point repeated." : null;
            case "Weight" -> node.kind == N3_LAYER ? "Relative weight in this layer chain. A single layer has full weight." : null;
            case "Strength" -> node.kind.part() ? "Relative share of this axis, including predicted sources. Zero weight disables it." : null;
            case "Global ticker" -> "Uses Shared Ticker on the Axes input of Noise3.";
            case "Sync silence" -> "Use the Global silence envelope instead of the local one.";
            default -> null;
        };
    }

    void sidebar(Node node) {
        for (Parameter p : node.kind.parameters) {
            if (!visible(node, p)) continue;
            String name = p.name();
            float left = ImGui.getCursorScreenPosX() / ui.scale, top = ImGui.getCursorScreenPosY() / ui.scale;
            float width = ImGui.getContentRegionAvailX() / ui.scale;
            if (p.initial() instanceof Boolean) toggle(node, p, left, top, width, 1);
            else if (name.equals("Recorded pattern")) {
                ImGui.textWrapped(node.text(name).isBlank() ? "Paste an Augustus JSON pattern with Rotations and optional Delays."
                        : "Recording loaded. Only the rotation samples are replayed.");
                recording(node, p, ImGui.getContentRegionAvailX());
            } else {
                ImGui.pushStyleColor(ImGuiCol.Text, SUB);
                ImGui.textWrapped(p.displayName());
                ImGui.popStyleColor();
                if (ImGui.isItemHovered() && hint(node, p) != null) ui.tooltip(hint(node, p));
                float w = ImGui.getContentRegionAvailX() / ui.scale;
                float x = ImGui.getCursorScreenPosX() / ui.scale, y = ImGui.getCursorScreenPosY() / ui.scale;
                if (repeat(node, p, x + w, y + 3, 1)) w -= 30;
                ui.at(x, y);
                field(node, p, w, 102);
            }
            ImGui.spacing();
        }
    }

    /** Below the interactive scale, retain the rhythm and relative values of the controls. Click to focus. */
    void miniature(Node node, float x, float y, float width, float zoom) {
        for (Parameter p : node.kind.parameters) {
            if (!visible(node, p)) continue;
            Object v = node.get(p.name());
            boolean on = Boolean.TRUE.equals(v);
            float h = (p.name().equals("Formula") ? FORMULA : ROW) * zoom;
            float length = Math.min(118, 7 * p.label().length()) * zoom;
            ui.fill(x, y + 8 * zoom, length, 5 * zoom, 2, BORDER);
            float field = v instanceof Boolean ? 32 * zoom : width * .48f;
            ui.fill(x + width - field, y, field, h - 7 * zoom, 3, on ? ACCENT : CANVAS);
            if (v instanceof Double || v instanceof Parameter.Range) {
                double value = v instanceof Double ? (double) v : ((Parameter.Range) v).high();
                float amount = (float) ((value - p.min()) / (p.max() - p.min()));
                ui.fill(x + width - field, y, field * amount, h - 7 * zoom, 3, alpha(ACCENT, 66));
            }
            y += h;
        }
    }

    private float fontSize(float zoom) {
        return Math.clamp(12 / ui.scale, 15.5f * zoom, 19 * zoom);
    }

    void inline(Node node, float left, float top, float width, float zoom, boolean blocked) {
        float s = ui.scale * zoom;
        ImGui.pushID(node.id);
        ImGui.pushStyleVar(ImGuiStyleVar.FramePadding, 5 * s, 3 * s);
        ImGui.pushStyleVar(ImGuiStyleVar.FrameRounding, 4 * s);
        ImGui.pushStyleVar(ImGuiStyleVar.ItemInnerSpacing, 4 * s, 3 * s);
        ImGui.pushStyleVar(ImGuiStyleVar.GrabMinSize, 6 * s);
        ImGui.pushStyleVar(ImGuiStyleVar.DisabledAlpha, 1);
        ImGui.pushStyleColor(ImGuiCol.FrameBg, rgb(0x161a22));
        ImGui.pushStyleColor(ImGuiCol.SliderGrab, alpha(ACCENT, 122));
        float size = fontSize(zoom);
        boolean small = size * ui.scale < 14;
        ImGui.pushFont(small ? ui.small : ui.regular);
        ImGui.setWindowFontScale(size * (small ? 21f / 12 : 1) / 17);
        if (blocked) ImGui.beginDisabled();
        for (Parameter p : node.kind.parameters) {
            if (!visible(node, p)) continue;
            if (p.initial() instanceof Boolean) toggle(node, p, left, top, width, zoom);
            else if (p.name().equals("Recorded pattern")) {
                ui.at(left, top);
                recording(node, p, width * ui.scale);
            } else if (p.name().equals("Formula")) {
                ui.at(left, top);
                field(node, p, width, (FORMULA - 6) * zoom);
                top += (FORMULA - ROW) * zoom;
            } else {
                float col = width * (p.choices().isEmpty() ? .51f : .42f);
                boolean hasRepeat = repeat(node, p, left + col - 5 * zoom, top, zoom);
                float room = col - (hasRepeat ? 32 : 7) * zoom;
                String label = ui.fit(ui.regular, p.compactName(), size, room);
                ui.text(ui.regular, label, left, top + 11 * zoom, size, SUB);
                if (!blocked && ui.inside(left, top, room, 23 * zoom) && ImGui.isWindowHovered()) {
                    String hint = hint(node, p);
                    if (hint != null || !label.equals(p.displayName())) ui.tooltip(p.displayName() + (hint == null ? "" : "\n" + hint));
                }
                ui.at(left + col, top);
                field(node, p, width - col, 0);
            }
            top += ROW * zoom;
        }
        if (blocked) ImGui.endDisabled();
        ImGui.popFont();
        ImGui.setWindowFontScale(1);
        ImGui.popStyleColor(2);
        ImGui.popStyleVar(5);
        ImGui.popID();
    }

    private boolean repeat(Node n, Parameter p, float right, float y, float z) {
        if (!(p.initial() instanceof Parameter.Range)) return false;
        String key = p.name() + REPEAT;
        if (n.get(key) == null) return false;
        boolean enabled = n.flag(key);
        float x = right - 22 * z;
        if (ui.hit("##" + key, x, y, 22 * z, 22 * z)) {
            enabled = !enabled;
            doc.change(n, key, enabled);
            doc.endChange();
        }
        if (enabled || ImGui.isItemHovered())
            ui.fill(x, y, 22 * z, 22 * z, 4 * z, enabled ? alpha(ACCENT, 28) : HOVER);
        ui.icon(RESET, x + 11 * z, y + 11 * z, 14 * z, enabled ? ACCENT : MUTED);
        if (ImGui.isItemHovered()) ui.tooltip("No repeats  /  " + (enabled ? "On" : "Off")
                + "\nAvoid consecutive identical draws for " + p.label() + ".");
        return true;
    }

    private void toggle(Node node, Parameter p, float x, float y, float width, float z) {
        String name = p.name();
        boolean checked = node.flag(name);
        if (ui.hit("##" + name, x, y, width, 23 * z)) {
            checked = !checked;
            doc.change(node, name, checked);
            doc.endChange();
        }
        float size = doc.graph.inline() ? fontSize(z) : 17;
        String label = p.displayName();
        String shown = ui.fit(ui.regular, label, size, width - 40 * z);
        ui.text(ui.regular, shown, x, y + 11 * z, size, ImGui.isItemHovered() ? TEXT : SUB);
        if (ImGui.isItemHovered()) {
            String hint = hint(node, p);
            if (hint != null) ui.tooltip(hint);
            else if (!shown.equals(label)) ui.tooltip(label);
        }
        ui.fill(x + width - 32 * z, y + 3 * z, 32 * z, 17 * z, 9 * z, checked ? ACCENT : BORDER);
        ui.dot(x + width - (checked ? 8.5f : 23.5f) * z, y + 11.5f * z, 5.5f * z, checked ? INK : SUB);
    }

    private void field(Node node, Parameter p, float width, float textHeight) {
        String name = p.name();
        String id = "##" + name;
        Object value = node.get(name);
        ImGui.setNextItemWidth(width * ui.scale);
        if (!p.choices().isEmpty()) {
            if (ImGui.beginCombo(id, (String) value)) {
                for (String option : p.choices()) {
                    if (ImGui.selectable(option, option.equals(value))) {
                        doc.change(node, name, option);
                        doc.endChange();
                    }
                    if (option.equals(value)) ImGui.setItemDefaultFocus();
                }
                ImGui.endCombo();
            }
        } else if (value instanceof String text) {
            ImString formula = formulas.computeIfAbsent(node.id, k -> new ImString(513));
            if (!text.equals(formula.get())) formula.set(text);
            if (ImGui.inputTextMultiline(id, formula, width * ui.scale, textHeight * ui.scale))
                doc.change(node, name, formula.get());
            if (ImGui.isItemDeactivated()) doc.endChange();
        } else {
            double scale = p.displayScale();
            String format = "%." + p.displayPrecision() + "f";
            float min = (float) (p.min() * scale), max = (float) (p.max() * scale);
            if (value instanceof Parameter.Range r) {
                number[0] = (float) (r.low() * scale);
                number[1] = (float) (r.high() * scale);
                if (ImGui.sliderFloat2(id, number, min, max, format, ImGuiSliderFlags.AlwaysClamp)) {
                    if (number[0] > number[1]) {
                        if (number[0] != (float) (r.low() * scale)) number[1] = number[0];
                        else number[0] = number[1];
                    }
                    doc.change(node, name, new Parameter.Range(decimal(number[0]) / scale, decimal(number[1]) / scale));
                }
            } else {
                number[0] = (float) ((Double) value * scale);
                if (ImGui.sliderFloat(id, number, min, max, format, ImGuiSliderFlags.AlwaysClamp))
                    doc.change(node, name, decimal(number[0]) / scale);
            }
            if (ImGui.isItemDeactivated()) doc.endChange();
            if (ImGui.isItemHovered(ImGuiHoveredFlags.DelayNormal)) ui.tooltip(value instanceof Parameter.Range
                    ? "Minimum and maximum. Ctrl-click a value to type it." : "Ctrl-click to enter a precise value.");
        }
    }

    private void recording(Node node, Parameter p, float width) {
        String name = p.name();
        String text = node.text(name);
        if (ImGui.button(text.isBlank() ? "Paste pattern" : "Replace recording", text.isBlank() ? width : width * .65f, 0)) {
            String clipboard = ImGui.getClipboardText();
            try {
                if (clipboard == null || clipboard.isBlank()) throw new IllegalArgumentException("The clipboard is empty.");
                Object pattern = p.checked(clipboard);
                doc.change(node, name, pattern);
                doc.endChange();
                doc.showMessage("Mouse recording imported.");
            } catch (IllegalArgumentException e) {
                doc.showMessage(e.getMessage());
            }
        }
        if (!text.isBlank()) ImGui.sameLine();
        if (!text.isBlank() && ImGui.button("Clear", width * .3f, 0)) {
            doc.change(node, name, "");
            doc.endChange();
        }
    }

    private static double decimal(float value) { return Math.round(value * 1000) / 1000d; }

}
