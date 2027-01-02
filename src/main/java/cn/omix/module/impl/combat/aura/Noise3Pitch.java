package cn.omix.module.impl.combat.aura;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Independent sample-and-hold caches for Future, Future Interval and Noob. */
final class Noise3Pitch {
    private final Noise3Samples samples;
    private int futureDelay, intervalDelay, noobDelay;
    double future, noob;
    AngleRange interval;

    Noise3Pitch(Noise3Samples samples) { this.samples = samples; }

    void reset() { futureDelay = intervalDelay = noobDelay = 0; }

    void update(MotionHistory h, Target t, double pitch, double distance) {
        int now = h.now();
        AimFrame f = h.frame();
        List<Vec3d> players = new ArrayList<>(h.player(now, now + 6));
        List<Vec3d> targets = new ArrayList<>(h.target(t, now, now + players.size(), true));
        players.add(f.feet());
        targets.add(t.feet());
        AngleRange bounds = overlap(f, t, players, targets, pitch);
        if (futureDelay == 0) {
            future = bounds.clamp(pitch);
            futureDelay = samples.integer("Pitch Future Delay");
        } else futureDelay--;
        if (intervalDelay == 0) {
            interval = bounds;
            intervalDelay = samples.integer("Pitch Future interval Delay");
        } else intervalDelay--;
        if (noobDelay == 0) {
            noob = distance < 3.1 && f.controls().ground()
                    ? jumping(f, t, pitch, players.size(), targets) : bounds.clamp(pitch);
            noobDelay = samples.integer("Pitch Noob Delay");
        } else noobDelay--;
    }

    private static AngleRange overlap(AimFrame f, Target t, List<Vec3d> players, List<Vec3d> targets, double pitch) {
        List<AngleRange> bounds = new ArrayList<>();
        for (int i = 0; i < Math.min(players.size(), targets.size()); i++) {
            bounds.add(AngleRange.pitch(players.get(i).add(0, f.eyeHeight(), 0), t.at(targets.get(i), true)));
        }
        return AngleRange.overlap(bounds, pitch);
    }

    private static double jumping(AimFrame f, Target t, double pitch, int ticks, List<Vec3d> targets) {
        Vec3d jump = new Vec3d(f.velocity().x, .25, f.velocity().z);
        MovementSimulation sim = new MovementSimulation(f.terrain(), MotionHistory.PLAYER, f.controls().box(), jump, true);
        List<Vec3d> players = new ArrayList<>();
        for (int i = 0; i <= ticks; i++) players.add(sim.step(f.controls()));
        players.add(f.feet());
        Box floor = t.box().stretch(0, -.11125, 0);
        if (!f.terrain().empty(t.id(), floor)) {
            List<Vec3d> original = new ArrayList<>(players);
            Vec3d boost = new Vec3d(0, .25, 0);
            MovementSimulation other = new MovementSimulation(f.terrain(), t.id(), t.box(), boost, t.ground());
            List<Vec3d> jumping = new ArrayList<>();
            for (int i = 0; i < 5; i++) jumping.add(other.constantHorizontal(boost, t.sneak()));
            jumping.add(t.feet());
            targets.addAll(jumping);
            players.addAll(original);
            players.add(f.feet());
            targets.addAll(jumping);
            players.addAll(original);
            players.add(f.feet());
        }
        AngleRange bounds = overlap(f, t, players, targets, pitch);
        return AngleRange.pitch(f.eye(), t.box().expand(.1f)).clamp(bounds.clamp(pitch));
    }
}
