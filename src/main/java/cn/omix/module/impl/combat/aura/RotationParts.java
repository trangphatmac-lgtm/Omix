package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.InvalidNode;
import cn.omix.module.impl.combat.aura.RotationGraph.Link;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import com.google.gson.JsonObject;

import java.util.*;

import static cn.omix.module.impl.combat.aura.NodeKind.*;
import static cn.omix.module.impl.combat.aura.Noise3Settings.*;
import static cn.omix.module.impl.combat.aura.Pin.*;

/**
 * Settings wires describe values, never execution order. Resolve them once when compiling a graph.
 * The reverse mapping expands old flat documents without introducing a node for each untouched default.
 */
final class RotationParts {
    private record Key(NodeKind kind, String axis) {}
    private record Slot(Key key, Map<String, Parameter> fields, Map<Pin, Parameter> channels, Map<Pin, Slot> children) {
        boolean changed(Map<String, Object> overrides) {
            for (Parameter field : fields.values()) if (overrides.containsKey(field.name())) return true;
            for (Parameter field : channels.values()) if (overrides.containsKey(field.name())) return true;
            for (Slot child : children.values()) if (child.changed(overrides)) return true;
            return false;
        }
    }

    private record Schema(Map<Key, Slot> slots, Map<String, Parameter> fields, Map<String, Object> defaults) {}
    private static final Map<NodeKind, Schema> SCHEMAS = new EnumMap<>(NodeKind.class);

    static {
        for (NodeKind owner : NodeKind.values()) {
            if (owner.part() || owner.dataInputs.stream().noneMatch(Pin::component)) continue;
            Map<Key, Slot> slots = new LinkedHashMap<>();
            Map<String, Parameter> fields = new LinkedHashMap<>();
            for (Parameter p : owner.parameters) fields.put(p.name(), p);
            for (Pin input : owner.dataInputs) {
                if (!input.component()) continue;
                for (NodeKind part : providers(input)) {
                    if (part == N3_SOURCES) continue;
                    Parameter axis = part.parameters.stream().filter(p -> p.name().equals("Axis")).findFirst().orElse(null);
                    for (String scope : axis == null ? List.of("") : axis.choices()) {
                        String prefix;
                        if (part.source != null) prefix = (scope.isEmpty() ? PITCH : scope) + " " + part.source.label + " ";
                        else if (part == N3_OVERSHOOT) prefix = scope + " overshoot ";
                        else if (part == N3_TICKER) prefix = GLOBAL + " ";
                        else prefix = scope.isEmpty() ? "" : scope + " ";
                        Slot slot = slot(new Key(part, scope), prefix, owner == NOISE_3, fields);
                        slots.put(slot.key, slot);
                    }
                }
            }
            Map<String, Object> defaults = new LinkedHashMap<>();
            for (Parameter p : fields.values()) defaults.put(p.name(), p.initial());
            SCHEMAS.put(owner, new Schema(slots, fields, defaults));
        }
    }

    private static List<NodeKind> providers(Pin pin) {
        return Arrays.stream(NodeKind.values()).filter(k -> k.part() && pin.accepts(k.outputs.getFirst())).toList();
    }

    private static Slot slot(Key key, String prefix, boolean noise3, Map<String, Parameter> fields) {
        Map<String, Parameter> local = new LinkedHashMap<>();
        Map<Pin, Parameter> channels = new EnumMap<>(Pin.class);
        Map<Pin, Slot> children = new EnumMap<>(Pin.class);
        for (Parameter p : key.kind.parameters) {
            if (p.name().equals("Axis") || key.kind == N3_SILENCE && key.axis.equals(GLOBAL)) continue;
            if (p.name().equals("Limit to hitbox") && !prefix.startsWith(PITCH) && !prefix.startsWith(PRED_PITCH)) continue;
            Parameter canonical = noise3 ? parameter(prefix + p.name()) : p;
            local.put(p.name(), canonical);
            fields.put(canonical.name(), canonical);
        }
        for (Pin pin : key.kind.inputs) {
            if (pin.channel() != null) {
                Parameter p = parameter(prefix + pin.channel() + " layers");
                fields.put(p.name(), p);
                channels.put(pin, p);
            } else if (pin.type == Pin.Type.PART) {
                NodeKind child = providers(pin).getFirst();
                children.put(pin, slot(new Key(child, ""), prefix, noise3, fields));
            }
        }
        return new Slot(key, local, channels, children);
    }

    private RotationParts() {}

    static NoiseLayers defaultLayers(Node owner, Pin input) {
        for (Slot slot : SCHEMAS.get(NOISE_3).slots.values()) {
            if (slot.key.kind == owner.kind && slot.channels.containsKey(input))
                return (NoiseLayers) slot.channels.get(input).initial();
        }
        throw new IllegalArgumentException("Not a layer channel");
    }

    static Node resolve(Node owner) {
        Schema schema = SCHEMAS.get(owner.kind);
        if (schema == null) return owner;
        Map<String, Object> settings = new HashMap<>(schema.defaults);
        Map<Key, Node> applied = new HashMap<>();
        Set<Node> seen = new HashSet<>();
        for (Link edge : owner.links()) {
            if (edge.input().component()) collect(edge.from(), schema, settings, applied, seen);
        }
        return owner.resolved(settings);
    }

    private static void collect(Node node, Schema schema, Map<String, Object> settings,
                                Map<Key, Node> applied, Set<Node> seen) {
        if (!seen.add(node)) return;
        for (Link link : node.links()) {
            if (link.input().type == node.kind.outputs.getFirst().type && link.input().type != Pin.Type.PART)
                collect(link.from(), schema, settings, applied, seen);
        }
        if (node.kind == N3_SOURCES) return;
        String axis = node.get("Axis") == null ? "" : node.text("Axis");
        Key key = new Key(node.kind, axis);
        Node previous = applied.putIfAbsent(key, node);
        if (previous != null) {
            String name = axis.isEmpty() ? node.kind.title : axis + " " + node.kind.title;
            throw new InvalidNode(node, name + " already connected at #" + previous.id + ". Choose a different source or axis.");
        }
        apply(node, schema.slots.get(key), settings);
    }

    private static void apply(Node node, Slot slot, Map<String, Object> settings) {
        slot.fields.forEach((name, param) -> settings.put(param.name(), node.get(name)));
        slot.channels.forEach((pin, param) -> {
            if (node.input(pin) != null) settings.put(param.name(), layers(node.input(pin).from()));
        });
        slot.children.forEach((pin, nested) -> {
            if (node.input(pin) != null) apply(node.input(pin).from(), nested, settings);
        });
    }

    private static NoiseLayers layers(Node end) {
        List<NoiseLayers.Layer> result = new ArrayList<>();
        for (Node node = end; node != null; node = node.input(LAYERS) == null ? null : node.input(LAYERS).from()) {
            if (result.size() >= NoiseLayers.LIMIT) throw new InvalidNode(end, "At most " + NoiseLayers.LIMIT + " layers per input");
            result.add(LayerSettings.read(node));
        }
        return new NoiseLayers(result.reversed());
    }

    /** v1 and v2 stored solver settings on the parent, including nested arrays of noise layers. */
    static void migrate(RotationGraph graph, Node owner, JsonObject config, int version) {
        Schema schema = SCHEMAS.get(owner.kind);
        if (schema == null) return;
        Map<String, Object> overrides = new HashMap<>();
        for (Parameter field : schema.fields.values()) {
            String key = field.name();
            if (!config.has(key)) continue;
            Object value = field.read(config.get(key));
            if (!field.initial().equals(value)) overrides.put(key, value);
        }
        if (version == 1 && owner.kind == ADVANCED && config.has("Reduce chance %")) {
            owner.set("Reduced rotate", owner.number("Reduce chance %") > 0);
        }
        if (version == 1 && owner.kind == NOISE_3) {
            boolean smoothing = false;
            for (String key : List.of("Yaw smoothing", "Pitch smoothing")) {
                if (config.has(key) && ((Parameter.Range) schema.fields.get(key).read(config.get(key))).low() > 0)
                    smoothing = true;
            }
            overrides.put("Additional smoothing", smoothing);
        }
        Map<Pin, Node> heads = new EnumMap<>(Pin.class);
        for (Slot slot : new ArrayList<>(schema.slots.values()).reversed()) {
            if (slot.changed(overrides)) {
                Pin port = slot.key.kind.outputs.getFirst();
                Node first = expand(graph, heads.getOrDefault(port, owner), port, slot, overrides);
                heads.put(port, first);
            }
        }
    }

    private static Node expand(RotationGraph graph, Node owner, Pin port, Slot slot, Map<String, Object> overrides) {
        Node node = graph.attach(owner, port, slot.key.kind);
        if (!slot.key.axis.isEmpty()) node.set("Axis", slot.key.axis);
        slot.fields.forEach((local, field) -> node.set(local, overrides.getOrDefault(field.name(), field.initial())));
        slot.channels.forEach((pin, field) -> {
            if (overrides.get(field.name()) instanceof NoiseLayers profile) {
                graph.exposeLayers(node, pin, profile);
            }
        });
        slot.children.forEach((pin, child) -> {
            if (child.changed(overrides)) expand(graph, node, pin, child, overrides);
        });
        return node;
    }
}
