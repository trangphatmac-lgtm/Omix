package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

final class TargetSelection {
    record Rank(Target target, double score) {}

    static List<Rank> sort(Node n, AimFrame f, List<Rank> input, ScoreExpression expression) {
        List<Rank> ranked = new ArrayList<>(input.size());
        for (Rank candidate : input) {
            Target target = candidate.target;
            double score;
            if (expression != null) {
                score = expression.evaluate(new ScoreExpression.Metrics(f, target));
                if (n.flag("Higher wins")) score = -score;
            } else {
                score = priority(n.text("Priority"), f, target);
                if (n.flag("Reverse")) score = -score;
            }
            if (Double.isFinite(score)) ranked.add(new Rank(target, score));
        }
        // Stable sort allows preceding selectors to resolve ties.
        ranked.sort(Comparator.comparingDouble(Rank::score));
        return ranked;
    }

    private static double priority(String mode, AimFrame f, Target t) {
        return switch (mode) {
            case "Distance" -> f.distance(t);
            case "Health" -> t.health() + t.absorption();
            case "Fov" -> f.fov(t);
            case "LivingTime" -> -t.livingTime();
            case "Armor" -> t.armor();
            case "Single" -> t.id() == f.previousId() ? -1 : f.fov(t);
            case "Ultimate" -> f.hits(t, f.start()) ? t.hurtTime() * 6 + f.distance(t)
                    : t.id() == f.previousId() ? 1000 : 10_000 + f.distance(t);
            case "ShortAim", "ShortAimSwitch" -> {
                double angle = f.start().distance(f.look(clamp(f.eye(), t.box())));
                yield angle + (!f.hits(t, f.start()) ? 11_000 : mode.equals("ShortAimSwitch") ? 1000 * t.hurtTime() : 0);
            }
            default -> throw new IllegalArgumentException(mode);
        };
    }

    static List<Rank> filter(Node n, AimFrame f, List<Rank> input) {
        Parameter.Range distance = n.range("Distance");
        return input.stream().filter(candidate -> {
            Target t = candidate.target;
            Angle nearest = f.look(clamp(f.eye(), t.box()));
            double d = f.distance(t);
            return t.livingTime() >= n.integer("Min age") && d >= distance.low() && d <= distance.high()
                    && Math.abs(f.camera().dy(nearest)) <= n.number("Yaw FOV")
                    && Math.abs(f.camera().dp(nearest)) <= n.number("Pitch FOV")
                    && (!n.flag("Visible only") || f.visibility().test(t, t.head(), false)
                        || f.visibility().test(t, clamp(f.eye(), t.box()), false));
        }).toList();
    }

    static List<Rank> mix(List<Rank> a, List<Rank> b, double weight, boolean both) {
        var left = new HashMap<Integer, Double>();
        var right = new HashMap<Integer, Double>();
        var union = new LinkedHashMap<Integer, Target>();
        for (int i = 0; i < a.size(); i++) {
            Target t = a.get(i).target;
            union.put(t.id(), t);
            left.put(t.id(), (double) i / Math.max(1, a.size() - 1));
        }
        for (int i = 0; i < b.size(); i++) {
            Target t = b.get(i).target;
            union.put(t.id(), t);
            right.put(t.id(), (double) i / Math.max(1, b.size() - 1));
        }
        List<Rank> result = new ArrayList<>();
        for (Target t : union.values()) {
            if (both && (!left.containsKey(t.id()) || !right.containsKey(t.id()))) continue;
            result.add(new Rank(t, lerp(left.getOrDefault(t.id(), 2.0), right.getOrDefault(t.id(), 2.0), weight)));
        }
        result.sort(Comparator.comparingDouble(Rank::score));
        return result;
    }

    static double measure(Node n, AimFrame f, Target t) {
        double value = switch (n.text("Metric")) {
            case "HurtTime" -> t.hurtTime();
            case "Speed" -> t.motion().length();
            case "LivingTime" -> t.livingTime();
            default -> priority(n.text("Metric"), f, t);
        };
        Parameter.Range r = n.range("Input interval");
        double weight = Math.clamp((value - r.low()) / Math.max(.0001, r.high() - r.low()), 0, 1);
        return n.flag("Smoothstep") ? smooth(weight) : weight;
    }

    private int current = Integer.MIN_VALUE, pending, wait;

    Target lock(Node n, List<Rank> list) {
        if (list.isEmpty()) {
            wait = 0;
            current = Integer.MIN_VALUE;
            return null;
        }
        Rank best = list.getFirst();
        int index = 0;
        while (index < list.size() && list.get(index).target.id() != current) index++;
        if (index < list.size()) {
            Rank held = list.get(index);
            switch (n.text("Mode")) {
                case "Single" -> { return held.target; }
                case "Switch" -> {
                    if (--wait > 0) return held.target;
                    best = list.get((index + 1) % list.size());
                }
                case "Hold" -> {
                    if (best.score + n.number("Margin") >= held.score) {
                        pending = current;
                        return held.target;
                    }
                    if (pending != best.target.id()) {
                        pending = best.target.id();
                        wait = ticks(n.range("Delay ticks"));
                    }
                    if (wait-- > 0) return held.target;
                }
            }
        }
        pending = current = best.target.id();
        wait = ticks(n.range("Delay ticks"));
        return best.target;
    }
}
