package cn.omix.module.impl.combat.aura;

import com.google.gson.Gson;
import com.google.gson.JsonElement;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static cn.omix.module.impl.combat.aura.AimFrame.lerp;

/** Immutable, serializable Noise3 settings. Each live node owns separate phase cursors. */
public record NoiseLayers(List<Layer> layers) {
    private static final Gson GSON = new Gson();
    public static final int LIMIT = 12;
    public enum Type { Sinus, Noise }

    /** A dynamic interval is modulated by its own single layer, as in NoiseLayerBuilder. */
    public record Rate(double low, double high, Type modulator, double frequency, double change, double sharpness) {
        public Rate {
            low = bounded(low, .1, 25);
            high = bounded(high, low, 25);
            frequency = bounded(frequency, .1, 10);
            change = bounded(change, .1, 25);
            sharpness = sharpness == 0 ? 1 : bounded(sharpness, .5, 10);
            if (modulator == null) throw new IllegalArgumentException("Missing rate type");
        }
        public static Rate fixed(double value) { return new Rate(value, value, Type.Sinus, 1, 1, 1); }
    }

    public record Layer(Type type, double strength, boolean dynamic, Rate frequency, Rate change) {
        public Layer {
            if (type == null || frequency == null || change == null) throw new IllegalArgumentException("Incomplete layer");
            strength = bounded(strength, .1, 100);
            if (!dynamic) {
                frequency = Rate.fixed(Math.min(10, frequency.low));
                change = Rate.fixed(change.low);
            }
        }
        public static Layer defaults(boolean dynamic) {
            return new Layer(Type.Sinus, .1, dynamic, Rate.fixed(1), Rate.fixed(1));
        }
    }

    public NoiseLayers {
        if (layers.isEmpty() || layers.size() > LIMIT) throw new IllegalArgumentException("Invalid layer count");
        layers = List.copyOf(layers);
    }

    private static double bounded(double v, double low, double high) {
        if (!Double.isFinite(v)) throw new IllegalArgumentException("Invalid layer setting");
        return Math.clamp(v, low, high);
    }

    static NoiseLayers defaults(int count, boolean dynamic) {
        return new NoiseLayers(java.util.Collections.nCopies(count, Layer.defaults(dynamic)));
    }

    public NoiseLayers replace(int index, Layer next) {
        List<Layer> copy = new ArrayList<>(layers);
        if (next == null) copy.remove(index);
        else if (index == copy.size()) copy.add(next);
        else copy.set(index, next);
        return new NoiseLayers(copy);
    }

    static NoiseLayers read(JsonElement json) {
        return GSON.fromJson(json, NoiseLayers.class);
    }

    JsonElement json() { return GSON.toJsonTree(this); }

    /** Interval, normalized variance and strength-based settings share the same weighted sampler. */
    static final class Signal {
        private final NoiseLayers profile;
        private final float[] offsets, phase, subPhase, subOffset;
        private final float stepMillis;
        private final double totalStrength;

        Signal(NoiseLayers profile, float stepMillis, Random circleSeed) {
            this.profile = profile;
            this.stepMillis = stepMillis;
            int count = profile.layers.size();
            offsets = new float[count];
            phase = new float[count];
            subPhase = new float[count];
            subOffset = new float[count];
            double total = 0;
            for (int i = 0; i < count; i++) {
                offsets[i] = circleSeed == null ? (float) AimFrame.random() : circleSeed.nextFloat() * 200 - 100;
                subOffset[i] = (float) AimFrame.random();
                total += profile.layers.get(i).strength;
            }
            totalStrength = total;
        }

        void reset(float value) { java.util.Arrays.fill(phase, value); }

        void step() {
            for (int i = 0; i < phase.length; i++) {
                Layer layer = profile.layers.get(i);
                boolean sinus = layer.type == Type.Sinus;
                Rate rate = sinus ? layer.frequency : layer.change;
                double speed = rate.low;
                if (layer.dynamic) {
                    subPhase[i] = advance(subPhase[i], rate.modulator, rate.frequency, rate.change, 50);
                    double factor = sample(rate.modulator, subPhase[i], subOffset[i]) * .5 + .5;
                    speed = lerp(rate.low, rate.high, rate.sharpness == 1 ? factor : Math.pow(factor, rate.sharpness));
                    phase[i] += (float) speed * stepMillis / (sinus ? 1000f : 4000f);
                } else {
                    phase[i] = advance(phase[i], layer.type, speed, speed, stepMillis);
                }
            }
        }

        private static float advance(float current, Type type, double frequency, double change, float ms) {
            if (type == Type.Noise) return current + (float) change * ms / 4000f;
            return (current + (float) frequency * (ms / 1000f)) % 1f;
        }

        private static double sample(Type type, float phase, float offset) {
            return type == Type.Noise ? Simplex.noise(phase, offset) : Math.sin(phase * 2f * Math.PI + offset);
        }

        double value(float offset) {
            if (phase.length == 1)
                return sample(profile.layers.getFirst().type, phase[0], offsets[0] + offset);
            double sum = 0;
            for (int i = 0; i < phase.length; i++) {
                Layer layer = profile.layers.get(i);
                sum += sample(layer.type, phase[i], offsets[i] + offset) * layer.strength;
            }
            return sum / totalStrength;
        }
    }
}
