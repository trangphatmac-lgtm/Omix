package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.Parameter;
import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationGraph;
import cn.omix.module.impl.combat.aura.RotationGraph.Link;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import cn.omix.module.impl.combat.aura.RotationPreview;
import cn.omix.ui.aura.BlueprintWires.Socket;
import imgui.ImGui;
import imgui.flag.ImDrawFlags;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiKey;
import imgui.flag.ImGuiMouseCursor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static cn.omix.ui.aura.BlueprintGeometry.HEADER;
import static cn.omix.ui.aura.BlueprintGeometry.WIDTH;
import static cn.omix.ui.aura.BlueprintUi.*;

final class BlueprintCanvas {
    private final BlueprintUi ui;
    private final BlueprintDocument doc;
    private final BlueprintWires wires;
    private final BlueprintControls controls;
    private final BlueprintMenu menu;
    private final java.util.Map<NodeKind, Node> samples = new java.util.EnumMap<>(NodeKind.class);
    private float width, top, bottom, ox, oy, zoom = 1;
    private float minZoom = .035f;
    private float grabX, grabY;
    private Node grabbed;
    private Node focused;
    private boolean moving;
    private int panButton = -1;
    private Socket drawing, hoverPin;
    private Node hoverNode;
    private Link hoverWire;
    private double hoverSince;

    BlueprintCanvas(BlueprintUi ui, BlueprintDocument doc) {
        this.ui = ui;
        this.doc = doc;
        this.wires = new BlueprintWires(ui);
        controls = new BlueprintControls(ui, doc);
        menu = new BlueprintMenu(ui, doc, this);
    }

    private float dx() { return BlueprintGeometry.scaleX(doc.graph.inline()); }
    private float dy() { return BlueprintGeometry.scaleY(doc.graph.inline()); }
    private float x(float graphX) { return ox + graphX * dx() * zoom; }
    private float y(float graphY) { return oy + graphY * dy() * zoom; }
    private float gx(float screenX) { return (screenX - ox) / (zoom * dx()); }
    private float gy(float screenY) { return (screenY - oy) / (zoom * dy()); }
    private static float bounded(float coord) { return Math.clamp(coord, -RotationGraph.POSITION_LIMIT, RotationGraph.POSITION_LIMIT); }

    private float height(NodeKind kind) {
        return height(samples.computeIfAbsent(kind, k -> new RotationGraph().add(k, 0, 0)));
    }

    private boolean showCondition(Node n) {
        return n.input(Pin.WHEN) != null || drawing != null && drawing.output()
                && drawing.pin().type == Pin.Type.NUMBER && drawing.node() != n;
    }

    private List<Pin> inputs(Node n) {
        return showCondition(n) ? n.kind.inputs : n.kind.dataInputs;
    }

    private float pins(Node n) {
        return BlueprintGeometry.pins(n, doc.graph.inline(), showCondition(n));
    }

    private float height(Node n) {
        return BlueprintGeometry.height(n, doc.graph.inline(), showCondition(n));
    }

    private Socket socket(Node node, Pin pin, boolean out) {
        float top = y(node.y);
        float offset = BlueprintGeometry.offset(node, pin, out, doc.graph.inline(), showCondition(node));
        return new Socket(node, pin, out, x(node.x + (out ? WIDTH : 0)), top + offset * zoom, top);
    }

    void layout(float w, float top, float bottom) {
        if (width != w || this.top != top || this.bottom != bottom) {
            width = w;
            this.top = top;
            this.bottom = bottom;
            doc.fitRequested = true;
        }
        if (doc.fitRequested) {
            if (focused != null && focused == doc.selected) focus(focused);
            else fit();
            doc.fitRequested = false;
        }
    }

    void autoLayout() {
        boolean changed = doc.autoLayout();
        doc.showMessage(changed ? "Nodes arranged left to right. Ctrl+Z restores the previous layout." : "Already arranged.");
        fit();
    }

    void fit() {
        focused = null;
        var routes = doc.routes();
        float left = Float.MAX_VALUE, right = -Float.MAX_VALUE, min = routes.minY, max = routes.maxY;
        for (Node n : doc.graph.nodes()) {
            left = Math.min(left, n.x);
            right = Math.max(right, n.x + WIDTH);
        }
        zoom = Math.clamp(Math.min((width - 80) / ((right - left + 40) * dx()), (bottom - top - 56) / ((max - min) * dy())), .00003f, 1.22f);
        minZoom = Math.min(.035f, zoom * .8f);
        ox = (width - (left + right + 20) * zoom * dx()) * .5f;
        oy = (top + bottom - (min + max) * zoom * dy()) * .5f;
        doc.fitRequested = false;
    }

    void focus(Node node) {
        if (node == null) return;
        focused = doc.selected = node;
        float fit = Math.min((width - 48) / (WIDTH * dx()), (bottom - top - 36) / (height(node) * dy()));
        zoom = Math.min(Math.max(zoom, 1.2f / ui.scale), fit);
        ox = width * .5f - (node.x + WIDTH * .5f) * zoom * dx();
        oy = (top + bottom) * .5f - (node.y + height(node) * .5f) * zoom * dy();
    }

    void reveal(Node node) {
        if (node == null) return;
        // Pan just enough to make the new controls accessible, retaining the user's working zoom.
        if (zoom * ui.scale < .5f || height(node) * dy() * zoom > bottom - top - 40 || WIDTH * dx() * zoom > width - 60) {
            focus(node);
            return;
        }
        focused = null;
        float l = x(node.x), r = x(node.x + WIDTH);
        float t = y(node.y), b = y(node.y + height(node));
        ox += Math.clamp(0, 30 - l, width - 30 - r);
        oy += Math.clamp(0, top + 20 - t, bottom - 20 - b);
    }

    private void zoomAt(float cx, float cy, float factor) {
        focused = null;
        float px = gx(cx), py = gy(cy);
        zoom = Math.clamp(zoom * factor, minZoom, 2.1f);
        ox = cx - px * zoom * dx();
        oy = cy - py * zoom * dy();
    }

    void zoom(float factor) { zoomAt(width * .5f, (top + bottom) * .5f, factor); }
    int percent() { return Math.round(zoom * 100); }
    boolean inside() { return ui.inside(0, top, width, bottom - top); }
    boolean busy() { return drawing != null || grabbed != null || panButton >= 0; }

    void cancel() {
        drawing = null;
        grabbed = null;
        moving = false;
        panButton = -1;
    }

    void render(NodeKind adding, RotationPreview preview) {
        boolean over = ImGui.isWindowHovered(ImGuiHoveredFlags.AllowWhenBlockedByActiveItem) && inside();
        if (over && !busy() && !ImGui.isAnyItemActive() && adding == null && ImGui.getIO().getMouseWheel() != 0)
            zoomAt(ui.mx, ui.my, (float) Math.pow(1.14, ImGui.getIO().getMouseWheel()));

        if (over && !busy()) wires.view(doc.routes(), ox, oy, zoom * dx(), zoom * dy());
        locate(over);
        if (adding == null) interact(over);
        wires.view(doc.routes(), ox, oy, zoom * dx(), zoom * dy());
        ImGui.pushClipRect(0, top * ui.scale, width * ui.scale, bottom * ui.scale, true);
        ui.fill(0, top, width, bottom - top, 0, CANVAS);
        grid();
        Link highlight = hoverWire != null && (adding == null || doc.canInsert(adding, hoverWire)) ? hoverWire : null;
        for (Node node : doc.graph.nodes()) {
            for (Link edge : node.links()) {
                if (edge == highlight) continue;
                boolean dim = preview != null && (!preview.running(node.id) || !preview.running(edge.from().id));
                drawWire(edge, false, dim);
            }
        }
        if (highlight != null) drawWire(highlight, true, false);
        for (Node node : doc.graph.nodes()) if (node != doc.selected) paint(node);
        if (doc.selected != null) {
            float before = height(doc.selected);
            paint(doc.selected);
            if (height(doc.selected) > before) reveal(doc.selected);
        }
        if (drawing != null) wires.preview(drawing, zoom, hoverPin != null && connectionError() != null);
        if (adding != null && over) {
            int accent = color(adding.stage);
            float w = WIDTH * zoom * dx(), h = height(adding) * zoom * dy();
            boolean replace = replaceOnDrop(adding);
            float left = replace ? x(hoverNode.x) : ui.mx - w / 2;
            float y = replace ? y(hoverNode.y) : ui.my - h / 2;
            ui.fill(left, y, w, h, 8, alpha(CARD, 232));
            ui.stroke(left, y, w, h, 8, accent, 2);
            String action = replace ? "Replace with" : doc.canInsert(adding, hoverWire) ? "Insert" : "Add";
            ui.text(ui.regular, action, left + 13 * zoom, y + h / 2 - 11 * zoom, 15 * zoom, SUB);
            ui.text(ui.bold, adding.title, left + 13 * zoom, y + h / 2 + 11 * zoom, 18 * zoom, accent);
        }
        ImGui.popClipRect();
        menu.render();
        if (adding == null && over) hints();
    }

    private void drawWire(Link edge, boolean highlight, boolean dim) {
        wires.draw(socket(edge.from(), edge.output(), true), socket(edge.to(), edge.input(), false), zoom, highlight, dim);
    }

    private void locate(boolean over) {
        Node oldNode = hoverNode;
        Socket oldPin = hoverPin;
        Link oldWire = hoverWire;
        hoverNode = null;
        hoverWire = null;
        hoverPin = null;
        if (!over) return;
        for (Node node : doc.graph.nodes()) if (node != doc.selected) pick(node);
        if (doc.selected != null) pick(doc.selected);
        if (hoverNode == null && hoverPin == null && !busy()) {
            float nearest = 49;
            for (Node node : doc.graph.nodes()) {
                for (Link edge : node.links()) {
                    float distance = wires.distance(socket(edge.from(), edge.output(), true), socket(node, edge.input(), false), zoom);
                    if (distance < nearest) {
                        nearest = distance;
                        hoverWire = edge;
                    }
                }
            }
        }
        if (oldNode != hoverNode || !java.util.Objects.equals(hoverPin, oldPin) || !java.util.Objects.equals(hoverWire, oldWire)) hoverSince = ImGui.getTime();
    }

    private void pick(Node node) {
        float left = x(node.x), right = x(node.x + WIDTH);
        if (!ui.inside(left - 14, y(node.y), right - left + 28, height(node) * zoom * dy())) return;
        if (ui.mx >= left && ui.mx <= right) {
            hoverNode = node;
            hoverPin = null;
        }
        if (zoom * ui.scale < .12f) return;
        boolean out = ui.mx > (left + right) * .5f;
        for (Pin pin : out ? node.kind.outputs : inputs(node)) {
            Socket candidate = socket(node, pin, out);
            float dx = ui.mx - candidate.x(), dy = ui.my - candidate.y();
            if (dx * dx + dy * dy <= Math.pow(Math.clamp(12 * zoom, 7, 16), 2)) {
                hoverPin = candidate;
                hoverNode = node;
                break;
            }
        }
    }

    private void interact(boolean over) {
        if (over && !busy()) {
            if (ImGui.isMouseClicked(1) && hoverPin != null) {
                if (hoverPin.output()) doc.disconnectOutput(hoverPin.node(), hoverPin.pin());
                else doc.disconnect(hoverPin.node().input(hoverPin.pin()));
            } else if (ImGui.isMouseClicked(1) && hoverWire != null) {
                doc.disconnect(hoverWire);
                hoverWire = null;
            } else if (ImGui.isMouseClicked(1) && hoverNode != null && !ImGui.isAnyItemActive()) {
                menu.open(hoverNode, null);
            } else if (ImGui.isMouseClicked(1) || ImGui.isMouseClicked(2)
                    || ImGui.isMouseClicked(0) && ImGui.isKeyDown(ImGuiKey.Space)) {
                panButton = ImGui.isMouseClicked(2) ? 2 : ImGui.isMouseClicked(1) ? 1 : 0;
            } else if (ImGui.isMouseClicked(0)) {
                if (hoverPin != null) {
                    drawing = hoverPin;
                } else if (hoverNode != null) {
                    doc.selected = hoverNode;
                    if (zoom * ui.scale < .12f) {
                        focus(hoverNode);
                        return;
                    }
                    boolean field = doc.graph.inline() && BlueprintControls.height(hoverNode) > 0
                            && ui.my > y(hoverNode.y) + pins(hoverNode) * zoom;
                    if (field && zoom * ui.scale < .32f) focus(hoverNode);
                    if (!field) {
                        grabbed = hoverNode;
                        grabX = gx(ui.mx) - grabbed.x;
                        grabY = gy(ui.my) - grabbed.y;
                        if (ImGui.isMouseDoubleClicked(0)) focus(hoverNode);
                    }
                } else {
                    panButton = 0;
                }
            }
        }
        if (panButton >= 0) {
            ImGui.setMouseCursor(ImGuiMouseCursor.ResizeAll);
            if (!ImGui.isMouseDown(panButton)) {
                if (panButton == 0 && !ImGui.isMouseDragging(0, 3) && !moving) doc.selected = null;
                panButton = -1;
                moving = false;
            } else if (ImGui.isMouseDragging(panButton, 2)) {
                moving = true;
                focused = null;
                ox += ImGui.getIO().getMouseDeltaX() / ui.scale;
                oy += ImGui.getIO().getMouseDeltaY() / ui.scale;
            }
        } else if (grabbed != null) {
            if (!ImGui.isMouseDown(0)) {
                grabbed = null;
                moving = false;
            } else if (ImGui.isMouseDragging(0, 3)) {
                if (!moving) doc.beginMove();
                moving = true;
                float px = gx(ui.mx) - grabX, py = gy(ui.my) - grabY;
                boolean snap = ImGui.getIO().getKeyShift();
                doc.move(grabbed, bounded(snap ? Math.round(px / 12) * 12 : px),
                        bounded(snap ? Math.round(py / 12) * 12 : py));
            }
        } else if (drawing != null && !ImGui.isMouseDown(0)) {
            Link link = drawing.to(hoverPin);
            if (over && link != null) doc.connect(link);
            else if (over && !drawing.output() && drawing.pin().component() && (hoverPin == null || drawing.equals(hoverPin))) {
                menu.open(drawing.node(), drawing.pin());
            } else if (over && hoverPin != null && hoverPin.node() != drawing.node()) {
                doc.showMessage("Connect an output to an input");
            }
            drawing = null;
        }
    }

    private String connectionError() {
        Link link = drawing.to(hoverPin);
        return link == null ? "Connect an output to an input" :
                doc.graph.connectionError(link.from(), link.output(), link.to(), link.input());
    }

    private void hints() {
        if (hoverPin != null) ImGui.setMouseCursor(ImGuiMouseCursor.Hand);
        if (drawing != null && hoverPin != null && !drawing.equals(hoverPin)) {
            String error = connectionError();
            ui.tooltip(error == null ? "Release to connect" : error);
        } else if (!busy() && ImGui.getTime() - hoverSince > .55) {
            if (hoverPin != null) {
                Pin pin = hoverPin.pin();
                String type = switch (pin.type) {
                    case LIST -> "Target list";
                    case ENTITY -> "Living entity";
                    case POINT -> "World position";
                    case ANGLES -> "Yaw and pitch";
                    case NUMBER -> pin == Pin.WHEN ? "Enabled at 0.5 and above" : "Number";
                    case AIM -> "Point or rotation";
                    case SUBJECT -> "Target, point or rotation";
                    case PART -> "Settings";
                    case MOTION -> "Noise3 mouse settings";
                    case FORECAST -> "Noise3 prediction";
                    case SOURCES -> "Noise3 point sources";
                    case AXES -> "Noise3 axis settings";
                    case LAYERS -> "Weighted noise layers";
                };
                ui.tooltip((pin.channel() == null ? pin.label : pin.channel()) + "  /  " + type + (pin.optional ? " (optional)" : "")
                        + (pin.component() && !hoverPin.output() ? "\nClick to add a part. Drag to connect." : "\nDrag to link.")
                        + " Right-click to disconnect.");
            } else if (hoverNode != null && ui.my < y(hoverNode.y) + HEADER * zoom) {
                String share = doc.weights.hint(hoverNode);
                ui.tooltip(hoverNode.kind.family() + "   /   " + hoverNode.kind.title + "   #" + hoverNode.id
                        + "\n" + hoverNode.kind.description + (share == null ? "" : "\n\n" + share));
            } else if (hoverWire != null) {
                ui.tooltip(hoverWire.from().kind.title + "  >  " + hoverWire.to().kind.title
                        + "\nRight-click to disconnect.");
            }
        }
    }

    private boolean replaceOnDrop(NodeKind kind) {
        return hoverNode != null && hoverNode.kind != kind && !ImGui.getIO().getKeyShift()
                && doc.graph.canReplace(hoverNode, kind);
    }

    private boolean free(NodeKind kind, float x, float y) {
        for (Node node : doc.graph.nodes()) {
            if (Math.abs(node.x - x) < WIDTH + 18 && y < node.y + height(node) + 15
                    && y + height(kind) + 15 > node.y) return false;
        }
        return true;
    }

    void add(NodeKind kind, boolean drop, boolean duplicate) {
        if (drop && replaceOnDrop(kind)) {
            doc.selected = hoverNode;
            doc.replace(kind);
            return;
        }
        float px = gx(drop ? ui.mx : width * .5f) - WIDTH / 2;
        float py = gy(drop ? ui.my : (top + bottom) * .5f) - height(kind) / 2;
        Link insert = drop && doc.canInsert(kind, hoverWire) ? hoverWire : null;
        boolean makeRoom = insert != null && !free(kind, px, py);
        if (makeRoom) {
            px = insert.to().x;
            py = insert.to().y;
        }
        if (!drop) {
            // Choose the nearest free patch, preferring positions already on screen.
            float best = Float.MAX_VALUE, bestX = px, bestY = py;
            for (int row = -9; row <= 9; row++) {
                for (int col = -10; col <= 10; col++) {
                    float tx = px + col * 108, ty = py + row * 86;
                    boolean visible = x(tx) > 12 && y(ty) > top + 12 && x(tx + WIDTH) < width - 12
                            && y(ty + height(kind)) < bottom - 12;
                    float weight = col * col + row * row + (visible ? 0 : 500);
                    if (weight >= best) continue;
                    if (free(kind, tx, ty)) {
                        best = weight;
                        bestX = tx;
                        bestY = ty;
                    }
                }
            }
            px = bestX;
            py = bestY;
        }
        if (!doc.add(kind, bounded(px), bounded(py), duplicate, insert)) return;
        if (makeRoom) {
            // Keep the insertion and the adjacent row layout in one undo step.
            for (Node node : doc.graph.nodes()) {
                if (node != doc.selected && node.x >= px && node.y + height(node) > py
                        && node.y < py + height(kind)) node.x = bounded(node.x + WIDTH + 58);
            }
            fit();
        }
        if (!drop) reveal(doc.selected);
    }

    private void grid() {
        float pitch = 24 * zoom;
        while (pitch < 17) pitch *= 2;
        while (pitch > 36) pitch /= 2;
        float major = pitch * 4;
        for (float x = ox % major; x < width; x += major) ui.line(x, top, x, bottom, rgb(0x191d24), .85f);
        for (float y = top + (oy - top) % major; y < bottom; y += major) ui.line(0, y, width, y, rgb(0x191d24), .85f);
        for (float x = ox % pitch; x < width; x += pitch) {
            for (float y = top + (oy - top) % pitch; y < bottom; y += pitch)
                ui.fill(x - .8f, y - .8f, 1.6f, 1.6f, 0, rgb(0x323843));
        }
    }

    private void paint(Node n) {
        float x = x(n.x), y = y(n.y), z = zoom, w = WIDTH * z * dx(), h = height(n) * z * dy();
        if (x + w < -12 || y + h < top - 12 || x > width + 12 || y > bottom + 12) return;
        int accent = n.kind.part() ? color(n.kind.outputs.getFirst().type) : color(n.kind.stage);
        boolean selected = n == doc.selected, invalid = n == doc.invalid;
        if (z * ui.scale < .12f) {
            ui.fill(x, y, w, h, 0, selected ? accent : invalid ? ERROR : alpha(accent, 110));
            return;
        }
        float r = 9 * z;
        ui.fill(x - 2, y + 5, w + 4, h + 2, r + 2, alpha(rgb(0), 54));
        ui.fill(x, y, w, h, r, CARD);
        float s = ui.scale;
        ui.draw.addRectFilled(x*s, y*s, (x+w)*s, (y+HEADER*z)*s, alpha(accent, 34), r*s, ImDrawFlags.RoundCornersTop);
        ui.line(x, y + HEADER * z, x + w, y + HEADER * z, alpha(accent, 48), 1);
        if (selected || invalid) ui.stroke(x - 2, y - 2, w + 4, h + 4, r + 2, alpha(invalid ? ERROR : accent, 48), 4);
        ui.stroke(x, y, w, h, r, invalid ? ERROR : selected ? accent : hoverNode == n ? MUTED : BORDER,
                selected || invalid ? 1.8f : 1);
        float titleSize = Math.clamp(14 / s, 18 * z, (doc.graph.inline() ? 23 : 21.5f) * z);
        ui.icon(glyph(n.kind), x + 18 * z, y + 19 * z, 18 * z, accent);
        String badge = doc.weights.badge(n);
        float badgeSize = Math.clamp(12 / s, 14 * z, 17 * z);
        float badgeWidth = badge == null ? 0 : ui.width(ui.bold, badge, badgeSize) + 13 * z;
        if (badge != null && w - badgeWidth - 53 * z > ui.width(ui.bold, n.kind.title, titleSize)) {
            ui.fill(x + w - badgeWidth - 9 * z, y + 8 * z, badgeWidth, 22 * z, 5 * z, alpha(accent, 25));
            ui.text(ui.bold, badge, x + w - badgeWidth - 2.5f * z, y + 19 * z, badgeSize, accent);
        }
        ui.text(ui.bold, ui.fit(ui.bold, n.kind.title, titleSize, w - 41 * z),
                x + 34 * z, y + 19 * z, titleSize, TEXT);
        if (doc.invalid == null && !doc.active.contains(n)) ui.dot(x + w - 11 * z, y + 19 * z, 3 * z, MUTED);
        for (Pin p : inputs(n)) paintPin(n, p, false);
        for (Pin p : n.kind.outputs) paintPin(n, p, true);
        if (z * s < .32f) {
            if (doc.graph.inline()) controls.miniature(n, x + 13 * z, y + (pins(n) + 7) * z, w - 26 * z, z);
            return;
        }
        float cut = y + pins(n) * z;
        ui.line(x + 10 * z, cut - 2 * z, x + w - 10 * z, cut - 2 * z, LINE, 1);
        if (doc.graph.inline() && BlueprintControls.height(n) > 0) {
            boolean blocked = busy() || hoverNode != null && hoverNode != n || hoverPin != null;
            controls.inline(n, x + 13 * z, cut + 7 * z, w - 26 * z, z, blocked);
            return;
        }
        String detail = invalid ? doc.detail : summary(n);
        float summarySize = Math.clamp(11 / s, 14.5f * z, 18.5f * z);
        ui.text(ui.regular, ui.fit(ui.regular, detail, summarySize, w - 24 * z),
                x + 12 * z, y + h - 13.5f * z, summarySize, invalid ? ERROR : MUTED);
    }

    private void paintPin(Node n, Pin pin, boolean out) {
        Socket socket = socket(n, pin, out);
        float cx = socket.x(), cy = socket.y(), z = zoom;
        boolean linked = out ? doc.outputs.getOrDefault(n, Set.of()).contains(pin) : n.input(pin) != null;
        boolean hover = socket.equals(hoverPin);
        int tint = color(!out && linked ? n.input(pin).output().type : pin.type);
        if (drawing != null && drawing.output() != out) {
            if (!(out ? drawing.pin().accepts(pin) : pin.accepts(drawing.pin()))) tint = BORDER;
            if (hover) tint = connectionError() != null ? ERROR : ACCENT;
        }
        if (hover) ui.dot(cx, cy, 11 * z, alpha(tint, 55));
        ui.dot(cx, cy, 6.8f * z, CARD);
        ui.dot(cx, cy, 5.4f * z, tint);
        if (!linked) ui.dot(cx, cy, 3.4f * z, CARD);
        if (!out && !linked && pin.component() && drawing == null && z * ui.scale >= .6f) {
            ui.line(cx - 2.1f * z, cy, cx + 2.1f * z, cy, tint, 1.1f * z);
            ui.line(cx, cy - 2.1f * z, cx, cy + 2.1f * z, tint, 1.1f * z);
        }
        if (z * ui.scale < .32f || doc.graph.inline() && !out && pin.channel() != null) return;
        float font = Math.clamp(12 / ui.scale, 15 * z, (doc.graph.inline() ? 20 : 17) * z);
        float left = out ? cx - 14 * z - ui.width(ui.regular, pin.label, font) : cx + 14 * z;
        ui.text(ui.regular, pin.label, left, cy, font, hover ? TEXT : linked ? SUB : MUTED);
    }

    private static String summary(Node node) {
        return switch (node.kind) {
            case TICK -> "Every player tick";
            case OUTPUT -> (node.flag("Silent") ? "Silent" : "Camera") + "   /   " + node.text("Axes");
            case SCORE -> node.flag("Higher wins") ? "Highest score first" : "Lowest score first";
            case AI -> "Placeholder model";
            case DIRECT -> "Instant turn";
            case LEGIT_TEST -> "Camera rotation";
            case NONE -> "Pass through";
            default -> {
                List<Parameter> parameters = node.kind.parameters;
                if (parameters.isEmpty()) yield node.kind.stage.label;
                if (node.kind == NodeKind.N3_LAYER) yield node.text("Wave") + "   /   " + number(node.number("Weight"));
                String key = parameters.getFirst().name();
                yield switch (node.get(key)) {
                    case Parameter.Range r -> parameters.getFirst().label() + "   " + number(r.low()) + " - " + number(r.high());
                    case Double d -> key + "   " + number(d);
                    case Boolean b -> key + (b ? " on" : " off");
                    default -> node.text(key);
                };
            }
        };
    }

    private static String number(double d) {
        return BigDecimal.valueOf(Math.round(d * 100) / 100d).stripTrailingZeros().toPlainString();
    }
}
