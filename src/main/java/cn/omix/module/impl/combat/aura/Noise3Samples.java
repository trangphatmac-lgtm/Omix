package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Runtime samplers for a compiled node. A read never advances a noise layer implicitly. */
final class Noise3Samples {
    final Node node;
    private final Map<String, NoiseLayers.Signal> signals = new HashMap<>();
    private final Map<String, Double> last = new HashMap<>();
    private final long circleSeed = java.util.concurrent.ThreadLocalRandom.current().nextLong();

    Noise3Samples(Node node) { this.node = node; }

    private NoiseLayers.Signal signal(String key) {
        return signals.computeIfAbsent(key, k -> {
            var layers = (NoiseLayers) node.get(k + " layers");
            float ms = k.equals("Disturbance") || k.endsWith("Miss strength") ? 16.6f : 50;
            Random seed = null;
            if (k.contains(" Circle ") && !k.endsWith("Strength")) {
                seed = new Random(circleSeed);
                String prefix = k.substring(0, k.indexOf(" Circle ") + 8);
                if (!k.endsWith("Radius")) {
                    skip(seed, prefix + "Radius");
                    if (!k.endsWith("Angle rate")) skip(seed, prefix + "Angle rate");
                }
            }
            return new NoiseLayers.Signal(layers, ms, seed);
        });
    }

    private void skip(Random random, String key) {
        int count = ((NoiseLayers) node.get(key + " layers")).layers().size();
        for (int i = 0; i < count; i++) random.nextFloat();
    }

    void reset(String key, float phase) { signal(key).reset(phase); }
    void step(String key) { signal(key).step(); }
    double variance(String key, double center, double radius) {
        return center + signal(key).value(0) * radius * node.number(key) / 100;
    }
    double strength(String key, float offset) { return signal(key).value(offset) * node.number(key); }
    double interval(String key) { return interval(key, 1); }
    double interval(String key, double sharpness) {
        double factor = signal(key).value(0) * .5 + .5;
        return interpolate(node.range(key), sharpness == 1 ? factor : Math.pow(factor, sharpness));
    }
    double stepped(String key) {
        step(key);
        return interval(key);
    }

    int integer(String key) { return (int) draw(key, node.range(key), true); }
    double decimal(String key) { return draw(key, node.range(key), false); }

    /** Additional smoothing is sampled as an integer percentage in Augustus. */
    double smoothing(String key) {
        Parameter.Range r = node.range(key);
        if (r.low() == r.high()) return r.low();
        return draw(key, new Parameter.Range(r.low() * 100, r.high() * 100), true) / 100;
    }

    private double draw(String key, Parameter.Range range, boolean integer) {
        if (range.high() == range.low()) return integer ? Math.round(range.low()) : range.low();
        double value = integer ? ticks(range) : sample(range);
        if (Boolean.TRUE.equals(node.get(key + Noise3Settings.REPEAT))) {
            double previous = last.computeIfAbsent(key, k -> integer ? ticks(range) : sample(range));
            for (int i = 0; i < 30 && value == previous; i++) value = integer ? ticks(range) : sample(range);
            last.put(key, value);
        }
        return value;
    }
}
