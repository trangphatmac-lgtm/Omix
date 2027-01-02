package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Deterministic fallback until a trained model and its input normalization are available. */
final class AiPlaceholder {
    Aim solve(Node n, AimFrame f, Aim input) {
        double amount = n.number("Response");
        return input.with(f.start().limit(f.start().blend(input.angle(), amount, amount), n.number("Max yaw"), n.number("Max pitch")));
    }
}
