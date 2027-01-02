package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.RotationGraph;
import cn.omix.module.impl.combat.aura.RotationGraph.Link;

import java.util.*;

import static cn.omix.ui.aura.BlueprintGeometry.*;

/** Horizontal passages through intermediate columns, derived from saved card positions.
 * No bend points or artificial links need to be stored in the blueprint. */
final class BlueprintRoutes {
    private static final float MARGIN = 14, SEPARATION = 10;
    private static final int MAX_SPANS = RotationGraph.MAX_NODES * 12;

    private record Wire(Link link, float start, float end, float from, float to) {}

    private static final class Column {
        final float left;
        float right;
        final TreeMap<Float, Float> occupied = new TreeMap<>();

        Column(float x) { left = x; }

        void block(float low, float high) {
            var prev = occupied.floorEntry(low);
            if (prev != null && prev.getValue() >= low) low = prev.getKey();
            var next = occupied.ceilingEntry(low);
            while (next != null && next.getKey() <= high) {
                high = Math.max(high, next.getValue());
                occupied.remove(next.getKey());
                next = occupied.ceilingEntry(low);
            }
            occupied.put(low, high);
        }

        float reserve(float y) {
            var row = occupied.floorEntry(y);
            if (row != null && y < row.getValue()) {
                float top = row.getKey(), bottom = row.getValue();
                y = y - top <= bottom - y ? top : bottom;
            }
            block(y - SEPARATION, y + SEPARATION);
            return y;
        }
    }

    final Map<Link, List<Span>> paths = new HashMap<>();
    float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;

    BlueprintRoutes(BlueprintDocument doc) {
        RotationGraph graph = doc.graph;
        boolean inline = graph.inline();
        var columns = new TreeMap<Float, Column>();
        var wires = new ArrayList<Wire>();
        var nodes = new ArrayList<>(graph.nodes());
        nodes.sort(Comparator.comparingDouble(n -> n.x));
        Column column = null;
        for (var node : nodes) {
            if (column == null || node.x >= column.right + MARGIN) {
                column = new Column(node.x);
                columns.put(node.x, column);
            }
            column.right = node.x + WIDTH;
            float bottom = node.y + height(node, inline);
            column.block(node.y - MARGIN, Math.max(bottom, node.y + height(node, !inline)) + MARGIN);
            minY = Math.min(minY, node.y);
            maxY = Math.max(maxY, bottom);
            for (Link link : node.links()) {
                float start = link.from().x + WIDTH;
                if (node.x - start < WIDTH + 2 * MARGIN) continue;
                float from = link.from().y + port(link.from(), link.output(), true, inline);
                float to = node.y + port(node, link.input(), false, inline);
                wires.add(new Wire(link, start, node.x, from, to));
            }
        }

        if (wires.isEmpty()) return;
        if (BlueprintLayout.onGrid(nodes)) {
            // Rebuild the same lanes after undo or reload. Manual moves only change the routing,
            // never the saved positions of other cards.
            var layout = doc.layout();
            if (layout.matches()) {
                paths.putAll(layout.paths);
                for (var spans : paths.values()) {
                    for (var slot : spans) {
                        minY = Math.min(minY, slot.y());
                        maxY = Math.max(maxY, slot.y());
                    }
                }
                if (paths.size() == wires.size()) return;
            }
        }
        wires.sort(Comparator.comparingDouble(Wire::from).thenComparingDouble(Wire::to));
        int spans = 0;
        float top = minY - MARGIN, bottom = maxY + MARGIN;
        for (var wire : wires) {
            if (paths.containsKey(wire.link)) continue;
            List<Span> path = new ArrayList<>();
            for (Column c : columns.subMap(wire.start + MARGIN, true, wire.end, false).values()) {
                if (c.right > wire.end - MARGIN) break;
                // A pathological fan-out can skip millions of columns in total. Keep the cache bounded.
                if (++spans > MAX_SPANS) {
                    float y = wire.from + wire.to <= top + bottom ? top : bottom;
                    path.clear();
                    path.add(new Span(wire.start + MARGIN, wire.end - MARGIN, y));
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                    break;
                }
                float t = ((c.left + c.right) * .5f - wire.start) / (wire.end - wire.start);
                float y = c.reserve(wire.from + t * (wire.to - wire.from));
                path.add(new Span(c.left, c.right, y));
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
            }
            if (!path.isEmpty()) paths.put(wire.link, path);
        }
    }
}
