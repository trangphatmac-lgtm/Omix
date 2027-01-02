package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;

import static cn.omix.module.impl.combat.aura.AimFrame.*;
import static cn.omix.module.impl.combat.aura.AngleRange.delta;
import static cn.omix.module.impl.combat.aura.MotionHistory.get;

/** One delayed snapshot schedule, with separate motion filters and projection times for the two axes. */
final class Noise3Prediction {
    record Projection(Vec3d player, Vec3d target, double rate, boolean filtered) {}
    private final Noise3Samples s;
    private final Node n;
    private int snapshot, reaction, fail, targetFail, playerFail, knowledgeOffset, inputOffset;
    int lookahead, deadline;
    boolean force;
    Projection yaw, pitch;

    Noise3Prediction(Noise3Samples samples) {
        s = samples;
        n = s.node;
    }

    void reset(int now) { snapshot = now - s.integer("Time offset"); }

    void update(MotionHistory h, Target t) {
        int now = h.now();
        if (now - snapshot >= reaction || lookahead > 0 && deadline <= now || force) {
            reset(now);
            reaction = s.integer("Reaction ticks");
            fail = s.integer("Prediction fail ticks");
            playerFail = s.integer("Player fail ticks");
            targetFail = s.integer("Target fail ticks");
            knowledgeOffset = s.integer("Knowledge offset");
            inputOffset = s.integer("Input offset");
            lookahead = s.integer("Lookahead");
            deadline = lookahead > 0 ? now + lookahead : 0;
            force = false;
        }
        int end = lookahead > 0 ? deadline : now + fail;
        yaw = filter(h, t, end, false);
        pitch = filter(h, t, end, true);
        if (yaw.filtered) {
            yaw = pitch = new Projection(h.frame().feet(), t.feet(), 0, true);
        }
        fail -= Integer.signum(fail);
        targetFail -= Integer.signum(targetFail);
        playerFail -= Integer.signum(playerFail);
    }

    private Projection filter(MotionHistory h, Target t, int end, boolean vertical) {
        // The original scheduler samples the two fail clocks without assigning them to the filter.
        boolean split = n.flag("Apply split fail ticks");
        int targetOffset = (split ? targetFail : 0) + (vertical ? 0 : n.integer("Target offset"));
        int playerOffset = (split ? playerFail : 0) + (vertical ? 0 : n.integer("Player offset"));
        int knowledge = h.now() - knowledgeOffset;
        List<Vec3d> players = h.player(snapshot, knowledge, inputOffset, end + playerOffset);
        List<Vec3d> targets = h.target(t, snapshot, end + targetOffset, true);
        boolean filtered = false;
        if (!vertical) {
            double expected = AngleRange.yaw(players.getLast(), t.at(targets.getLast(), false)).mid();
            double actual = AngleRange.yaw(h.frame().eye(), t.box()).mid();
            if (Math.abs(wrap(expected - actual)) > n.number("Filter angle")) {
                for (int i = snapshot; i <= end; i++) {
                    Vec3d predicted = get(players, i - snapshot).subtract(get(targets, i - snapshot));
                    Vec3d observed = h.frame(i + 1).feet().subtract(h.at(t, i + 1).feet());
                    double angle = Math.toDegrees(Math.atan2(predicted.z, predicted.x) - Math.atan2(observed.z, observed.x));
                    if (Math.abs(wrap(angle)) > n.number("Instant filter angle")) {
                        filtered = true;
                        end = Math.min(i + n.integer("Filter time offset"), end);
                    }
                }
            }
            targets = h.target(t, snapshot, end + targetOffset, true);
            players = h.player(snapshot, knowledge, inputOffset, end + playerOffset);
        }
        Vec3d player = players.getFirst(), target = targets.getFirst();
        int accepted = 0;
        for (int i = 0; i < Math.max(players.size(), targets.size()); i++) {
            Vec3d p = get(players, i), q = get(targets, i);
            Vec3d diff = p.subtract(q);
            if ((vertical ? diff.length() : diff.horizontalLength()) < 1) {
                filtered = true;
                break;
            }
            player = p;
            target = q;
            accepted = i;
        }
        if (filtered) return new Projection(player, target, 0, true);
        List<Vec3d> earlierPlayers = vertical ? players : h.player(snapshot, knowledge, inputOffset, end + playerOffset - 1);
        List<Vec3d> earlierTargets = vertical ? targets : h.target(t, snapshot, end + targetOffset - 1, true);
        Vec3d prior = get(earlierPlayers, accepted - 1);
        Box current = t.at(target, false), previous = t.at(get(earlierTargets, accepted - 1), false);
        AngleRange from = vertical ? AngleRange.pitch(prior, previous) : AngleRange.yaw(prior, previous);
        AngleRange to = vertical ? AngleRange.pitch(player, current) : AngleRange.yaw(player, current);
        double speed = (delta(from.low(), to.low()) + delta(from.high(), to.high())) * .5;
        return new Projection(player, target, speed, false);
    }

    static double minDistance(MotionHistory h, Target t, int ticks) {
        int now = h.now();
        List<Vec3d> players = h.player(now, now, 0, now + ticks);
        List<Vec3d> targets = h.target(t, now, now + ticks, true);
        double distance = Double.POSITIVE_INFINITY;
        for (int i = 0; i < Math.max(players.size(), targets.size()); i++) {
            Vec3d feet = get(players, i), eye = feet.add(0, h.frame().eyeHeight(), 0);
            Vec3d point = clamp(eye, t.at(get(targets, i), true));
            distance = Math.min(distance, point.distanceTo(feet));
        }
        return distance;
    }
}
