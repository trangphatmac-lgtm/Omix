package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.NoiseLayers.Layer;
import cn.omix.module.impl.combat.aura.NoiseLayers.Rate;
import cn.omix.module.impl.combat.aura.NoiseLayers.Type;
import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import java.util.ArrayList;
import java.util.List;

import static cn.omix.module.impl.combat.aura.Parameter.*;

/** One node per weighted layer. Switching waveforms preserves the settings of the other waveform. */
final class LayerSettings {
    private LayerSettings() {}

    static Parameter[] fields() {
        List<Parameter> fields = new ArrayList<>();
        fields.add(choice("Wave", "Sinus", "Noise"));
        fields.add(number("Weight", .1, .1, 100).group("Layer", 2));
        fields.add(toggle("Dynamic interval", false));
        for (Type type : Type.values()) {
            String p = type + " ";
            String label = type == Type.Sinus ? "Frequency" : "Rate of change";
            fields.add(number(p + label, 1, .1, type == Type.Sinus ? 10 : 25).group(type + "/Fixed", 2));
            fields.add(range(p + label + " range", 1, 1, .1, 25).group(type + "/Dynamic", 2));
            fields.add(choice(p + "Modulator", "Sinus", "Noise").group(type + "/Dynamic", 0));
            fields.add(number(p + "Mod. frequency", 1, .1, 10).group(type + "/Dynamic", 2));
            fields.add(number(p + "Mod. rate", 1, .1, 25).group(type + "/Dynamic", 2));
            fields.add(number(p + "Sharpness", 1, .5, 10).group(type + "/Dynamic", 2));
        }
        return fields.toArray(Parameter[]::new);
    }

    static Layer read(Node node) {
        boolean dynamic = node.flag("Dynamic interval");
        return new Layer(Type.valueOf(node.text("Wave")), node.number("Weight"), dynamic,
                rate(node, Type.Sinus, dynamic), rate(node, Type.Noise, dynamic));
    }

    private static Rate rate(Node node, Type type, boolean dynamic) {
        String p = type + " ";
        String label = p + (type == Type.Sinus ? "Frequency" : "Rate of change");
        if (!dynamic) return Rate.fixed(node.number(label));
        Range range = node.range(label + " range");
        return new Rate(range.low(), range.high(), Type.valueOf(node.text(p + "Modulator")),
                node.number(p + "Mod. frequency"), node.number(p + "Mod. rate"), node.number(p + "Sharpness"));
    }

    static void load(Node node, Layer layer) {
        node.set("Wave", layer.type().name());
        node.set("Weight", layer.strength());
        node.set("Dynamic interval", layer.dynamic());
        load(node, Type.Sinus, layer.frequency());
        load(node, Type.Noise, layer.change());
    }

    private static void load(Node node, Type type, Rate rate) {
        String p = type + " ";
        String label = p + (type == Type.Sinus ? "Frequency" : "Rate of change");
        node.set(label, rate.low());
        node.set(label + " range", new Range(rate.low(), rate.high()));
        node.set(p + "Modulator", rate.modulator().name());
        node.set(p + "Mod. frequency", rate.frequency());
        node.set(p + "Mod. rate", rate.change());
        node.set(p + "Sharpness", rate.sharpness());
    }
}
