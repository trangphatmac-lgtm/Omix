package cn.omix.config;

import cn.omix.module.value.impl.RangeValue;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Shared wire format for profiles, script snapshots and the web UI. */
public final class RangeConfig {
    private RangeConfig() {}

    public static JsonObject encode(RangeValue range) {
        return interval(range.getLower(), range.getUpper());
    }

    private static JsonObject interval(float min, float max) {
        JsonObject result = new JsonObject();
        result.addProperty("min", min);
        result.addProperty("max", max);
        return result;
    }

    public static void apply(RangeValue range, JsonElement input) {
        if (!input.isJsonObject()) throw new IllegalArgumentException("Expected a range object");
        JsonObject pair = input.getAsJsonObject();
        Float min = number(pair.get("min"));
        Float max = number(pair.get("max"));
        if (min == null || max == null) throw new IllegalArgumentException("Expected numeric min and max");
        range.setValue(min, max);
    }

    /** Normalize the retained profile before applying it so obsolete keys cannot reappear on save. */
    public static void migrate(JsonObject values, RangeValue range) {
        String legacyName = range.getLegacyName();
        if (legacyName == null) return;
        String name = range.getName();
        JsonElement current = values.get(name);
        JsonObject pair = current != null && current.isJsonObject() ? current.getAsJsonObject() : new JsonObject();
        Float fixed = number(current);
        Float min = number(pair.get("min"));
        Float max = number(pair.get("max"));
        Float oldMin = removeEndpoint(values, legacyName, "Min");
        Float oldMax = removeEndpoint(values, legacyName, "Max");
        if (min == null) min = oldMin != null ? oldMin : fixed;
        if (max == null) max = oldMax != null ? oldMax : fixed;
        if (min != null || max != null) {
            values.add(name, interval(min != null ? min : range.getDefaultLower(),
                                      max != null ? max : range.getDefaultUpper()));
        }
    }

    private static Float removeEndpoint(JsonObject values, String name, String side) {
        Float result = null;
        for (String key : new String[]{side + " " + name, name + " " + side, side + name, name + side}) {
            JsonElement value = values.remove(key);
            if (result == null) result = number(value);
        }
        return result;
    }

    private static Float number(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return null;
        float value = element.getAsFloat();
        return Float.isFinite(value) ? value : null;
    }
}
