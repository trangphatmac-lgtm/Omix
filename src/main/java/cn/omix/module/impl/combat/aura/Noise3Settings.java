package cn.omix.module.impl.combat.aura;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static cn.omix.module.impl.combat.aura.Parameter.*;

/** The four groups have independent strengths, surface constraints, clocks and layers. */
final class Noise3Settings {
    static final String YAW = "Yaw", PITCH = "Pitch", PRED_YAW = "Predicted yaw", PRED_PITCH = "Predicted pitch";
    static final String GLOBAL = "Global";
    static final String REPEAT = " • no repeats";

    enum Mode {
        BEST("BestVec"), MID("Mid"), NEAREST("NearestVec"), GOAL("Nearest goal"), POINT("Point"),
        NOISE("Noise"), FUTURE("Future"), INTERVAL("Future interval"), NOOB("Noob"), ESOUND("Esound"),
        CIRCLE("Circle"), RANDOM("Randompoint"), RANGE("Range based");

        final String label;
        Mode(String label) { this.label = label; }

        boolean supports(boolean vertical, boolean predicted) {
            return switch (this) {
                case POINT -> !vertical;
                case FUTURE, INTERVAL, NOOB -> vertical && !predicted;
                case ESOUND -> !predicted;
                case RANGE -> vertical;
                default -> true;
            };
        }

        boolean limiter() {
            return switch (this) {
                case NEAREST, GOAL, NOISE, ESOUND, CIRCLE, RANDOM -> true;
                default -> false;
            };
        }
    }

    private final List<Parameter> fields = new ArrayList<>();
    private String group;

    /** Canonical keys used by the Augustus solvers and pre-v3 documents. Never exposed as one editor node. */
    private static final List<Parameter> ALL = List.of(parameters());
    private static final Map<String, Parameter> BY_NAME = ALL.stream()
            .collect(Collectors.toUnmodifiableMap(Parameter::name, p -> p));

    private static Parameter[] parameters() {
        Noise3Settings s = new Noise3Settings();
        s.mouse();
        s.prediction();
        s.group = GLOBAL + "/Randompoint";
        s.ticker("Global ");
        s.group = GLOBAL + "/Silence";
        s.silence("Global ", true);
        s.axis(YAW, false, false);
        s.axis(PRED_YAW, false, true);
        s.axis(PITCH, true, false);
        s.axis(PRED_PITCH, true, true);
        return s.fields.toArray(Parameter[]::new);
    }

    static Parameter[] fields(String... names) {
        List<Parameter> parts = new ArrayList<>();
        for (String name : names) {
            parts.add(parameter(name));
            Parameter repeat = BY_NAME.get(name + REPEAT);
            if (repeat != null) parts.add(repeat);
        }
        return parts.toArray(Parameter[]::new);
    }

    static Parameter parameter(String name) {
        Parameter parameter = BY_NAME.get(name);
        if (parameter == null) throw new IllegalArgumentException("Unknown Noise3 setting " + name);
        return parameter;
    }

    /** Axis selectors only offer scopes that the original mode supports. */
    static Parameter[] point(Mode mode) {
        List<String> scopes = new ArrayList<>();
        for (String axis : List.of(YAW, PRED_YAW, PITCH, PRED_PITCH)) {
            if (mode.supports(axis.equals(PITCH) || axis.equals(PRED_PITCH), axis.startsWith("Predicted"))) scopes.add(axis);
        }
        String axis = scopes.getFirst();
        List<Parameter> controls = new ArrayList<>();
        if (scopes.size() > 1) controls.add(choice("Axis", scopes.toArray(String[]::new)));
        for (Parameter p : ALL) {
            if (!p.section().equals(axis + "/" + mode.label) || p.initial() instanceof NoiseLayers) continue;
            if (mode.limiter() && SURFACE.contains(p.label())) continue;
            if (mode == Mode.RANGE && REAIM.contains(p.label().replace(REPEAT, ""))) continue;
            Parameter local = local(p, axis + " " + mode.label + " ");
            // Adding a source should immediately give it weight. With no source connected the solver uses zero.
            controls.add(local.name().equals("Strength") ? range("Strength", 100, 100, 0, 100).group("Source", 0) : local);
        }
        return controls.toArray(Parameter[]::new);
    }

    private static final List<String> SURFACE = List.of("Restrict surface", "Unrestricted %", "Restriction %",
            "Min surface", "Blocks only %", "Min block surface", "Limit to hitbox");
    private static final List<String> REAIM = List.of("Tick offset", "Ticks off target", "Reaim anyway");

    static Parameter[] surface() {
        Parameter[] fields = localFields("Pitch Noise ", SURFACE.toArray(String[]::new));
        fields[0] = toggle("Restrict surface", true);
        return fields;
    }

    static Parameter[] reaim() {
        return localFields("Pitch Range based ", REAIM.toArray(String[]::new));
    }

    static Parameter[] localFields(String prefix, String... names) {
        List<Parameter> controls = new ArrayList<>();
        for (String name : names) {
            for (Parameter field : fields(prefix + name)) controls.add(local(field, prefix));
        }
        return controls.toArray(Parameter[]::new);
    }

    private static Parameter local(Parameter p, String prefix) {
        return new Parameter(p.name().substring(prefix.length()), p.initial(), p.min(), p.max(), p.choices(),
                "Noise3", p.precision());
    }

    private void add(Parameter p, int digits) { fields.add(p.group(group, digits)); }
    private void flag(String key, boolean initial) { add(toggle(key, initial), 0); }
    private void scalar(String key, double v, double min, double max, int digits) { add(number(key, v, min, max), digits); }
    private void interval(String key, double lo, double hi, double min, double max, int digits) {
        add(range(key, lo, hi, min, max), digits);
    }
    private void random(String key, double lo, double hi, double min, double max, int digits) {
        interval(key, lo, hi, min, max, digits);
        flag(key + REPEAT, false);
    }
    private void signal(String key, double lo, double hi, double min, double max, int digits) {
        interval(key, lo, hi, min, max, digits);
        add(layers(key, 1, false), 0);
    }
    private void variance(String key, int initial, int min, boolean dynamic) {
        scalar(key, initial, min, 100, 0);
        add(layers(key, 1, dynamic), 0);
    }

    private void mouse() {
        group = "Mouse/Motion";
        add(choice("Point selection", "Prediction", "Provided"), 0);
        flag("Smart aim", true);
        signal("Aim speed", 15, 20, 1, 100, 1);
        signal("Initial speed", 30, 40, 1, 100, 1);
        signal("Large speed", 30, 40, 1, 100, 1);
        scalar("Large turn", 30, 1, 180, 1);
        signal("Pre decel", 1, 1, .5, 2, 2);
        signal("Post decel", 1, 1, .5, 8, 2);
        signal("Fast decel", 2, 2, .5, 8, 2);
        scalar("Fast threshold", 10, 5, 20, 1);

        group = "Mouse/Disturbance";
        scalar("Disturbance", .2, 0, .5, 2);
        add(layers("Disturbance", 3, false), 0);
        scalar("Remove near noise %", 0, 0, 100, 0);
        random("Recheck ticks", 1, 5, 1, 8, 0);
        flag("Additional smoothing", false);
        random("Yaw smoothing", .5, .5, 0, 1, 2);
        random("Pitch smoothing", .5, .5, 0, 1, 2);

        group = "Mouse/Resync";
        random("Resync rate", .4, .6, 0, 1, 2);
        scalar("Resync on goal %", 0, 0, 100, 0);
        random("Resync recheck ticks", 1, 1, 1, 5, 0);
        interval("Resync delay ms", 0, 0, 0, 1000, 0);
        for (String axis : List.of(YAW, PITCH)) {
            group = "Mouse/" + axis + " overshoot";
            String p = axis + " overshoot ";
            interval(p + "Miss strength", 0, 0, -1, 1, 2);
            add(layers(p + "Miss strength", 2, false), 0);
            scalar(p + "Sharpness", 1, .5, 10, 1);
            scalar(p + "Buffer size", 10, 2, 30, 0);
            random(p + "Max miss", 5, 6, .1, 30, 2);
            random(p + "Suppress ticks", 0, 0, 0, 40, 0);
            flag(p + "Absolute miss", false);
            flag(p + "Apply to speed", false);
        }
    }

    private void prediction() {
        group = "Prediction/Timing";
        random("Reaction ticks", 3, 5, 0, 8, 0);
        random("Time offset", 0, 0, 0, 3, 0);
        random("Lookahead", 0, 0, 0, 3, 0);
        random("Prediction fail ticks", 0, 0, -3, 3, 0);
        random("Player fail ticks", 0, 0, -3, 3, 0);
        random("Target fail ticks", 0, 0, -3, 3, 0);
        random("Knowledge offset", 0, 0, 0, 3, 0);
        random("Input offset", 0, 0, -3, 3, 0);
        flag("Apply lookahead cap", false);
        flag("Apply split fail ticks", false);
        flag("Debug prediction", false);
        group = "Prediction/Filter";
        scalar("Filter angle", 20, 10, 30, 1);
        scalar("Instant filter angle", 20, 10, 30, 1);
        scalar("Filter time offset", 1, -2, 2, 0);
        scalar("Target offset", 0, -3, 3, 0);
        scalar("Player offset", 0, -3, 3, 0);
        scalar("Yaw fast threshold", 2, 0, 360, 1);
        scalar("Pitch fast threshold", 3, 0, 180, 1);
    }

    private void axis(String axis, boolean vertical, boolean predicted) {
        String p = axis + " ";
        if (!predicted) {
            group = axis + "/Bounds";
            scalar(p + "Offset", 0, 0, 20, 1);
            add(layers(p + "Offset", 1, false), 0);
            flag(p + "Constant bounds", false);
            scalar(p + "Size", 20, 1, 50, 1);
            flag(p + "Out of reach size", true);
            scalar(p + "Outside size", 20, 1, 50, 1);
        }
        for (Mode mode : Mode.values()) {
            if (!mode.supports(vertical, predicted)) continue;
            group = axis + "/" + mode.label;
            mode(p + mode.label + " ", mode, vertical);
        }
        group = axis + "/Silence";
        silence(p, false);
    }

    private void mode(String p, Mode mode, boolean vertical) {
        signal(p + "Strength", 0, 0, 0, 100, 0);
        switch (mode) {
            case BEST -> flag(p + "Avoid corner", false);
            case NEAREST -> {
                flag(p + "Expand box", false);
                flag(p + "Disable near edge", false);
                interval(p + "Edge threshold", .1, .2, 0, .5, 3);
            }
            case GOAL -> flag(p + "Expand box", false);
            case POINT -> {
                variance(p + "X variance", 100, 0, false);
                variance(p + "Z variance", 100, 0, false);
            }
            case NOISE -> variance(p + "Variance", 100, 1, true);
            case FUTURE, INTERVAL, NOOB -> {
                random(p + "Delay", 0, 0, 0, 3, 0);
                if (mode == Mode.INTERVAL) variance(p + "Variance", 100, 0, false);
            }
            case ESOUND -> scalar(p + "Lock tolerance", 1.5, .5, 3, 2);
            case CIRCLE -> {
                signal(p + "Radius", .15, .4, .01, .5, 2);
                signal(p + "Angle rate", .2, .4, .01, 180, 2);
                variance(p + "Center variance", 0, 0, false);
            }
            case RANDOM -> {
                flag(p + "Global ticker", false);
                ticker(p);
            }
            case RANGE -> {
                random(p + "Distance", 2.9, 3.1, 2, 4, 2);
                random(p + "Tick offset", 0, 2, 0, 8, 0);
                random(p + "Ticks off target", 3, 5, 0, 20, 0);
                random(p + "Reaim anyway", 15, 30, 0, 200, 0);
                random(p + "Rotation offset", -3, 3, -20, 20, 2);
            }
            default -> { }
        }
        if (mode != Mode.POINT) flag(p + "Restrict surface", false);
        if (mode.limiter()) {
            scalar(p + "Unrestricted %", 0, 0, 100, 1);
            scalar(p + "Restriction %", 100, 0, 100, 1);
            scalar(p + "Min surface", 1, 0, 30, 1);
            scalar(p + "Blocks only %", 100, 0, 100, 1);
            scalar(p + "Min block surface", 1, 0, 30, 1);
            if (vertical) flag(p + "Limit to hitbox", false);
        }
    }

    private void ticker(String p) {
        interval(p + "Regeneration", 1, 5, 1, 20, 0);
        flag(p + "Sync interpolation", false);
        interval(p + "Interpolation", 1, 5, 1, 20, 0);
    }

    private void silence(String p, boolean global) {
        if (!global) {
            flag(p + "Silence", false);
            flag(p + "Sync silence", true);
        }
        random(p + "Silent interval", 1, 1, 1, 20, 0);
        random(p + "Loud interval", 3, 5, 0, 40, 0);
        interval(p + "Silence strength", 1, 1, 0, 1, 2);
        interval(p + "Silence decrease", 0, 0, 0, 1, 2);
        flag(p + "Keep ticking", true);
        flag(p + "Silent off target", false);
    }
}
