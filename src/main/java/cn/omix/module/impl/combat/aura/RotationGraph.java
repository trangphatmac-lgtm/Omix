package cn.omix.module.impl.combat.aura;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.*;

import static cn.omix.module.impl.combat.aura.NodeKind.*;
import static cn.omix.module.impl.combat.aura.Pin.*;

/** A detached editing document. The runtime takes its own copy when a graph is applied. */
public final class RotationGraph {
    public static final int MAX_NODES = 2048;
    // A fully expanded left-to-right chain must survive a copy and a JSON round trip.
    public static final int POSITION_LIMIT = MAX_NODES * 512;
    private static final int MAX_ID = 1_000_000;
    private static final int VERSION = 3;
    private final Map<Integer, Node> nodes = new LinkedHashMap<>();
    private int nextId = 1;
    private boolean inline = true;

    public boolean inline() { return inline; }
    public void inline(boolean enabled) { inline = enabled; }

    public static final class Node {
        public final int id;
        public final NodeKind kind;
        public float x, y;
        private final Map<String, Object> settings = new LinkedHashMap<>();
        private final EnumMap<Pin, Link> incoming = new EnumMap<>(Pin.class);

        private Node(int id, NodeKind kind, float x, float y) {
            this.id = id;
            this.kind = kind;
            this.x = x;
            this.y = y;
            for (Parameter p : kind.parameters) settings.put(p.name(), p.initial());
        }

        Node resolved(Map<String, Object> values) {
            Node copy = new Node(id, kind, x, y);
            copy.incoming.putAll(incoming);
            copy.settings.putAll(values);
            copy.settings.putAll(settings);
            return copy;
        }

        public Object get(String name) { return settings.get(name); }
        public String text(String name) { return (String) get(name); }
        public boolean flag(String name) { return (boolean) get(name); }
        public double number(String name) { return (double) get(name); }
        public int integer(String name) { return (int) Math.round(number(name)); }
        public Parameter.Range range(String name) { return (Parameter.Range) get(name); }

        public void set(String name, Object value) {
            Parameter p = kind.parameters.stream().filter(param -> param.name().equals(name)).findFirst().orElseThrow();
            Object checked = p.checked(value);
            if (kind == N3_LAYER && !flag("Dynamic interval") && checked instanceof Double speed
                    && get(name + " range") instanceof Parameter.Range range
                    && range.low() == range.high() && range.low() == number(name)) {
                // Keep an untouched modulation interval in sync with the fixed rate until it is edited separately.
                settings.put(name + " range", new Parameter.Range(speed, speed));
            }
            settings.put(name, checked);
        }

        public Link input(Pin pin) { return incoming.get(pin); }
        public Collection<Link> links() { return Collections.unmodifiableCollection(incoming.values()); }
        public boolean terminal() { return kind == TICK || kind == OUTPUT; }
        public boolean usesWeight() {
            return kind != MIXTURE || text("Blend").equals("Weighted") || text("Blend").equals("Per axis");
        }

        public String formulaError() {
            if (kind != SCORE) return null;
            try {
                ScoreExpression.compile(text("Formula"));
                return null;
            } catch (IllegalArgumentException error) {
                return error.getMessage();
            }
        }
    }

    public record Link(Node from, Pin output, Node to, Pin input) {}

    public Collection<Node> nodes() { return Collections.unmodifiableCollection(nodes.values()); }
    public Node find(int id) { return nodes.get(id); }

    public Node add(NodeKind kind, float x, float y) {
        if (nextId > MAX_ID) nextId = 1;
        while (nodes.containsKey(nextId)) nextId++;
        return add(nextId, kind, x, y);
    }

    private Node add(int id, NodeKind kind, float x, float y) {
        if (nodes.size() >= MAX_NODES || id < 1 || id > MAX_ID || nodes.containsKey(id)
                || !Float.isFinite(x) || !Float.isFinite(y) || Math.abs(x) > POSITION_LIMIT || Math.abs(y) > POSITION_LIMIT)
            throw new IllegalArgumentException("Invalid node id, count or position");
        if ((kind == TICK || kind == OUTPUT) && nodes.values().stream().anyMatch(n -> n.kind == kind))
            throw new IllegalArgumentException("Only one " + kind.title + " is allowed");
        Node node = new Node(id, kind, x, y);
        nodes.put(id, node);
        nextId = Math.max(nextId, id + 1);
        return node;
    }

    public Node duplicate(Node original, float x, float y) {
        Node node = add(original.kind, x, y);
        node.settings.putAll(original.settings);
        return node;
    }

    public boolean canReplace(Node node, NodeKind kind) {
        if (nodes.get(node.id) != node || node.terminal() || kind.stage != node.kind.stage
                || kind.signature.in.size() != node.kind.signature.in.size()) return false;
        if (kind.part() && !kind.outputs.equals(node.kind.outputs)) return false;
        for (Link link : node.links()) {
            Pin input = replacementInput(node, kind, link.input);
            if (input == null || !input.accepts(link.output)) return false;
        }
        for (Node other : nodes.values()) {
            for (Link link : other.links()) {
                if (link.from == node && !kind.outputs.contains(link.output)) return false;
            }
        }
        return true;
    }

    private static Pin replacementInput(Node original, NodeKind replacement, Pin input) {
        if (input == WHEN || input.component()) return replacement.inputs.contains(input) ? input : null;
        return replacement.signature.in.get(original.kind.signature.in.indexOf(input));
    }

    /** Keep all links, including a connected Rotation input when switching to a multi-stage solver. */
    public Node replace(Node original, NodeKind kind) {
        if (!canReplace(original, kind)) throw new IllegalArgumentException("Incompatible replacement");
        Node node = new Node(original.id, kind, original.x, original.y);
        for (Parameter p : kind.parameters) {
            if (original.kind.parameters.contains(p)) node.settings.put(p.name(), original.get(p.name()));
        }
        nodes.put(node.id, node);
        for (Link link : original.links()) {
            Pin input = replacementInput(original, kind, link.input);
            node.incoming.put(input, new Link(link.from, link.output, node, input));
        }
        for (Node other : nodes.values()) {
            other.incoming.replaceAll((pin, link) -> link.from != original ? link : new Link(node, link.output, other, pin));
        }
        return node;
    }

    public NoiseLayers defaultLayers(Node owner, Pin input) {
        return RotationParts.defaultLayers(owner, input);
    }

    public Node exposeLayers(Node owner, Pin input) {
        return exposeLayers(owner, input, defaultLayers(owner, input));
    }

    Node exposeLayers(Node owner, Pin input, NoiseLayers profile) {
        if (owner.input(input) != null) throw new IllegalArgumentException("Already connected");
        if (nodes.size() + profile.layers().size() > MAX_NODES) throw new IllegalArgumentException("Node limit");
        // Work back from the channel so a stack is laid out in signal order from left to right.
        for (NoiseLayers.Layer layer : profile.layers().reversed()) {
            owner = attach(owner, input, N3_LAYER);
            input = LAYERS;
            LayerSettings.load(owner, layer);
        }
        return owner;
    }

    /** Insert a part ahead of an input, retaining the earlier chain (including layer order). */
    public Node attach(Node owner, Pin pin, NodeKind kind) {
        if (nodes.get(owner.id) != owner || !kind.part() || !owner.kind.inputs.contains(pin) || !pin.accepts(kind.outputs.getFirst()))
            throw new IllegalArgumentException("Incompatible part");
        Link old = owner.input(pin);
        Pin port = kind.outputs.getFirst();
        Pin chain = kind == N3_SOURCES ? SOURCE_A : port;
        if (old != null && !kind.inputs.contains(chain)) throw new IllegalArgumentException("Input already connected");
        float x = owner.x, y;
        do {
            x -= 260;
            if (x < -POSITION_LIMIT) x = POSITION_LIMIT;
            y = freeRow(x, owner.y);
        } while (!Float.isFinite(y));
        Node added = add(kind, x, y);
        if (old != null) connect(old.from, old.output, added, chain);
        connect(added, port, owner, pin);
        return added;
    }

    private float freeRow(float x, float preferred) {
        // Derive gaps from actual row positions. Fixed grid steps can skip a nearby gap entirely.
        List<Float> rows = nodes.values().stream().filter(n -> Math.abs(n.x - x) < 212)
                .map(n -> n.y).sorted().toList();
        float lower = -POSITION_LIMIT, best = Float.NaN, distance = Float.POSITIVE_INFINITY;
        for (int i = 0; i <= rows.size(); i++) {
            float upper = i == rows.size() ? POSITION_LIMIT : rows.get(i) - 232;
            if (lower <= upper) {
                float candidate = Math.clamp(preferred, lower, upper);
                float offset = Math.abs(candidate - preferred);
                if (offset < distance) {
                    distance = offset;
                    best = candidate;
                }
            }
            if (i < rows.size()) lower = rows.get(i) + 232;
        }
        return best;
    }

    public void remove(Node node) {
        if (node.terminal() || !nodes.remove(node.id, node)) return;
        // Removing the middle of a settings chain must not silently drop all earlier parts.
        Link upstream = node.kind.part() ? node.input(node.kind.outputs.getFirst()) : null;
        for (Node other : nodes.values()) {
            if (upstream == null) other.incoming.values().removeIf(link -> link.from == node);
            else other.incoming.replaceAll((pin, link) -> link.from == node
                    ? new Link(upstream.from, upstream.output, other, pin) : link);
        }
    }

    public void disconnect(Link link) {
        link.to.incoming.remove(link.input, link);
    }

    public String connectionError(Node from, Pin output, Node to, Pin input) {
        if (from == null || to == null || nodes.get(from.id) != from || nodes.get(to.id) != to)
            return "Unknown node";
        if (!from.kind.outputs.contains(output) || !to.kind.inputs.contains(input)) return "Connect an output to an input";
        if (!input.accepts(output)) return "Incompatible pin types";
        if (dependsOn(from, to, new HashSet<>())) return "This link would create a cycle";
        return null;
    }

    private boolean dependsOn(Node node, Node dependency, Set<Node> visited) {
        if (node == dependency) return true;
        if (!visited.add(node)) return false;
        for (Link link : node.incoming.values()) {
            if (dependsOn(link.from, dependency, visited)) return true;
        }
        return false;
    }

    public void connect(Node from, Pin output, Node to, Pin input) {
        String error = connectionError(from, output, to, input);
        if (error != null) throw new IllegalArgumentException(error);
        to.incoming.put(input, new Link(from, output, to, input));
    }

    /** Only dependencies of Output run. Unconnected experiments can stay on the canvas. */
    List<Step> compile() {
        Node sink = nodes.values().stream().filter(n -> n.kind == OUTPUT).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Missing Rotation Output"));
        List<Step> order = new ArrayList<>();
        visit(sink, new HashSet<>(), order);
        return order;
    }

    record Step(Node node, Node settings, ScoreExpression expression) {}

    private void visit(Node node, Set<Node> visited, List<Step> order) {
        if (!visited.add(node)) return;
        for (Pin pin : node.kind.inputs) {
            Link edge = node.input(pin);
            if (edge != null) visit(edge.from, visited, order);
            else if (!pin.optional) throw new InvalidNode(node, "Connect " + pin.label);
        }
        try {
            ScoreExpression formula = node.kind == SCORE ? ScoreExpression.compile(node.text("Formula")) : null;
            order.add(new Step(node, RotationParts.resolve(node), formula));
        } catch (InvalidNode error) {
            throw error;
        } catch (IllegalArgumentException error) {
            throw new InvalidNode(node, error.getMessage());
        }
    }

    public static final class InvalidNode extends IllegalArgumentException {
        public final Node node;
        InvalidNode(Node node, String message) {
            super(message);
            this.node = node;
        }
    }

    public Set<Node> activeNodes() {
        Set<Node> active = new HashSet<>();
        for (Step step : compile()) active.add(step.node);
        return active;
    }

    public RotationGraph copy() {
        RotationGraph copy = new RotationGraph();
        copy.inline = inline;
        for (Node n : nodes.values()) copy.add(n.id, n.kind, n.x, n.y).settings.putAll(n.settings);
        for (Node n : nodes.values()) {
            for (Link l : n.links()) {
                Node to = copy.find(n.id);
                to.incoming.put(l.input, new Link(copy.find(l.from.id), l.output, to, l.input));
            }
        }
        return copy;
    }

    public JsonObject toJson() {
        JsonObject document = new JsonObject();
        document.addProperty("version", VERSION);
        document.addProperty("inline", inline);
        JsonArray items = new JsonArray(), edges = new JsonArray();
        for (Node n : nodes.values()) {
            JsonObject item = new JsonObject(), config = new JsonObject();
            item.addProperty("id", n.id);
            item.addProperty("kind", n.kind.name());
            item.addProperty("x", n.x);
            item.addProperty("y", n.y);
            for (Parameter p : n.kind.parameters) {
                Object value = n.get(p.name());
                if (n.kind.part() && p.initial().equals(value)) continue;
                config.add(p.name(), p.write(value));
            }
            item.add("settings", config);
            items.add(item);
            for (Link l : n.links()) {
                JsonObject edge = new JsonObject();
                edge.addProperty("from", l.from.id);
                edge.addProperty("output", l.output.name());
                edge.addProperty("to", n.id);
                edge.addProperty("input", l.input.name());
                edges.add(edge);
            }
        }
        document.add("nodes", items);
        document.add("links", edges);
        return document;
    }

    public static RotationGraph fromJson(JsonObject document) {
        int version = document.get("version").getAsInt();
        if (version < 1 || version > VERSION) throw new IllegalArgumentException("Unsupported blueprint version");
        RotationGraph graph = new RotationGraph();
        if (document.has("inline")) graph.inline(document.get("inline").getAsBoolean());
        Map<Node, JsonObject> oldSettings = new LinkedHashMap<>();
        for (JsonElement element : document.getAsJsonArray("nodes")) {
            JsonObject item = element.getAsJsonObject();
            Node n = graph.add(item.get("id").getAsInt(), NodeKind.valueOf(item.get("kind").getAsString()),
                    item.get("x").getAsFloat(), item.get("y").getAsFloat());
            JsonObject config = item.getAsJsonObject("settings");
            for (Parameter p : n.kind.parameters) {
                if (config.has(p.name())) n.settings.put(p.name(), p.read(config.get(p.name())));
            }
            if (version < 3) oldSettings.put(n, config);
        }
        Map<Node, JsonObject> legacy = new HashMap<>();
        for (JsonElement element : document.getAsJsonArray("links")) {
            JsonObject edge = element.getAsJsonObject();
            Node from = graph.find(edge.get("from").getAsInt()), to = graph.find(edge.get("to").getAsInt());
            if (version == 1 && edge.get("input").getAsString().equals("FLOW")) {
                if (from == null || to == null || legacy.put(to, edge) != null)
                    throw new IllegalArgumentException("Invalid legacy link");
                continue;
            }
            Pin input = Pin.valueOf(edge.get("input").getAsString());
            if (to == null || to.input(input) != null) throw new IllegalArgumentException("Invalid input link");
            graph.connect(from, Pin.valueOf(edge.get("output").getAsString()), to, input);
        }
        if (!legacy.isEmpty()) graph.migrateBranches(legacy);
        oldSettings.forEach((n, config) -> RotationParts.migrate(graph, n, config, version));
        graph.compile();
        return graph;
    }

    /** Old unconditional links are redundant. Keep only the nearest branch predicate, including inherited gates. */
    private void migrateBranches(Map<Node, JsonObject> legacy) {
        for (Node sink : legacy.keySet()) {
            Set<Node> seen = new HashSet<>();
            Node cursor = sink;
            while (legacy.containsKey(cursor)) {
                if (!seen.add(cursor)) throw new IllegalArgumentException("Cycle in legacy blueprint");
                JsonObject edge = legacy.get(cursor);
                Node source = find(edge.get("from").getAsInt());
                String pin = edge.get("output").getAsString();
                if (!pin.equals("FLOW")) {
                    if (source.kind != BRANCH || !(pin.equals("YES") || pin.equals("NO")))
                        throw new IllegalArgumentException("Invalid branch");
                    connect(source, Pin.valueOf(pin), sink, WHEN);
                    break;
                }
                // An ordinary single input already propagates absence of its upstream signal.
                if (cursor == sink && sink.kind.signature.in.size() == 1) {
                    Link data = sink.input(sink.kind.dataInputs.getFirst());
                    if (data != null && data.from == source) break;
                }
                cursor = source;
            }
        }
    }
}
