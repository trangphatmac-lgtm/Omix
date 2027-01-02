package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.Pin;
import imgui.ImDrawList;
import imgui.ImFont;
import imgui.ImFontConfig;
import imgui.ImGui;
import imgui.flag.ImGuiCol;
import imgui.flag.ImGuiConfigFlags;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiMouseCursor;

import java.io.IOException;
import java.io.InputStream;

/** Logical window coordinates, scaled independently of Minecraft's GUI scale. */
final class BlueprintUi {
    static final int CANVAS = rgb(0x101318), PANEL = rgb(0x191c23), CARD = rgb(0x21252e),
            FIELD = rgb(0x272c36), HOVER = rgb(0x323945), LINE = rgb(0x30353e), BORDER = rgb(0x434b59),
            TEXT = rgb(0xf0f3f8), SUB = rgb(0xb6bfce), MUTED = rgb(0x8995a7),
            ACCENT = rgb(0x82ddc6), ERROR = rgb(0xff8188), INK = rgb(0x102b27);
    // Included Lucide typeface, assets/omix/font/codex.
    static final String WORKFLOW = "\ue429", UNDO = "\ue2a0", REDO = "\ue29f", FIT = "\ue115",
            CLOSE = "\ue1b1", CHECK = "\ue070", PLUS = "\ue140", MINUS = "\ue11f",
            COPY = "\ue0a2", DELETE = "\ue18d", RESET = "\ue14b", PANEL_RIGHT = "\ue435",
            HELP = "\ue082", SEARCH = "\ue154", LEFT = "\ue072", RIGHT = "\ue073", PRESETS = "\ue52d",
            LAYOUT = "\ue104";
    private static final short[] ICON_RANGE = {(short) 0xe000, (short) 0xe6ff, 0};
    ImFont regular, bold, icons;
    ImFont small;
    private ImFont smallBold;
    ImDrawList draw;
    float scale, w, h, mx, my;

    void init() {
        ImGui.getIO().addConfigFlags(ImGuiConfigFlags.NavEnableKeyboard);
        var config = new ImFontConfig();
        try {
            // The binding passes the JVM's byte[] to ImGui. Make the atlas take its own copy.
            config.setFontDataOwnedByAtlas(false);
            config.setOversampleV(2);
            regular = font("figtree-medium", 21, config, false);
            bold = font("figtree-bold", 23, config, false);
            config.setOversampleV(1);
            config.setOversampleH(1);
            small = font("figtree-medium", 12, config, false);
            smallBold = font("figtree-bold", 13, config, false);
            icons = font("lucide", 24, config, true);
            ImGui.getIO().getFonts().build();
        } finally {
            config.destroy();
        }
        var style = ImGui.getStyle();
        style.setWindowBorderSize(0);
        style.setChildBorderSize(0);
        style.setWindowPadding(0, 0);
        style.setWindowMinSize(1, 1);
        style.setColor(ImGuiCol.WindowBg, PANEL);
        style.setColor(ImGuiCol.ChildBg, PANEL);
        style.setColor(ImGuiCol.Text, TEXT);
        style.setColor(ImGuiCol.TextDisabled, MUTED);
        style.setColor(ImGuiCol.FrameBg, FIELD);
        style.setColor(ImGuiCol.FrameBgHovered, HOVER);
        style.setColor(ImGuiCol.FrameBgActive, BORDER);
        style.setColor(ImGuiCol.Border, BORDER);
        style.setColor(ImGuiCol.PopupBg, CARD);
        style.setColor(ImGuiCol.ModalWindowDimBg, alpha(CANVAS, 195));
        style.setColor(ImGuiCol.TextSelectedBg, alpha(ACCENT, 62));
        style.setColor(ImGuiCol.CheckMark, ACCENT);
        style.setColor(ImGuiCol.SliderGrab, alpha(ACCENT, 185));
        style.setColor(ImGuiCol.SliderGrabActive, ACCENT);
        style.setColor(ImGuiCol.ScrollbarBg, PANEL);
        style.setColor(ImGuiCol.ScrollbarGrab, BORDER);
        style.setColor(ImGuiCol.ScrollbarGrabHovered, MUTED);
        style.setColor(ImGuiCol.ScrollbarGrabActive, SUB);
        style.setColor(ImGuiCol.Button, FIELD);
        style.setColor(ImGuiCol.ButtonHovered, HOVER);
        style.setColor(ImGuiCol.ButtonActive, BORDER);
        style.setColor(ImGuiCol.Header, alpha(ACCENT, 50));
        style.setColor(ImGuiCol.HeaderHovered, HOVER);
        style.setColor(ImGuiCol.HeaderActive, BORDER);
        style.setColor(ImGuiCol.Separator, LINE);
    }

    private ImFont font(String name, int size, ImFontConfig config, boolean icon) {
        var atlas = ImGui.getIO().getFonts();
        try (InputStream file = getClass().getResourceAsStream("/assets/omix/font/codex/" + name + ".ttf")) {
            if (file != null) return icon ? atlas.addFontFromMemoryTTF(file.readAllBytes(), size, config, ICON_RANGE)
                    : atlas.addFontFromMemoryTTF(file.readAllBytes(), size, config);
        } catch (IOException ignored) {
            // Resource packs may omit an optional face.
        }
        return atlas.addFontDefault();
    }

    void resize() {
        var io = ImGui.getIO();
        scale = Math.clamp(Math.min(io.getDisplaySizeX() / 1320f, io.getDisplaySizeY() / 760f), .82f, 1.65f);
        // Leave room for all controls when the window is smaller than Minecraft's standard sizes.
        scale = Math.min(scale, Math.min(io.getDisplaySizeX() / 720f, io.getDisplaySizeY() / 410f));
        w = io.getDisplaySizeX() / scale;
        h = io.getDisplaySizeY() / scale;
        mx = io.getMousePosX() / scale;
        my = io.getMousePosY() / scale;
        io.setFontGlobalScale(17 * scale / 21);
        var style = ImGui.getStyle();
        style.setFramePadding(9 * scale, 6 * scale);
        style.setFrameRounding(5 * scale);
        style.setItemSpacing(7 * scale, 6 * scale);
        style.setPopupRounding(8 * scale);
        style.setScrollbarSize(7 * scale);
        style.setGrabRounding(4 * scale);
        style.setGrabMinSize(7 * scale);
    }

    static int rgb(int hex) {
        return 0xff000000 | (hex & 255) << 16 | hex & 0xff00 | (hex >> 16) & 255;
    }

    static int alpha(int color, int alpha) { return (color & 0xffffff) | alpha << 24; }

    static int color(NodeKind.Stage stage) {
        return switch (stage) {
            case SYSTEM -> ACCENT;
            case SELECTION -> rgb(0x81b4ff);
            case POINTS -> rgb(0x64d4e8);
            case PATH -> rgb(0xb8a0ff);
            case NOISE -> rgb(0xffb37a);
            case PARTS -> rgb(0x91c6f7);
            case POST -> rgb(0x89dca7);
            case UTILITY -> rgb(0xf297c1);
        };
    }

    static int color(Pin.Type type) {
        return switch (type) {
            case LIST -> rgb(0x85a9ff);
            case ENTITY -> rgb(0x5ad5ee);
            case POINT -> rgb(0xffce77);
            case ANGLES -> rgb(0xbb9bff);
            case NUMBER -> rgb(0x77dfad);
            case SUBJECT, AIM -> SUB;
            case LAYERS -> rgb(0xf5a2cb);
            case PART -> rgb(0x95bded);
            case MOTION -> rgb(0xffab78);
            case FORECAST -> rgb(0x73cfda);
            case SOURCES -> rgb(0xf6ce78);
            case AXES -> rgb(0xa9aff5);
        };
    }

    static String glyph(NodeKind.Stage stage) {
        return switch (stage) {
            case SYSTEM -> WORKFLOW;
            case SELECTION -> "\ue183";
            case POINTS -> "\ue0b0";
            case PATH -> "\ue542";
            case NOISE -> "\ue55e";
            case PARTS -> "\ue244";
            case POST -> "\ue299";
            case UTILITY -> "\ue5a0";
        };
    }

    static String glyph(NodeKind kind) {
        return switch (kind) {
            case TICK -> "\ue085";
            case OUTPUT -> "\ue155";
            case BRANCH -> "\ue0e5";
            case WAVE, N3_LAYER -> "\ue038";
            case AI -> "\ue128";
            case RANK_MIX, POINT_MIX -> "\ue5a0";
            default -> glyph(kind.stage);
        };
    }

    void at(float x, float y) { ImGui.setCursorScreenPos(x * scale, y * scale); }

    void fill(float x, float y, float width, float height, float radius, int color) {
        draw.addRectFilled(x * scale, y * scale, (x + width) * scale, (y + height) * scale, color, radius * scale);
    }

    void stroke(float x, float y, float width, float height, float radius, int color, float thickness) {
        draw.addRect(x * scale, y * scale, (x + width) * scale, (y + height) * scale, color, radius * scale, 0, thickness * scale);
    }

    void line(float x, float y, float x2, float y2, int color, float thickness) {
        draw.addLine(x * scale, y * scale, x2 * scale, y2 * scale, color, thickness * scale);
    }

    void dot(float x, float y, float r, int color) {
        draw.addCircleFilled(x * scale, y * scale, r * scale, color, 16);
    }

    void text(ImFont font, String value, float x, float cy, float size, int color) {
        draw.addText(face(font, size), Math.max(1, Math.round(size * scale)), Math.round(x * scale),
                Math.round((cy - size * .5f) * scale), color, value);
    }

    private ImFont face(ImFont font, float size) {
        if (font == icons || size * scale >= (font == bold ? 15 : 14)) return font;
        return font == bold ? smallBold : small;
    }

    float width(ImFont font, String value, float size) {
        return face(font, size).calcTextSizeAX(Math.round(size * scale), Float.MAX_VALUE, 0, value) / scale;
    }

    String fit(ImFont font, String value, float size, float maxWidth) {
        if (width(font, value, size) <= maxWidth) return value;
        int lo = 0, hi = value.length();
        while (lo + 1 < hi) {
            int mid = (lo + hi) / 2;
            if (width(font, value.substring(0, mid) + "...", size) <= maxWidth) lo = mid;
            else hi = mid;
        }
        return value.substring(0, lo) + "...";
    }

    void icon(String icon, float cx, float cy, float size, int color) {
        text(icons, icon, cx - width(icons, icon, size) * .5f, cy, size, color);
    }

    boolean inside(float x, float y, float width, float height) {
        return mx >= x && mx < x + width && my >= y && my < y + height;
    }

    boolean hit(String id, float x, float y, float width, float height) {
        at(x, y);
        boolean pressed = ImGui.invisibleButton(id, width * scale, height * scale);
        if (ImGui.isItemHovered()) ImGui.setMouseCursor(ImGuiMouseCursor.Hand);
        return pressed;
    }

    boolean button(String id, String icon, String label, float x, float y, float width, float height,
                   boolean enabled, boolean primary, String tooltip) {
        boolean clicked = hit(id, x, y, width, height);
        boolean hover = ImGui.isItemHovered() && enabled;
        int fg = !enabled ? (primary ? SUB : BORDER) : primary ? INK : hover ? TEXT : SUB;
        if (primary || hover || label != null) {
            int bg = primary ? (hover ? rgb(0xa3f0db) : ACCENT) : hover ? HOVER : FIELD;
            fill(x, y, width, height, 6, enabled ? bg : alpha(bg, 85));
        }
        float mid = x + width * .5f, cy = y + height * .5f;
        float labelWidth = label == null ? 0 : width(bold, label, 16);
        if (icon != null) icon(icon, mid - (labelWidth == 0 ? 0 : labelWidth * .5f + 4), cy, 18, fg);
        if (label != null) text(bold, label, mid - labelWidth * .5f + (icon == null ? 0 : 12), cy, 16, fg);
        if (tooltip != null && ImGui.isItemHovered(ImGuiHoveredFlags.DelayShort)) tooltip(tooltip);
        return clicked && enabled;
    }

    void tooltip(String content) {
        ImGui.pushStyleVar(imgui.flag.ImGuiStyleVar.WindowPadding, 10 * scale, 8 * scale);
        ImGui.beginTooltip();
        ImGui.pushTextWrapPos(310 * scale);
        ImGui.textUnformatted(content);
        ImGui.popTextWrapPos();
        ImGui.endTooltip();
        ImGui.popStyleVar();
    }
}
