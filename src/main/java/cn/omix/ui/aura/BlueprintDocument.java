package cn.omix.ui.aura;

import cn.omix.module.impl.combat.aura.BlueprintPreset;
import cn.omix.module.impl.combat.aura.NodeKind;
import cn.omix.module.impl.combat.aura.Pin;
import cn.omix.module.impl.combat.aura.RotationGraph;
import cn.omix.module.impl.combat.aura.RotationGraph.Link;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** One editor session. A drag or a text edit is one history entry, regardless of frame rate. */
final class BlueprintDocument {
    private record Snapshot(RotationGraph graph, int selection, int revision, boolean refit) {}

    private final Deque<Snapshot> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private int revision, nextRevision, applied;
    private String editing;
    private BlueprintLayout layout;
    private BlueprintRoutes routes;

    RotationGraph graph;
    int programRevision;
    Node selected, invalid;
    String problem, detail;
    Set<Node> active;
    final BlueprintWeights weights = new BlueprintWeights();
    final Map<Node, Set<Pin>> outputs = new HashMap<>();
    boolean fitRequested = true;
    String message;
    double messageUntil;

    BlueprintDocument(RotationGraph draft) {
        load(draft);
    }

    private void load(RotationGraph draft) {
        graph = draft;
        selected = graph.nodes().stream().filter(n -> n.kind.stage == NodeKind.Stage.PATH
                || n.kind.stage == NodeKind.Stage.NOISE).findFirst().orElse(null);
        fitRequested = true;
        validate();
    }

    private Snapshot snapshot(boolean refit) {
        return new Snapshot(graph.copy(), selected == null ? -1 : selected.id, revision, refit);
    }

    private void checkpoint() { checkpoint(false); }

    private void checkpoint(boolean refit) {
        undo.addLast(snapshot(refit));
        if (undo.size() > 64) undo.removeFirst();
        redo.clear();
        revision = ++nextRevision;
        editing = null;
    }

    boolean dirty() { return revision != applied; }
    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }
    void saved() { applied = revision; editing = null; }

    void history(boolean forward) {
        var from = forward ? redo : undo;
        if (from.isEmpty()) return;
        Snapshot state = from.removeLast();
        (forward ? undo : redo).addLast(snapshot(state.refit));
        if (state.refit || graph.inline() != state.graph.inline()) fitRequested = true;
        graph = state.graph;
        revision = state.revision;
        selected = graph.find(state.selection);
        editing = null;
        validate();
    }

    private void validate() {
        resetGeometry();
        validateProgram();
    }

    private void resetGeometry() {
        layout = null;
        routes = null;
    }

    private void validateProgram() {
        programRevision++;
        outputs.clear();
        for (Node node : graph.nodes()) {
            for (Link link : node.links()) {
                outputs.computeIfAbsent(link.from(), n -> EnumSet.noneOf(Pin.class)).add(link.output());
            }
        }
        invalid = null;
        problem = detail = null;
        message = null;
        try {
            active = graph.activeNodes();
        } catch (RotationGraph.InvalidNode error) {
            active = Set.of();
            invalid = error.node;
            detail = error.getMessage();
            problem = invalid.kind.title + "  /  " + detail;
        }
        weights.update(active);
    }

    void showMessage(String value) {
        message = value;
        messageUntil = imgui.ImGui.getTime() + 2.6;
    }

    void loadPreset(BlueprintPreset preset) {
        checkpoint(true);
        RotationGraph draft = preset.create();
        draft.inline(graph.inline());
        load(draft);
        // Place the large example for the current view, inside the preset's single undo step.
        if (preset == BlueprintPreset.NOISE3_ADVANCED) layout().apply();
        showMessage(preset.label + " preset loaded. Undo to restore your graph.");
    }

    void toggleInline() {
        checkpoint();
        graph.inline(!graph.inline());
        resetGeometry();
        fitRequested = true;
    }

    void beginMove() { checkpoint(); }

    void move(Node node, float x, float y) {
        node.x = x;
        node.y = y;
        routes = null;
    }

    BlueprintRoutes routes() {
        if (routes == null) routes = new BlueprintRoutes(this);
        return routes;
    }

    BlueprintLayout layout() {
        if (layout == null) layout = new BlueprintLayout(graph);
        return layout;
    }

    boolean autoLayout() {
        if (layout().matches()) return false;
        checkpoint(true);
        layout.apply();
        routes = null;
        fitRequested = true;
        return true;
    }

    void change(Node node, String name, Object value) {
        if (node.get(name).equals(value)) return;
        String key = node.id + "/" + name;
        if (!key.equals(editing)) checkpoint();
        editing = key;
        float previousHeight = BlueprintControls.height(node);
        node.set(name, value);
        // Dragging a value shouldn't re-route a large diagram on every frame.
        if (previousHeight != BlueprintControls.height(node)) resetGeometry();
        validateProgram();
    }

    void endChange() { editing = null; }

    void defaults() {
        if (selected == null || selected.kind.parameters.stream()
                .allMatch(p -> p.initial().equals(selected.get(p.name())))) return;
        checkpoint();
        for (var parameter : selected.kind.parameters) selected.set(parameter.name(), parameter.initial());
        validate();
    }

    void replace(NodeKind kind) {
        if (kind == selected.kind || !graph.canReplace(selected, kind)) return;
        checkpoint();
        selected = graph.replace(selected, kind);
        validate();
    }

    void delete() {
        if (selected == null || selected.terminal()) return;
        checkpoint();
        graph.remove(selected);
        selected = null;
        validate();
    }

    void disconnect(Link link) {
        if (link == null) return;
        checkpoint();
        graph.disconnect(link);
        validate();
    }

    void disconnectOutput(Node from, Pin pin) {
        if (!outputs.getOrDefault(from, Set.of()).contains(pin)) return;
        checkpoint();
        for (Node node : graph.nodes()) {
            for (Link link : java.util.List.copyOf(node.links())) {
                if (link.from() == from && link.output() == pin) graph.disconnect(link);
            }
        }
        validate();
    }

    void connect(Link link) {
        if (link.equals(link.to().input(link.input()))) return;
        String error = graph.connectionError(link.from(), link.output(), link.to(), link.input());
        if (error != null) {
            showMessage(error);
            return;
        }
        checkpoint();
        graph.connect(link.from(), link.output(), link.to(), link.input());
        validate();
    }

    void attach(Node owner, Pin input, NodeKind kind, String axis) {
        if (graph.nodes().size() >= RotationGraph.MAX_NODES) {
            showMessage("Node limit reached.");
            return;
        }
        checkpoint();
        selected = graph.attach(owner, input, kind);
        if (!axis.isEmpty()) selected.set("Axis", axis);
        validate();
    }

    void expose(Node owner, Pin input) {
        if (graph.nodes().size() + graph.defaultLayers(owner, input).layers().size() > RotationGraph.MAX_NODES) {
            showMessage("Node limit reached.");
            return;
        }
        checkpoint();
        selected = graph.exposeLayers(owner, input);
        validate();
    }

    boolean canInsert(NodeKind kind, Link link) {
        if (link == null || link.input() == Pin.WHEN) return false;
        boolean accepts = kind.inputs.stream().anyMatch(in -> (kind.part() || !in.optional) && in.accepts(link.output()));
        return accepts && kind.outputs.stream().anyMatch(link.input()::accepts);
    }

    boolean add(NodeKind kind, float x, float y, boolean duplicate, Link insert) {
        if (graph.nodes().size() >= RotationGraph.MAX_NODES) {
            showMessage("This blueprint has reached the limit of " + RotationGraph.MAX_NODES + " nodes.");
            return false;
        }
        checkpoint();
        selected = duplicate ? graph.duplicate(selected, x, y) : graph.add(kind, x, y);
        if (canInsert(kind, insert)) {
            Pin in = kind.inputs.stream().filter(p -> (kind.part() || !p.optional) && p.accepts(insert.output())).findFirst().orElseThrow();
            Pin out = kind.outputs.stream().filter(insert.input()::accepts).findFirst().orElseThrow();
            graph.connect(insert.from(), insert.output(), selected, in);
            graph.connect(selected, out, insert.to(), insert.input());
        }
        validate();
        return true;
    }
}
