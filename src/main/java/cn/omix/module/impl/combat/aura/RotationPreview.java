package cn.omix.module.impl.combat.aura;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Runs a draft against synthetic hitboxes. No live entities, input events or rotation requests. */
public final class RotationPreview {
    public record Sample(double goalYaw, double goalPitch, double yaw, double pitch, int target) {}

    private static final Vec3d EYE = new Vec3d(0, 1.62, 0);
    private final RotationProgram program;
    private final Set<Integer> running = new HashSet<>();
    private final boolean pair;
    private Angle camera = new Angle(0, 0), start = camera;
    private int previous, tick;

    public RotationPreview(RotationGraph draft, boolean pair) {
        program = new RotationProgram(draft.copy());
        this.pair = pair;
    }

    public boolean running(int id) { return running.contains(id); }

    public Sample step() {
        List<Target> targets = pair ? List.of(target(1), target(2)) : List.of(target(1));
        AimFrame frame = new AimFrame(targets, previous, EYE, Vec3d.ZERO, start, camera, 3,
                Math.min(1, tick % 20 / 13d), .15, (t, p, entities) -> true);
        var result = program.run(frame);
        Angle goal = program.trace(running);
        tick++;
        if (result == null) {
            previous = 0;
            start = camera;
            return null;
        }
        previous = result.entityId();
        start = switch (result.axes()) {
            case YAW_ONLY -> new Angle(result.angle().yaw(), camera.pitch());
            case PITCH_ONLY -> new Angle(camera.yaw(), result.angle().pitch());
            case BOTH -> result.angle();
        };
        if (!result.silent()) camera = start;
        return new Sample(wrap(goal.yaw()), goal.pitch(), wrap(start.yaw()), start.pitch(), previous);
    }

    private Target target(int id) {
        Vec3d p = position(id, tick);
        Box box = new Box(p.x - .3, p.y, p.z - .3, p.x + .3, p.y + 1.8, p.z + .3);
        return new Target(id, box, p.add(0, 1.62, 0), p.subtract(position(id, tick - 1)),
                id == 1 ? 20 : 7, 0, 200 * id + tick, id == 1 ? 4 : 12, Math.max(0, 10 - tick % 20));
    }

    private Vec3d position(int id, int step) {
        double phase = step * Math.PI / 36;
        double y = -.55 + .4 * Math.sin(phase * 2);
        if (!pair) return new Vec3d(1.9 * Math.cos(phase), y, 2.5 + .25 * Math.sin(phase));
        int side = id == 1 ? -1 : 1;
        return new Vec3d(side * 1.2 + .38 * Math.sin(phase), y, 2.55 + side * .65 * Math.cos(phase));
    }
}
