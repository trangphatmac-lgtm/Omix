package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.NodeKind.Stage;
import imgui.ImGui;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiStyleVar;
import imgui.type.ImString;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import static cn.omix.ui.aura.BlueprintUi.*;

final class BlueprintLibrary {
    private static final Stage[] TABS = {Stage.SELECTION, Stage.POINTS, Stage.PATH, Stage.NOISE, Stage.PARTS, Stage.POST, Stage.UTILITY};
    private static final String[] LABELS = {"Target", "Aim Point", "Aim Path", "Noise", "Parts", "Post", "Mix & Logic"};
    private final BlueprintUi ui;
    private final BlueprintCanvas canvas;
    private final ImString search = new ImString(80);
    private Stage current = Stage.NOISE;
    private int page;
    private final java.util.Map<NodeKind, String> keywords = new java.util.EnumMap<>(NodeKind.class);
    private boolean searchNext;
    NodeKind dragging;

    BlueprintLibrary(BlueprintUi ui, BlueprintCanvas canvas) {
        this.ui = ui;
        this.canvas = canvas;
        for (NodeKind kind : NodeKind.values()) {
            StringBuilder terms = new StringBuilder(kind.title).append(' ').append(kind.stage.label).append(' ').append(kind.family());
            for (var p : kind.parameters) terms.append(' ').append(p.name()).append(' ').append(p.displayName());
            keywords.put(kind, terms.toString().toLowerCase(Locale.ROOT));
        }
    }

    void focusSearch() { searchNext = true; }

    void render(float width, float y, float height) {
        ui.fill(0, y, width, height, 0, PANEL);
        ui.line(0, y, width, y, LINE, 1);
        float left = 12;
        float searchWidth = Math.clamp(width * .2f, 124, 234);
        float tabArea = width - searchWidth - 40;
        float tabWidth = tabArea / TABS.length;
        boolean compact = tabWidth < 99;
        for (int i = 0; i < TABS.length; i++) {
            Stage stage = TABS[i];
            boolean active = search.isEmpty() && stage == current;
            int accent = color(stage);
            float x = left + i * tabWidth, mid = x + tabWidth * .5f;
            if (ui.hit("##stage" + i, x, y + 8, tabWidth - 2, 34)) {
                current = stage;
                search.clear();
                page = 0;
            }
            if (ImGui.isItemHovered()) ui.fill(x, y + 8, tabWidth - 2, 34, 6, FIELD);
            if (active) ui.fill(x, y + 8, tabWidth - 2, 34, 6, alpha(accent, 27));
            boolean iconOnly = tabWidth < 74;
            String label = stage == Stage.NOISE && !compact ? "Noise  14" : LABELS[i];
            float font = compact ? 14 : 16;
            if (!compact || iconOnly) ui.icon(glyph(stage), iconOnly ? mid : mid - ui.width(ui.bold, label, font) * .5f - 12,
                    y + 25, 17, active ? accent : MUTED);
            if (!iconOnly) ui.text(ui.bold, label, mid - ui.width(ui.bold, label, font) * .5f + (compact ? 0 : 11),
                    y + 25, font, active ? accent : SUB);
            if (ImGui.isItemHovered(ImGuiHoveredFlags.DelayShort)) ui.tooltip(stage.label);
        }
        float sx = width - searchWidth - 15;
        ui.fill(sx, y + 10, searchWidth, 31, 5, FIELD);
        ui.at(sx, y + 10);
        ImGui.pushStyleVar(ImGuiStyleVar.FramePadding, 10 * ui.scale, 7 * ui.scale);
        ImGui.setNextItemWidth((searchWidth - 28) * ui.scale);
        if (searchNext) {
            ImGui.setKeyboardFocusHere();
            searchNext = false;
        }
        if (ImGui.inputTextWithHint("##search", searchWidth < 160 ? "Search" : "Search nodes", search)) page = 0;
        ImGui.popStyleVar();
        if (search.isEmpty()) ui.icon(SEARCH, width - 32, y + 25, 16, MUTED);
        else if (ui.button("##clear", CLOSE, null, width - 43, y + 12, 26, 26, true, false, null)) {
            search.clear();
            page = 0;
        }

        String filter = search.get().toLowerCase(Locale.ROOT).trim();
        String[] words = filter.split("\\s+");
        List<NodeKind> items = Arrays.stream(NodeKind.values()).filter(k -> k.stage != Stage.SYSTEM &&
                (filter.isEmpty() ? k.stage == current : Arrays.stream(words).allMatch(keywords.get(k)::contains)))
                .sorted(Comparator.comparingInt(k -> k.title.equalsIgnoreCase(filter) ? 0 :
                        k.title.toLowerCase(Locale.ROOT).startsWith(filter) ? 1 : 2)).toList();
        int rows = height >= 134 ? 2 : 1;
        float gap = 8, pad = 16, available = width - 2 * pad;
        int cols = Math.max(1, (int) ((available + gap) / 140));
        if (cols * rows < items.size()) {
            available -= 39;
            cols = Math.max(1, (int) ((available + gap) / 140));
        } else if (rows == 2) {
            if (items.size() <= cols) rows = 1;
            cols = Math.min(cols, Math.max(4, (items.size() + rows - 1) / rows));
        }
        int perPage = cols * rows, pages = Math.max(1, (items.size() + perPage - 1) / perPage);
        if (pages > 1) {
            if (ui.inside(0, y + 48, width, height - 48) && ImGui.isWindowHovered())
                page -= (int) Math.signum(ImGui.getIO().getMouseWheel());
            if (ui.button("##previous", LEFT, null, width - 46, y + 52, 30, 26, page > 0, false, "Previous page")) page--;
            if (ui.button("##next", RIGHT, null, width - 46, y + height - 37, 30, 26, page < pages - 1, false, "Next page")) page++;
            if (rows == 2) ui.text(ui.bold, (page + 1) + "/" + pages, width - 43, y + (height + 41) * .5f, 13, MUTED);
        }
        page = Math.clamp(page, 0, pages - 1);
        float cardW = (available + gap) / cols - gap, cardH = (height - 53 - 14 - (rows - 1) * gap) / rows;
        if (items.isEmpty()) ui.text(ui.regular, "No matching nodes", 20, y + 77, 17, MUTED);
        for (int i = 0; i < perPage && i + perPage * page < items.size(); i++) {
            NodeKind kind = items.get(i + perPage * page);
            card(kind, pad + i % cols * (cardW + gap), y + 53 + i / cols * (cardH + gap), cardW, cardH);
        }
        if (dragging != null && !ImGui.isMouseDown(0)) {
            if (canvas.inside() && ImGui.isMouseReleased(0)) canvas.add(dragging, true, false);
            dragging = null;
        }
    }

    private void card(NodeKind kind, float x, float y, float w, float h) {
        boolean pressed = ui.hit("##add" + kind.name(), x, y, w, h);
        boolean hovered = ImGui.isItemHovered();
        if (ImGui.isItemActive() && ImGui.isMouseDragging(0, 5)) dragging = kind;
        if (pressed && dragging == null) canvas.add(kind, false, false);
        int accent = kind.part() ? color(kind.outputs.getFirst().type) : color(kind.stage);
        ui.fill(x, y, w, h, 7, hovered ? HOVER : CARD);
        ui.stroke(x, y, w, h, 7, hovered || dragging == kind ? accent : LINE, 1);
        float cy = y + (h > 70 ? 21 : h * .5f);
        ui.icon(glyph(kind), x + 19, cy, 17, accent);
        float font = ui.width(ui.bold, kind.title, 16) + 44 > w ? 14.5f : 16;
        ui.text(ui.bold, ui.fit(ui.bold, kind.title, font, w - 41), x + 35, cy, font, hovered ? TEXT : SUB);
        if (h > 70) {
            String text = kind.description.split("\\. ", 2)[0];
            if (!text.endsWith(".")) text += ".";
            for (int line = 0; line < 3 && !text.isBlank(); line++) {
                String part = ui.fit(ui.regular, text, 14, w - 23);
                if (line != 2 && part.endsWith("...") && part.lastIndexOf(' ') > 0)
                    part = part.substring(0, part.lastIndexOf(' '));
                ui.text(ui.regular, part, x + 12, y + 45 + line * 16, 14, MUTED);
                text = text.substring(Math.min(part.length(), text.length())).stripLeading();
            }
        }
        if (ImGui.isItemHovered(ImGuiHoveredFlags.DelayShort) && dragging == null)
            ui.tooltip(kind.family() + "   /   " + kind.title + "\n" + kind.description + "\n\nClick to add or drag onto the canvas.");
    }
}
