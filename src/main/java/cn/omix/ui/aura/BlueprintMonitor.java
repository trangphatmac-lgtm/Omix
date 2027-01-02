package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationPreview;
import cn.omix.module.impl.combat.aura.RotationPreview.Sample;
import imgui.ImGui;

import java.util.Arrays;

import static cn.omix.ui.aura.BlueprintUi.*;

/** Optional three-second scope. The chart and the canvas use the same simulated tick. */
final class BlueprintMonitor {
    private static final int GOAL = color(Pin.Type.POINT), OUT = color(Pin.Type.ANGLES);
    private final Sample[] history = new Sample[60];
    private final BlueprintUi ui;
    private RotationPreview preview;
    private boolean pair, pitch;
    private int revision, index;
    private double nextTick;

    BlueprintMonitor(BlueprintUi ui) { this.ui = ui; }

    RotationPreview update(BlueprintDocument doc) {
        if (doc.invalid != null) return preview = null;
        double now = ImGui.getTime();
        if (preview == null || revision != doc.programRevision) {
            preview = new RotationPreview(doc.graph, pair);
            revision = doc.programRevision;
            Arrays.fill(history, null);
            nextTick = now;
        }
        // Skip elapsed wall time after a pause or a slow frame.
        nextTick = Math.max(nextTick, now - .1);
        while (nextTick <= now) {
            index = (index + 1) % history.length;
            history[index] = preview.step();
            nextTick += .05;
        }
        return preview;
    }

    float render(float x, float top, float width, float h) {
        ui.fill(x, top, width, h, 0, PANEL);
        ui.line(x, top, x, top + h, LINE, 1);
        ui.line(x, top + h, ui.w, top + h, LINE, 1);
        if (ui.button("##scenario", null, pair ? "2 targets" : "1 target", x + 15, top + 11, 94, 27, true, false,
                "Switch between one moving target and two targets with different stats. Simulated at 20 ticks per second.")) {
            pair = !pair;
            preview = null;
        }
        if (ui.button("##axis", null, pitch ? "Pitch" : "Yaw", x + 117, top + 11, 64, 27, true, false,
                "Switch the chart between yaw and pitch.")) pitch = !pitch;
        if (ui.button("##restart", RESET, null, ui.w - 43, top + 10, 28, 28, true, false, "Restart preview")) preview = null;
        float left = x + 15, y = top + 48, w = width - 30;
        ui.fill(left, y, w, h - 81, 6, CANVAS);
        if (preview == null) {
            ui.text(ui.regular, "Preview paused", left + 10, y + (h - 81) / 2, 16, MUTED);
            return h;
        }

        float extent = 10;
        for (Sample s : history) {
            if (s != null) extent = Math.max(extent, Math.max(Math.abs(value(s, true)), Math.abs(value(s, false))));
        }
        extent = (float) Math.ceil(extent / 10) * 10;
        float middle = y + (h - 81) / 2, span = (h - 97) / 2;
        float right = ui.w - 24;
        left += 34;
        for (int i = -1; i <= 1; i++) {
            float row = middle - i * span;
            ui.line(left, row, right, row, i == 0 ? BORDER : LINE, 1);
            ui.text(ui.regular, String.valueOf((int) extent * i), x + 20, row, 13, MUTED);
        }
        for (int i = 0; i <= 3; i++) {
            float col = left + (right - left) * i / 3;
            ui.line(col, middle - span, col, middle + span, LINE, 1);
        }
        plot(left, right, middle, span / extent, true, GOAL);
        plot(left, right, middle, span / extent, false, OUT);

        Sample latest = history[index];
        float base = top + h - 17;
        if (latest == null) ui.text(ui.regular, "No rotation output", x + 17, base, 15, MUTED);
        else {
            String subject = pair ? "Goal " + (latest.target() == 1 ? "A" : "B") : "Goal";
            legend(x + 19, base, GOAL, subject, value(latest, true));
            legend(x + width * .5f + 6, base, OUT, "Output", value(latest, false));
        }
        if (ui.hit("##scope", x + 15, y, w, h - 81)) pitch = !pitch;
        if (ImGui.isItemHovered(imgui.flag.ImGuiHoveredFlags.DelayShort))
            ui.tooltip("Three seconds of simulated motion. Gold is the aim point, purple is the final rotation. Click to switch axes.");
        return h;
    }

    private void legend(float x, float y, int color, String name, float angle) {
        ui.dot(x, y, 3.2f, color);
        ui.text(ui.regular, name + "  " + Math.round(angle * 10) / 10f + "\u00b0", x + 10, y, 15, SUB);
    }

    private float value(Sample s, boolean goal) {
        if (pitch) return (float) (goal ? s.goalPitch() : s.pitch());
        return (float) (goal ? s.goalYaw() : s.yaw());
    }

    private void plot(float left, float right, float base, float scale, boolean goal, int color) {
        float dx = (right - left) / (history.length - 1);
        Sample prev = null;
        for (int i = 0; i < history.length; i++) {
            Sample s = history[(index + i + 1) % history.length];
            if (s != null) {
                float x = left + dx * i, y = base - value(s, goal) * scale;
                if (prev != null) ui.line(x - dx, base - value(prev, goal) * scale, x, y, color, goal ? 2.9f : 1.7f);
                if (i == history.length - 1) ui.dot(x, y, goal ? 4 : 2.6f, color);
            }
            prev = s;
        }
    }
}
