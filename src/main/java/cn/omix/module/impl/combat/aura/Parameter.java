package cn.omix.module.impl.combat.aura;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.List;

/** One schema drives the inspector, persistence and runtime bounds. */
public record Parameter(String name, Object initial, double min, double max, List<String> choices,
                        String section, int precision) {
    Parameter(String name, Object initial, double min, double max, List<String> choices) {
        this(name, initial, min, max, choices, "", -1);
    }

    public String label() {
        if (section.isEmpty()) return name;
        String[] parts = section.split("/", 2);
        String visible = name;
        if (parts.length == 2) {
            String prefix = parts[0] + " " + parts[1] + " ";
            if (visible.startsWith(prefix)) visible = visible.substring(prefix.length());
            else if (visible.startsWith(parts[0] + " ")) visible = visible.substring(parts[0].length() + 1);
            else if (parts[1].endsWith("overshoot") && visible.startsWith(parts[1] + " ")) visible = visible.substring(parts[1].length() + 1);
        }
        return visible;
    }

    /** Keep saved units stable while displaying Augustus percentages and setting names. */
    public double displayScale() {
        if (section.isEmpty()) return 1;
        return switch (name) {
            case "Prediction error", "Error smoothing", "Orthogonal scale", "Best pitch mix", "On target",
                    "Yaw smoothing", "Pitch smoothing" -> 100;
            case "Inaccuracy" -> 5;
            default -> 1;
        };
    }

    public int displayPrecision() {
        if (displayScale() != 1) return 0;
        if (precision >= 0) return precision;
        return switch (name) {
            case "Max reach" -> 3;
            case "Inner radius", "Max yaw step", "Max pitch step", "Yaw change", "Pitch change", "Outlier degrees" -> 2;
            case "Samples", "Min age", "Attention", "Buffer size", "Lookahead", "Time offset", "Outlier delay",
                    "Correction delay", "Duration", "Resync delay ms", "Target response", "Player response",
                    "Period ticks", "Delay ticks", "Interval ticks", "Blend ticks", "Reaction ticks", "Recheck ticks",
                    "Hold ticks", "Active ticks", "Suppress ticks", "Reaim ticks", "Miss ticks", "Max turn",
                    "Min speed %", "Dynamic speed %", "Extra speed %", "Idle aim %", "Reduce chance %",
                    "Aim speed %", "Correction %", "Aimpoint angle", "Aim speed", "Acceleration" -> 0;
            default -> max - min <= 10 ? 2 : 1;
        };
    }

    public String compactName() {
        return switch (name) {
            case "Prediction error" -> "Pred. error %";
            case "Error smoothing" -> "Smoothing %";
            case "Inaccuracy" -> "Extra error %";
            case "Best pitch mix" -> "Best pitch %";
            case "Orthogonal scale" -> "Bend scale %";
            case "On target" -> "On target %";
            default -> label() + (displayScale() == 1 ? "" : " %");
        };
    }

    public String displayName() {
        if (section.isEmpty()) return name;
        return switch (name) {
            case "Prediction error" -> "Prediction inaccuracy %";
            case "Error smoothing" -> "Prediction smoothing %";
            case "Inaccuracy" -> "Additional inaccuracy %";
            case "Best pitch mix" -> "BestVec pitch interpolation %";
            case "On target" -> "Rotation on target %";
            case "Max bend" -> "Max orthogonal movement";
            case "Aimpoint angle" -> "Max aimpoint angle difference";
            case "Ease out" -> "Duplicate end control point";
            case "Correction %" -> "Super correction probability %";
            case "Extra accuracy" -> "Additional accuracy";
            default -> label() + (displayScale() == 1 ? "" : " %");
        };
    }

    Parameter group(String group, int digits) {
        return new Parameter(name, initial, min, max, choices, group, digits);
    }

    static Parameter layers(String name, int count, boolean dynamic) {
        return new Parameter(name + " layers", NoiseLayers.defaults(count, dynamic), 0, 0, List.of());
    }

    public record Range(double low, double high) {}

    static Parameter toggle(String name, boolean initial) {
        return new Parameter(name, initial, 0, 1, List.of());
    }

    static Parameter choice(String name, String... choices) {
        return new Parameter(name, choices[0], 0, 0, List.of(choices));
    }

    static Parameter number(String name, double initial, double min, double max) {
        return new Parameter(name, initial, min, max, List.of());
    }

    static Parameter range(String name, double low, double high, double min, double max) {
        return new Parameter(name, new Range(low, high), min, max, List.of());
    }

    static Parameter recording() {
        return new Parameter("Recorded pattern", "", 0, 262144, List.of());
    }

    static Parameter expression() {
        return new Parameter("Formula", "distance + health * 0.2\n  + fov / 90 - current * 0.5", 0, 512, List.of());
    }

    public Object checked(Object value) {
        if (initial instanceof NoiseLayers && value instanceof NoiseLayers) return value;
        if (initial instanceof Range && value instanceof Number n) {
            double v = limit(n.doubleValue());
            return new Range(v, v);
        }
        if (initial instanceof Range && value instanceof Range r) {
            return new Range(limit(Math.min(r.low, r.high)), limit(Math.max(r.low, r.high)));
        }
        if (initial instanceof Double && value instanceof Number n) return limit(n.doubleValue());
        if (initial instanceof Boolean && value instanceof Boolean) return value;
        if (initial instanceof String && value instanceof String s
                && (choices.isEmpty() ? s.length() <= max : choices.contains(s))) {
            if (name.equals("Recorded pattern")) return RecordedJitter.validate(s);
            return s;
        }
        throw new IllegalArgumentException("Invalid " + name);
    }

    private double limit(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Invalid " + name);
        return Math.clamp(value, min, max);
    }

    Object read(JsonElement json) {
        if (initial instanceof NoiseLayers) return checked(NoiseLayers.read(json));
        if (json.isJsonArray() && json.getAsJsonArray().size() == 2) {
            JsonArray pair = json.getAsJsonArray();
            return checked(new Range(pair.get(0).getAsDouble(), pair.get(1).getAsDouble()));
        }
        JsonPrimitive p = json.getAsJsonPrimitive();
        if (p.isBoolean()) return checked(p.getAsBoolean());
        if (p.isNumber()) return checked(p.getAsDouble());
        return checked(p.getAsString());
    }

    JsonElement write(Object value) {
        if (value instanceof NoiseLayers profile) return profile.json();
        if (value instanceof Range r) {
            JsonArray pair = new JsonArray();
            pair.add(r.low);
            pair.add(r.high);
            return pair;
        }
        if (value instanceof Boolean b) return new JsonPrimitive(b);
        if (value instanceof Number n) return new JsonPrimitive(n);
        return new JsonPrimitive((String) value);
    }
}
