package cn.omix.module.impl.combat.aura;

import cn.omix.management.movement.MovementCorrection;
import cn.omix.management.rotation.RotationRequest;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import cn.omix.module.impl.combat.aura.TargetSelection.Rank;

import java.util.*;

import static cn.omix.module.impl.combat.aura.AimFrame.*;
import static cn.omix.module.impl.combat.aura.Pin.*;

/** Compiled in dependency order. Each active node runs at most once, including shared stateful sources. */
final class RotationProgram {
    private final List<Operation> operations = new ArrayList<>();
    private final Operation output;
    private final MotionHistory history = new MotionHistory();
    private int tick;
    final boolean needsHistory, needsServerPositions;

    RotationProgram(RotationGraph graph) {
        Map<Node, Operation> compiled = new IdentityHashMap<>();
        for (RotationGraph.Step step : graph.compile()) {
            if (step.node().kind.part()) continue;
            Operation operation = new Operation(step.settings(), step.expression());
            for (var link : step.node().links()) {
                if (!link.input().component()) operation.sources.put(link.input(), compiled.get(link.from()));
            }
            operations.add(operation);
            compiled.put(step.node(), operation);
        }
        output = operations.getLast();
        needsServerPositions = operations.stream().anyMatch(op -> switch (op.node.kind) {
            case NOISE_1, NOISE_2, TURBO -> true;
            default -> false;
        });
        needsHistory = needsServerPositions || operations.stream().anyMatch(op -> op.node.kind == NodeKind.NOISE_3);
    }

    record Result(int entityId, Angle angle, boolean silent, MovementCorrection movement,
                  boolean continuous, RotationRequest.Axes axes) {
        RotationRequest request(String owner) {
            return RotationRequest.builder(owner, angle.array(), 400).instant(true).silent(silent)
                    .movementCorrection(movement).continuousYaw(continuous).axes(axes).build();
        }
    }

    Result run(AimFrame frame) {
        history.push(frame);
        for (Operation operation : operations) operation.run(frame, tick, history);
        tick++;
        Aim aim = output.aim;
        if (aim == null || !aim.angle().finite()) return null;
        Node n = output.node;
        var axes = switch (n.text("Axes")) {
            case "Yaw only" -> RotationRequest.Axes.YAW_ONLY;
            case "Pitch only" -> RotationRequest.Axes.PITCH_ONLY;
            default -> RotationRequest.Axes.BOTH;
        };
        Angle angle = frame.start().blend(aim.angle(), 1, 1);
        return new Result(aim.target().id(), angle, n.flag("Silent"), MovementCorrection.valueOf(n.text("Movement fix")),
                n.flag("Continuous yaw"), axes);
    }

    /** Collected only by the editor's isolated simulation, after the frame has finished. */
    Angle trace(Set<Integer> running) {
        running.clear();
        for (Operation op : operations) {
            if (op.active && (op.aim != null || op.number != null || op.target != null || op.ranked != null))
                traceParts(op.node, running);
        }
        return output.aim == null ? null : output.aim.goal();
    }

    private static void traceParts(Node node, Set<Integer> running) {
        if (!running.add(node.id)) return;
        for (var link : node.links()) if (link.input().component()) traceParts(link.from(), running);
    }

    List<MotionHistory.Debug> debug() { return history.debug; }

    void reset() {
        clearState();
        history.clear();
    }

    void observe(AimFrame frame) {
        clearState();
        history.push(frame);
    }

    private void clearState() {
        if (tick == 0) return;
        for (Operation op : operations) {
            op.clearOutput();
            op.lastRun = -2;
            op.state = null;
        }
        tick = 0;
    }

    private static final class Operation {
        private final Node node;
        private final ScoreExpression expression;
        private final EnumMap<Pin, Operation> sources = new EnumMap<>(Pin.class);
        private boolean active;
        private Target target;
        private List<Rank> ranked;
        private Aim aim;
        private Aim reference;
        private Noise2 pitchReceiver;
        private Double number;

        private int lastRun = -2, lastId;
        private Object state;

        Operation(Node node, ScoreExpression expression) {
            this.node = node;
            this.expression = expression;
        }

        private void clearOutput() {
            active = false;
            target = null;
            ranked = null;
            aim = reference = null;
            pitchReceiver = null;
            number = null;
        }

        private Double scalar(Pin input) {
            Operation source = sources.get(input);
            if (source == null || input == WEIGHT && !node.usesWeight()) return node.number("Weight B");
            if (source.number == null) return null;
            return switch (node.input(input).output()) {
                case INVERSE, NO -> 1 - source.number;
                default -> source.number;
            };
        }

        private Aim aim(Pin input, AimFrame f) {
            Operation source = sources.get(input);
            Pin pin = node.input(input).output();
            if (pin == TARGET) return source.target == null ? null : f.at(source.target, clamp(f.eye(), source.target.box()));
            if (source.aim == null) return null;
            return pin == RAW || pin == POINT ? source.aim.raw() : source.aim;
        }

        private void prepare(int tick, int entityId) {
            boolean keepsVelocity = switch (node.kind) {
                case NOISE_1, NOISE_2, NOISE_3, TURBO, ADVANCED, POLAR_TEST, CIRCLE -> true;
                default -> false;
            };
            if (state == null || tick != lastRun + 1 || !keepsVelocity && lastId != entityId) {
                state = switch (node.kind.signature) {
                    case SELECT -> new TargetSelection();
                    case PICK, REFINE -> new AimPoints();
                    case PATH_STEP -> new AimPath();
                    case SOLVER -> switch (node.kind) {
                        case NOISE_1 -> new Noise1();
                        case NOISE_2 -> new Noise2();
                        case NOISE_3 -> new Noise3(node);
                        case TURBO -> new Turbo();
                        case AI -> new AiPlaceholder();
                        default -> throw new IllegalStateException(node.kind.name());
                    };
                    case MODIFY -> node.kind.stage == NodeKind.Stage.POST ? new PostProcessing() : new Randomize();
                    default -> throw new IllegalStateException(node.kind.name());
                };
            }
            lastId = entityId;
            lastRun = tick;
        }

        void run(AimFrame f, int tick, MotionHistory history) {
            clearOutput();
            if (sources.containsKey(WHEN)) {
                Double enabled = scalar(WHEN);
                if (enabled == null || enabled < .5) return;
            }
            active = true;
            switch (node.kind.signature) {
                case START -> {
                    ranked = f.targets().stream().map(t -> new Rank(t, 0)).toList();
                    number = f.charge();
                }
                case FILTER_LIST, RANK, SELECT -> {
                    List<Rank> input = sources.get(CANDIDATES).ranked;
                    if (input == null) return;
                    if (node.kind == NodeKind.FILTER) ranked = TargetSelection.filter(node, f, input);
                    else if (node.kind == NodeKind.LOCK) {
                        prepare(tick, 0);
                        target = ((TargetSelection) state).lock(node, input);
                    } else {
                        ranked = TargetSelection.sort(node, f, input, expression);
                        if (!ranked.isEmpty()) target = ranked.getFirst().target();
                    }
                }
                case MIX_LIST -> {
                    List<Rank> a = sources.get(RANK_A).ranked, b = sources.get(RANK_B).ranked;
                    Double weight = scalar(WEIGHT);
                    boolean both = node.flag("Require both");
                    if (weight == null || both && (a == null || b == null)) return;
                    ranked = a == null ? b : b == null ? a : TargetSelection.mix(a, b, weight, both);
                    if (ranked != null && !ranked.isEmpty()) target = ranked.getFirst().target();
                }
                case PICK, MEASUREMENT -> {
                    Target t = sources.get(TARGET).target;
                    if (t == null) return;
                    if (node.kind == NodeKind.MEASURE) number = TargetSelection.measure(node, f, t);
                    else {
                        prepare(tick, t.id());
                        aim = ((AimPoints) state).pick(node, f, t);
                    }
                }
                case REFINE, PATH_STEP, SOLVER, MODIFY -> {
                    Pin pin = node.kind.dataInputs.getFirst();
                    Aim input = aim(pin, f);
                    if (input == null) return;
                    prepare(tick, input.target().id());
                    Operation source = sources.get(pin);
                    if (node.kind.signature == NodeKind.Signature.SOLVER) {
                        reference = input;
                        if (state instanceof Noise2 solver) pitchReceiver = solver;
                    } else if (node.input(pin).output() == ROTATION) {
                        reference = source.reference;
                        pitchReceiver = source.pitchReceiver;
                    }
                    aim = switch (state) {
                        case AimPoints points -> points.refine(node, f, input);
                        case AimPath path -> path.step(node, f, input);
                        case Randomize random -> random.apply(node, f, input);
                        case Noise1 solver -> solver.solve(node, f, input, history);
                        case Noise2 solver -> solver.solve(node, f, input, history);
                        case Noise3 solver -> solver.solve(f, input, history);
                        case Turbo solver -> solver.solve(node, f, input, history);
                        case AiPlaceholder solver -> solver.solve(node, f, input);
                        case PostProcessing post -> post.apply(node, f, input, history,
                                reference == null ? input : reference, pitchReceiver);
                        default -> throw new IllegalStateException(node.kind.name());
                    };
                }
                case MIX_POINT, MIX_ROTATION -> {
                    Double weight = scalar(WEIGHT);
                    if (weight == null) return;
                    aim = node.kind == NodeKind.POINT_MIX
                            ? AimPoints.mix(node, f, aim(POINT_A, f), aim(POINT_B, f), weight)
                            : AimPath.mix(node, f, aim(ROT_A, f), aim(ROT_B, f), weight, tick);
                    // An unchanged branch can receive corrections. A blended rotation has no single owning solver.
                    if (aim != null && node.kind == NodeKind.MIXTURE) {
                        Operation a = sources.get(ROT_A), b = sources.get(ROT_B);
                        Operation selected = aim == a.aim ? a : aim == b.aim ? b : null;
                        if (selected != null) {
                            reference = selected.reference;
                            pitchReceiver = selected.pitchReceiver;
                        }
                    }
                }
                case NUMBER -> {
                    double phase = (tick % node.integer("Period ticks")) / (double) node.integer("Period ticks");
                    double wave = switch (node.text("Wave")) {
                        case "Sine" -> .5 - .5 * Math.cos(phase * Math.PI * 2);
                        case "Triangle" -> 1 - Math.abs(phase * 2 - 1);
                        case "Square" -> phase < .5 ? 0 : 1;
                        default -> 1;
                    };
                    Parameter.Range range = node.range("Output range");
                    number = lerp(range.low(), range.high(), wave);
                }
                case CONDITION -> {
                    Double value = scalar(VALUE);
                    if (value != null) number = value >= node.number("Threshold") ? 1d : 0d;
                }
                case END -> aim = aim(ROTATION, f);
            }
        }
    }
}
