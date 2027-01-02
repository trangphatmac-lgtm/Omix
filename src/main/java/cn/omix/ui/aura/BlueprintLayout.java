package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.RotationGraph;
import cn.omix.module.impl.combat.aura.RotationGraph.Link;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import java.util.*;

import static cn.omix.ui.aura.BlueprintGeometry.*;

/** A layered layout for the blueprint DAG. All work happens on temporary vertices, never on the program. */
final class BlueprintLayout {
    private static final float STEP = WIDTH + 66, GAP = 32, GROUP_GAP = 74;
    private static final int MAX_LANES = RotationGraph.MAX_NODES * 6;

    private record Position(float x, float y) {}

    private static final class Vertex {
        final Node node;
        final Link link;
        final float height;
        final List<Contact> left = new ArrayList<>(), right = new ArrayList<>();
        int column, pending, order, best;
        float y, key;

        Vertex(Node node, Link link) {
            this.node = node;
            this.link = link;
            height = node == null ? 0 : (float) Math.ceil(clearance(node));
        }

        void connect(Vertex target, Link wire, float sourcePort, float targetPort) {
            right.add(new Contact(target, wire, sourcePort, targetPort));
            target.left.add(new Contact(this, wire, targetPort, sourcePort));
        }

        float space() { return node == null ? 16 : height + GAP; }
    }

    private record Contact(Vertex other, Link wire, float here, float there) {
        float position() { return other.order + there / Math.max(1, other.height); }
        float desiredY() { return other.y + there - here; }
    }

    final Map<Link, List<Span>> paths = new HashMap<>();
    private final Map<Node, Position> positions = new LinkedHashMap<>();
    private int lanes;

    static boolean onGrid(List<Node> nodes) {
        for (Node node : nodes) if (node.x % STEP != 0 || node.y != Math.round(node.y)) return false;
        return true;
    }

    boolean matches() {
        for (var e : positions.entrySet()) {
            Node n = e.getKey();
            if (n.x != e.getValue().x || n.y != e.getValue().y) return false;
        }
        return true;
    }

    void apply() {
        positions.forEach((n, p) -> {
            n.x = p.x;
            n.y = p.y;
        });
    }

    BlueprintLayout(RotationGraph graph) {
        Map<Node, Vertex> vertices = new LinkedHashMap<>();
        for (Node node : graph.nodes()) vertices.put(node, new Vertex(node, null));
        for (Vertex v : vertices.values()) {
            for (var link : v.node.links()) {
                vertices.get(link.from()).connect(v, link, port(link.from(), link.output(), true, graph.inline()),
                        port(v.node, link.input(), false, graph.inline()));
            }
        }

        // Pack connected components together. Put the output first and keep scratch cards out of its rows.
        var roots = new ArrayList<>(vertices.values());
        roots.sort(Comparator.comparingInt((Vertex v) -> v.node.kind == NodeKind.OUTPUT ? 0
                : v.node.kind == NodeKind.TICK ? 1 : v.left.isEmpty() && v.right.isEmpty() ? 3 : 2)
                .thenComparingInt(v -> v.node.id));
        var remaining = new HashSet<>(roots);
        int wrap = Math.max(4, (int) Math.ceil(Math.sqrt(roots.size() * 1.7)));
        int start = 0;
        float top = 0, bottom = 0;
        for (Vertex root : roots) {
            if (!remaining.remove(root)) continue;
            List<Vertex> group = component(root, remaining);
            int count = rank(group);
            if (start > 0 && start + count > wrap) {
                start = 0;
                top = bottom + GROUP_GAP;
            }
            if (count > 1) align(group, count);
            float min = Float.POSITIVE_INFINITY;
            for (Vertex v : group) min = Math.min(min, v.y);
            for (Vertex v : group) {
                float y = Math.round(top + v.y - min);
                float x = (start + v.column) * STEP;
                if (v.node != null) positions.put(v.node, new Position(x, y));
                else paths.computeIfAbsent(v.link, k -> new ArrayList<>()).add(new Span(x, x + WIDTH, y));
                bottom = Math.max(bottom, y + v.height);
            }
            wrap = Math.max(wrap, count);
            start += count + (count > 1 ? 1 : 0);
        }
    }

    private static List<Vertex> component(Vertex root, Set<Vertex> remaining) {
        List<Vertex> group = new ArrayList<>();
        group.add(root);
        for (int i = 0; i < group.size(); i++) {
            Vertex v = group.get(i);
            for (Contact c : v.left) if (remaining.remove(c.other)) group.add(c.other);
            for (Contact c : v.right) if (remaining.remove(c.other)) group.add(c.other);
        }
        return group;
    }

    /** Earliest possible columns, then push short feeder chains up against their first consumer. */
    private static int rank(List<Vertex> group) {
        var order = new ArrayList<Vertex>(group.size());
        for (Vertex v : group) {
            v.pending = v.left.size();
            if (v.pending == 0) order.add(v);
        }
        int max = 0;
        for (int i = 0; i < order.size(); i++) {
            Vertex v = order.get(i);
            max = Math.max(max, v.column);
            for (Contact c : v.right) {
                c.other.column = Math.max(c.other.column, v.column + 1);
                if (--c.other.pending == 0) order.add(c.other);
            }
        }
        for (Vertex v : order.reversed()) {
            if (v.right.isEmpty() || v.left.size() > v.right.size()) continue;
            v.column = max;
            for (Contact c : v.right) v.column = Math.min(v.column, c.other.column - 1);
        }
        return max + 1;
    }

    private void align(List<Vertex> group, int count) {
        var columns = new ArrayList<List<Vertex>>(count);
        for (int i = 0; i < count; i++) columns.add(new ArrayList<>());
        for (Vertex v : group) columns.get(v.column).add(v);

        // Reserve a lane through skipped columns. Limit temporary work for very dense fan-outs.
        for (Vertex source : List.copyOf(group)) {
            for (Contact c : List.copyOf(source.right)) {
                int skip = c.other.column - source.column - 1;
                if (skip <= 0 || lanes + skip > MAX_LANES) continue;
                lanes += skip;
                source.right.remove(c);
                c.other.left.remove(new Contact(source, c.wire, c.there, c.here));
                Vertex prior = source;
                for (int i = source.column + 1; i < c.other.column; i++) {
                    Vertex lane = new Vertex(null, c.wire);
                    lane.column = i;
                    group.add(lane);
                    columns.get(i).add(lane);
                    prior.connect(lane, c.wire, prior == source ? c.here : 0, 0);
                    prior = lane;
                }
                prior.connect(c.other, c.wire, 0, c.there);
            }
        }

        order(columns);
        for (var column : columns.reversed()) place(column, true);
        for (int pass = 0; pass < 16; pass++) {
            for (var column : pass % 2 == 0 ? columns : columns.reversed()) place(column, false);
        }
    }

    private static void order(List<List<Vertex>> columns) {
        for (var column : columns) index(column);
        int best = Integer.MAX_VALUE;
        for (int pass = 0; pass < 6; pass++) {
            boolean forward = pass % 2 == 1;
            for (var column : forward ? columns : columns.reversed()) {
                if (column.size() == 1) continue;
                for (Vertex v : column) {
                    List<Contact> contacts = forward ? v.left : v.right;
                    float sum = 0;
                    for (Contact c : contacts) sum += c.position();
                    v.key = contacts.isEmpty() ? v.order + .5f : sum / contacts.size();
                }
                column.sort(Comparator.comparingDouble(v -> v.key));
                index(column);
            }
            // Refine the ordering on both sides. A sweep from the opposite direction can undo
            // a good fan-in, so always keep the best complete ordering seen so far.
            for (var column : forward ? columns : columns.reversed()) refine(column);
            int cost = crossings(columns);
            if (cost == 0) return;
            if (cost < best) {
                best = cost;
                for (var column : columns) for (Vertex v : column) v.best = v.order;
            }
        }
        for (var column : columns) column.sort(Comparator.comparingInt(v -> v.best));
    }

    private static void refine(List<Vertex> column) {
        // Slide each vertex to the slot with the largest net crossing reduction.
        // A bounded window keeps very wide layers interactive.
        for (int i = 0; i < column.size(); i++) {
            Vertex a = column.get(i);
            int bestSlot = i, reduction = 0;
            for (int step = -1; step <= 1; step += 2) {
                int total = 0;
                for (int j = i + step; j >= 0 && j < column.size() && Math.abs(j - i) <= 12; j += step) {
                    Vertex b = column.get(j);
                    total += step * (gain(a.left, b.left) + gain(a.right, b.right));
                    if (total > reduction) {
                        reduction = total;
                        bestSlot = j;
                    }
                }
            }
            if (i != bestSlot) column.add(bestSlot, column.remove(i));
        }
        index(column);
    }

    private static void index(List<Vertex> column) {
        for (int i = 0; i < column.size(); i++) column.get(i).order = i;
    }

    /** Net crossings removed by swapping adjacent vertices. Shared sockets count as a fork. */
    private static int gain(List<Contact> a, List<Contact> b) {
        int gain = 0;
        for (Contact u : a) for (Contact v : b) gain += Float.compare(u.position(), v.position());
        return gain;
    }

    /** Count inversions of destination sockets in source socket order. Shared outputs can fan out freely. */
    private static int crossings(List<List<Vertex>> columns) {
        int total = 0;
        for (var column : columns) {
            int count = 0;
            for (Vertex v : column) count += v.right.size();
            if (count < 2) continue;
            float[] destinations = new float[count];
            int i = 0;
            for (Vertex v : column) {
                if (v.right.size() > 1) v.right.sort(Comparator.comparingDouble(Contact::here)
                        .thenComparingDouble(Contact::position));
                for (Contact edge : v.right) destinations[i++] = edge.position();
            }
            total += inversions(destinations, new float[count], 0, count);
        }
        return total;
    }

    private static int inversions(float[] data, float[] buffer, int from, int to) {
        if (to - from < 2) return 0;
        int mid = (from + to) >>> 1;
        int count = inversions(data, buffer, from, mid) + inversions(data, buffer, mid, to);
        int a = from, b = mid;
        for (int i = from; i < to; i++) {
            if (b == to || a < mid && data[a] <= data[b]) buffer[i] = data[a++];
            else {
                buffer[i] = data[b++];
                count += mid - a;
            }
        }
        System.arraycopy(buffer, from, data, from, to - from);
        return count;
    }

    /** Least-squares alignment of connected pins with a hard vertical separation constraint.
     * Subtract cumulative card heights, then pool adjacent rows whenever their desired order reverses. */
    private static void place(List<Vertex> column, boolean initial) {
        int size = column.size();
        if (size == 1) {
            Vertex v = column.getFirst();
            v.y = target(v, initial);
            return;
        }
        float[] level = new float[size], weight = new float[size];
        int[] end = new int[size];
        int last = -1;
        float offset = 0;
        for (int i = 0; i < size; i++) {
            Vertex v = column.get(i);
            level[++last] = target(v, initial) - offset;
            weight[last] = Math.max(1, v.right.size() + (initial ? 0 : v.left.size()));
            while (last > 0 && level[last - 1] > level[last]) {
                float w = weight[last - 1] + weight[last];
                level[last - 1] = (level[last - 1] * weight[last - 1] + level[last] * weight[last]) / w;
                weight[--last] = w;
            }
            end[last] = i;
            offset += v.space();
        }
        offset = 0;
        int block = 0;
        for (int i = 0; i < size; i++) {
            Vertex v = column.get(i);
            v.y = level[block] + offset;
            if (end[block] == i) block++;
            offset += v.space();
        }
    }

    private static float target(Vertex v, boolean initial) {
        float sum = 0;
        for (Contact c : v.right) sum += c.desiredY();
        if (!initial) for (Contact c : v.left) sum += c.desiredY();
        return sum / Math.max(1, v.right.size() + (initial ? 0 : v.left.size()));
    }
}
