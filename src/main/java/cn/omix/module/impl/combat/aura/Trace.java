package cn.omix.module.impl.combat.aura;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** Candidate rays share their broad-phase entity query. Stop at the first collidable entity or block. */
final class Trace {
    record Body(int id, Box box, boolean living) {}
    private final AimFrame frame;
    private final Target target;
    private final List<Body> nearby;

    Trace(AimFrame frame, Target target) {
        this(frame, target, 0);
    }

    Trace(AimFrame frame, Target target, double border) {
        this.frame = frame;
        this.target = target;
        List<Body> bodies = frame.terrain().bodies(frame, Math.max(border == 0 ? 6 : 7, frame.reach()));
        nearby = border == 0 ? bodies : bodies.stream()
                .map(b -> new Body(b.id, b.box.expand(border), b.living)).toList();
    }

    boolean living(Angle a, double range) {
        Body body = hit(a, range);
        return body != null && body.living;
    }

    boolean selected(Angle a, double range) {
        Body body = hit(a, range);
        return body != null && body.id == target.id();
    }

    Body hit(Angle a, double range) {
        Vec3d origin = frame.eye();
        Vec3d end = origin.add(a.vector().multiply(range));
        double closest = range * range + 1e-7;
        Body result = null;
        Vec3d point = null;
        for (Body body : nearby) {
            if (body.box.contains(origin)) return body;
            Vec3d contact = body.box.raycast(origin, end).orElse(null);
            if (contact == null) continue;
            double distance = origin.squaredDistanceTo(contact);
            if (distance < closest) {
                result = body;
                closest = distance;
                point = contact;
            }
        }
        if (result == null || !frame.clear(target, origin, point, false)) return null;
        // Long-distance checks in ReducedRotate also need intervening entities beyond the broad phase.
        if (range > 7 && !frame.clear(target, origin, point, true)) return null;
        return result;
    }

    /** Compare the two possible player positions after sprint slowdown, without performing an attack. */
    static boolean reduceSprint(AimFrame f, Target t, double yaw) {
        Controls c = f.controls();
        if (!c.sprint() && !c.knockback()) return true;
        Vec3d with = predict(f, yaw, true), without = predict(f, yaw, false);
        Vec3d tracked = t.tracked().subtract(t.feet());
        double motion = t.motion().length();
        double steps = motion > 1e-4 ? Math.clamp(Math.rint(tracked.length() / motion), 1, 3) : 3;
        Vec3d next = t.feet().add(tracked.multiply(1 / steps));
        Box player = playerBox(next, .1f);
        return with.distanceTo(clamp(with, player)) >= without.distanceTo(clamp(without, player));
    }

    private static Vec3d predict(AimFrame f, double yaw, boolean attack) {
        Controls c = f.controls();
        Vec3d motion = attack ? f.velocity().multiply(.6, 1, .6) : f.velocity();
        MovementSimulation sim = new MovementSimulation(f.terrain(), MotionHistory.PLAYER, c.box(), motion, c.ground());
        Controls input = new Controls(c.box(), (float) yaw, c.sideways(), c.forward(), c.speed(), c.jumpHeight(),
                c.ground(), !attack && c.sprint(), c.jump(), c.sneak(), c.usingItem(), c.knockback(), c.frames(), c.age(), c.hurtTime(), c.jumpCooldown());
        return sim.step(input).add(0, f.eyeHeight(), 0);
    }
}
