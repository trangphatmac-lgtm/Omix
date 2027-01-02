package cn.omix.module.impl.combat.aura;

import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** A single observation stream shared by every solver branch, including branches gated off this tick. */
final class MotionHistory {
    static final int PLAYER = Integer.MIN_VALUE;
    private static final int CAPACITY = 23;
    private final List<AimFrame> frames = new ArrayList<>(CAPACITY);
    private final Map<Prediction, List<Vec3d>> cache = new HashMap<>();
    private final Map<Measurement, Vec3d> filtered = new HashMap<>();
    record Debug(Target target, Vec3d from, Vec3d to, Vec3d playerFrom, Vec3d playerTo) {}
    final List<Debug> debug = new ArrayList<>();
    private int now;

    private record Prediction(int id, int base, int knowledge, int offset, int end, boolean noise3) {}
    private record Measurement(int id, int base) {}

    void push(AimFrame frame) {
        int age = frame.controls().age();
        if (age >= 0 && !frames.isEmpty() && now + 1 != age) clear();
        now = age >= 0 ? age : frames.isEmpty() ? 0 : now + 1;
        if (frames.size() == CAPACITY) frames.removeFirst();
        frames.add(frame);
        cache.clear();
        filtered.clear();
        debug.clear();
    }

    void clear() {
        frames.clear();
        cache.clear();
        filtered.clear();
        debug.clear();
    }

    int now() { return now; }
    int oldest() { return now - frames.size() + 1; }
    AimFrame frame() { return frames.getLast(); }
    AimFrame frame(int tick) { return frames.get(Math.clamp(tick - oldest(), 0, frames.size() - 1)); }
    Angle previous() { return frames.size() > 1 ? frame(now - 1).start() : frame().previous(); }

    private Target find(Target t, int tick) {
        AimFrame snapshot = frame(tick);
        if (!snapshot.observations().isEmpty()) return snapshot.observations().get(t.id());
        for (Target candidate : snapshot.targets()) if (candidate.id() == t.id()) return candidate;
        return null;
    }

    Target at(Target t, int tick) {
        for (int i = Math.max(tick, oldest()); i < now; i++) {
            Target match = find(t, i);
            if (match != null) return match;
        }
        return t;
    }

    static Vec3d get(List<Vec3d> path, int i) { return path.get(Math.clamp(i, 0, path.size() - 1)); }

    List<Vec3d> player(int base, int end) {
        return player(base, now, 1, end);
    }

    List<Vec3d> player(int base, int knowledge, int offset, int end) {
        Prediction key = new Prediction(PLAYER, Math.min(now, base), knowledge, offset, end, false);
        return cache.computeIfAbsent(key, this::simulatePlayer);
    }

    private List<Vec3d> simulatePlayer(Prediction key) {
        if (key.end <= key.base || key.end < oldest()) return List.of(frame(key.end).feet());
        if (key.base < oldest()) return List.of(frame().feet());
        AimFrame start = frame(key.base);
        Controls c = start.controls();
        MovementSimulation sim = new MovementSimulation(frame().terrain(), PLAYER, c.box(), start.velocity(), c.ground());
        List<Vec3d> path = new ArrayList<>(key.end - key.base);
        int first = Math.max(oldest(), key.base - key.offset + 1);
        int last = Math.min(now, key.knowledge - key.offset + 1);
        for (int i = 0; i < key.end - key.base; i++) {
            Controls controls = first > last ? c : frame(Math.min(first + i, last)).controls();
            path.add(sim.step(controls));
        }
        return path;
    }

    List<Vec3d> target(Target target, int base, int end, boolean kalman) {
        Prediction key = new Prediction(target.id(), Math.min(now, base), 0, 0, end, kalman);
        return cache.computeIfAbsent(key, p -> simulateTarget(target, p));
    }

    private List<Vec3d> simulateTarget(Target t, Prediction key) {
        if (key.end <= key.base || key.end < oldest()) return List.of(at(t, key.end).feet());
        Target seed = at(t, key.base);
        Vec3d v = key.noise3 ? filtered.computeIfAbsent(new Measurement(t.id(), key.base), m -> {
            List<Vec3d> positions = new ArrayList<>(CAPACITY);
            for (int i = oldest(); i <= m.base; i++) {
                Target sample = find(t, i);
                if (sample == null) positions.clear();
                else positions.add(sample.feet());
            }
            return HybridKalman.velocity(positions, seed.motion());
        }) : seed.motion();
        MovementSimulation sim = new MovementSimulation(frame().terrain(), seed.id(), seed.box(), v, seed.ground());
        List<Vec3d> path = new ArrayList<>(key.end - key.base);
        for (int i = key.base; i < key.end; i++) path.add(sim.constantHorizontal(v, seed.sneak()));
        return path;
    }

    Vec3d playerAt(int base, int end) { return player(base, end).getLast(); }
    Vec3d targetAt(Target t, int base, int end) { return target(t, base, end, false).getLast(); }

    Vec3d response(Target t, int ticks) {
        if (t == null) return playerAt(now - ticks, now + 1);
        int base = frames.size() == CAPACITY && find(t, oldest()) != null ? now - ticks : now;
        return targetAt(t, base, base + ticks);
    }

    /** The server trajectory uses the last three tracked positions to infer forward/strafe input. */
    private List<Vec3d> server(Target t, int steps) {
        ServerPositions positions = t.server();
        Target prior = at(t, now - 1);
        Vec3d pos = t.tracked();
        Vec3d prev = positions != null ? positions.prior() : at(t, now - 2).feet();
        Vec3d old = positions != null ? positions.older() : at(t, now - 4).feet();
        Vec3d v = positions == null && now - oldest() < 2 ? t.motion() : pos.subtract(prev).multiply(.5);
        Vec3d lastV = positions == null && now - oldest() < 4 ? prior.motion() : prev.subtract(old).multiply(.5);
        lastV = new Vec3d(Math.clamp(lastV.x, -10, 10), Math.clamp(lastV.y, -10, 10), Math.clamp(lastV.z, -10, 10));
        float speed = frame().controls().speed() * (frame().controls().sprint() ? 1 : 1.3f);
        double best = 1000;
        int forward = 0, side = 0;
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) {
                MovementSimulation sim = new MovementSimulation(frame().terrain(), t.id(), t.at(prev, false), lastV, t.ground());
                Controls c = movement(prior, i, j, t.speed());
                sim.step(c);
                double error = sim.step(c).squaredDistanceTo(pos);
                if (i == 0 && j == 0 && error < .01) error = 0;
                if (error < best || error == 0 && i == 0 && j == 0) {
                    best = error;
                    forward = i;
                    side = j;
                }
            }
        }
        MovementSimulation sim = new MovementSimulation(frame().terrain(), t.id(), t.at(pos, false), v, t.ground());
        sim.drag();
        Controls c = movement(t, forward, side, speed);
        List<Vec3d> path = new ArrayList<>(steps);
        for (int i = 0; i < steps; i++) path.add(sim.step(c));
        return path;
    }

    private static Controls movement(Target t, int forward, int side, float speed) {
        return new Controls(t.box(), t.headYaw(), side, forward, speed, 0, t.ground(), false, false, t.sneak(), t.usingItem(), false, 1, t.livingTime(), t.hurtTime(), 0);
    }

    AngleRange overlap(Target t, double pitch) {
        return AngleRange.overlap(pitchWindows(t, 6, false, 0), pitch);
    }

    /** predictPlayerTrajectory(n) simulates indices 0 through n. The present position is appended last. */
    List<AngleRange> pitchWindows(Target t, int steps, boolean playerShape, double margin) {
        List<Vec3d> player = player(now, now + steps);
        List<Vec3d> target = cache.computeIfAbsent(new Prediction(t.id(), now, -1, 0, now + steps, false), p -> server(t, steps));
        List<AngleRange> bounds = new ArrayList<>(steps + 1);
        for (int i = 0; i < player.size(); i++) {
            Vec3d eye = player.get(i).add(0, frame().eyeHeight(), 0);
            Vec3d feet = target.get(i);
            bounds.add(AngleRange.pitch(eye, playerShape ? playerBox(feet, margin) : t.at(feet, false)));
        }
        bounds.add(AngleRange.pitch(frame().eye(), playerShape ? playerBox(t.feet(), margin) : t.box()));
        return bounds;
    }
}
