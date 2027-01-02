package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationGraph.Link;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import static cn.omix.ui.aura.BlueprintUi.*;

/** Curves and hit testing share the same control points, including the return between two rows. */
final class BlueprintWires {
    record Socket(Node node, Pin pin, boolean output, float x, float y, float top) {
        Link to(Socket end) {
            if (end == null || output == end.output) return null;
            return output ? new Link(node, pin, end.node, end.pin) : new Link(end.node, end.pin, node, pin);
        }
    }

    private final BlueprintUi ui;
    private BlueprintRoutes routes;
    private float ox, oy, sx, sy;
    private float zoom, nearest;
    private boolean testing;

    BlueprintWires(BlueprintUi ui) { this.ui = ui; }

    void view(BlueprintRoutes routes, float ox, float oy, float sx, float sy) {
        this.routes = routes;
        this.ox = ox;
        this.oy = oy;
        this.sx = sx;
        this.sy = sy;
    }

    float distance(Socket from, Socket to, float zoom) {
        testing = true;
        nearest = Float.POSITIVE_INFINITY;
        this.zoom = zoom;
        route(from, to);
        return nearest;
    }

    void draw(Socket from, Socket to, float zoom, boolean focus, boolean dim) {
        testing = false;
        this.zoom = zoom;
        float thickness = Math.max(1.3f, 2.35f * zoom) + (focus ? 1.6f : 0);
        int tint = alpha(color(from.pin.type), focus ? 255 : dim ? 52 : 235);
        // Separate wires visually where fixed socket order forces a crossing.
        if ((focus || !dim) && zoom * ui.scale >= .32f) stroke(from, to, CANVAS, thickness + 3);
        stroke(from, to, tint, thickness);
    }

    private void stroke(Socket from, Socket to, int tint, float thickness) {
        ui.draw.pathLineTo(from.x * ui.scale, from.y * ui.scale);
        route(from, to);
        ui.draw.pathStroke(tint, 0, thickness * ui.scale);
    }

    void preview(Socket socket, float zoom, boolean invalid) {
        testing = false;
        this.zoom = zoom;
        int tint = invalid ? ERROR : color(socket.pin.type);
        float x = socket.output ? socket.x : ui.mx, y = socket.output ? socket.y : ui.my;
        ui.draw.pathLineTo(x * ui.scale, y * ui.scale);
        direct(x, y, socket.output ? ui.mx : socket.x, socket.output ? ui.my : socket.y);
        ui.draw.pathStroke(tint, 0, 2.6f * ui.scale);
    }

    private void route(Socket from, Socket to) {
        float x = from.x, y = from.y, endX = to.x, endY = to.y;
        var spans = routes.paths.get(to.node.input(to.pin));
        if (spans != null) {
            for (var span : spans) {
                float left = ox + span.left() * sx, right = ox + span.right() * sx;
                float lane = oy + span.y() * sy;
                direct(x, y, left, lane);
                straight(left, lane, right, lane);
                x = right;
                y = lane;
            }
            direct(x, y, endX, endY);
            return;
        }
        if (endX >= x - 25 * zoom || Math.abs(endY - y) < 185 * zoom) {
            direct(x, y, endX, endY);
            return;
        }
        float direction = Math.signum(endY - y);
        float lower = direction > 0 ? to.top : from.top;
        int index = to.node.kind.inputs.indexOf(to.pin);
        int inverse = Math.max(0, to.node.kind.dataInputs.size() - 1 - index);
        float lane = lower - (to.pin.component() ? 35 + index * 5 : 30 + index * 15) * zoom;
        float right = x + (28 + inverse * 16) * zoom;
        float left = endX - (28 + index * 16) * zoom;
        float radius = Math.min(18 * zoom, Math.min(Math.abs(lane - y), Math.abs(lane - endY)) * .4f);
        float dy = direction * radius;
        segment(x, y, right, y, right, y, right, y + dy);
        straight(right, y + dy, right, lane - dy);
        segment(right, lane - dy, right, lane, right, lane, right - radius, lane);
        straight(right - radius, lane, left + radius, lane);
        segment(left + radius, lane, left, lane, left, lane, left, lane + dy);
        straight(left, lane + dy, left, endY - dy);
        segment(left, endY - dy, left, endY, left, endY, endX, endY);
    }

    private void direct(float x, float y, float endX, float endY) {
        float bend = Math.max(30 * zoom, Math.min(220 * zoom, .48f * Math.abs(endX - x) + .22f * Math.abs(endY - y)));
        // Identical horizontal controls keep parallel wires in port order, even on steep turns.
        if (endX > x) bend = .52f * (endX - x);
        segment(x, y, x + bend, y, endX - bend, endY, endX, endY);
    }

    private void straight(float x, float y, float endX, float endY) {
        if (testing) check(x, y, endX, endY);
        else ui.draw.pathLineTo(endX * ui.scale, endY * ui.scale);
    }

    private void segment(float x, float y, float ax, float ay, float bx, float by, float ex, float ey) {
        if (!testing) {
            float s = ui.scale;
            ui.draw.pathBezierCubicCurveTo(ax * s, ay * s, bx * s, by * s, ex * s, ey * s);
            return;
        }
        float px = x, py = y;
        for (int i = 1; i <= 24; i++) {
            float t = i / 24f, u = 1 - t;
            float nx = u*u*u*x + 3*u*u*t*ax + 3*u*t*t*bx + t*t*t*ex;
            float ny = u*u*u*y + 3*u*u*t*ay + 3*u*t*t*by + t*t*t*ey;
            check(px, py, nx, ny);
            px = nx;
            py = ny;
        }
    }

    private void check(float x, float y, float ex, float ey) {
        float dx = ex - x, dy = ey - y;
        float t = Math.clamp(((ui.mx - x) * dx + (ui.my - y) * dy) / Math.max(.001f, dx*dx + dy*dy), 0, 1);
        float a = x + dx * t - ui.mx, b = y + dy * t - ui.my;
        nearest = Math.min(nearest, a*a + b*b);
    }
}
