package cn.omix.module.impl.combat.aura;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** One disposable physics state. No mutation of Minecraft entities while exploring trajectories. */
final class MovementSimulation {
    private final Terrain terrain;
    private final int id;
    private Box box;
    private Vec3d velocity;
    private boolean ground;
    private int jumpCooldown = -1;

    MovementSimulation(Terrain terrain, int id, Box box, Vec3d velocity, boolean ground) {
        this.terrain = terrain;
        this.id = id;
        this.box = box;
        this.velocity = velocity;
        this.ground = ground;
    }

    Vec3d position() { return bottom(box); }

    void drag() {
        float f = friction();
        Vec3d p = position();
        double y = terrain.loaded(p) ? velocity.y - .08 : p.y > 0 ? -.1 : 0;
        velocity = new Vec3d(velocity.x * f, y * .9800000190734863, velocity.z * f);
    }

    Vec3d constantHorizontal(Vec3d motion, boolean sneak) {
        velocity = new Vec3d(motion.x, velocity.y, motion.z);
        return step(null, sneak);
    }

    Vec3d step(Controls input) { return step(input, input.sneak()); }

    private float friction() { return ground ? terrain.friction(position()) * .91f : .91f; }

    private Vec3d step(Controls input, boolean sneak) {
        double x = threshold(velocity.x), y = threshold(velocity.y), z = threshold(velocity.z);
        float friction = friction();
        if (input != null) {
            float radians = input.yaw() * (float) Math.PI / 180;
            float sin = MathHelper.sin(radians), cos = MathHelper.cos(radians);
            if (jumpCooldown < 0) jumpCooldown = input.jumpCooldown();
            if (jumpCooldown > 0) jumpCooldown--;
            if (!input.jump()) jumpCooldown = 0;
            if (input.jump() && ground && jumpCooldown == 0) {
                jumpCooldown = 10;
                y = input.jumpHeight();
                if (input.sprint()) {
                    x -= sin * .2f;
                    z += cos * .2f;
                }
            }
            float multiplier = (input.usingItem() ? .2f : 1) * .98f;
            float side = input.sideways() * multiplier, forward = input.forward() * multiplier;
            float lengthSq = side * side + forward * forward;
            if (lengthSq >= .0001f) {
                float speed = ground ? input.speed() * (.16277136f / (friction * friction * friction))
                        : input.sprint() ? .026f : .02f;
                float scale = speed / Math.max(1, MathHelper.sqrt(lengthSq));
                side *= scale;
                forward *= scale;
                x += side * cos - forward * sin;
                z += forward * cos + side * sin;
            }
        }
        if (!(Math.abs(x) <= 100 && Math.abs(y) <= 100 && Math.abs(z) <= 100)) return position();
        if (ground && sneak) {
            while (x != 0 && terrain.empty(id, box.offset(x, -1, 0))) x = backOff(x);
            while (z != 0 && terrain.empty(id, box.offset(0, -1, z))) z = backOff(z);
            while (x != 0 && z != 0 && terrain.empty(id, box.offset(x, -1, z))) {
                x = backOff(x);
                z = backOff(z);
            }
        }
        Vec3d requested = new Vec3d(x, y, z);
        Vec3d move = terrain.collide(id, box, requested);
        if ((ground || y < 0 && y != move.y) && (x != move.x || z != move.z)) {
            // Compare a combined step with a vertical clearance check over the swept box.
            Vec3d step = terrain.collide(id, box, new Vec3d(x, .6f, z));
            Vec3d up = terrain.collide(id, box.stretch(x, 0, z), new Vec3d(0, .6f, 0));
            Vec3d raised = up.add(terrain.collide(id, box.offset(up), new Vec3d(x, 0, z)));
            if (raised.horizontalLengthSquared() > step.horizontalLengthSquared()) step = raised;
            if (step.horizontalLengthSquared() > move.horizontalLengthSquared()) {
                move = step.add(terrain.collide(id, box.offset(step), new Vec3d(0, -step.y, 0)));
            }
        }
        box = box.offset(move);
        Vec3d feet = position();
        ground = y != move.y && y < 0;
        if (y != move.y) y = !sneak && y < 0 && terrain.slime(feet) ? -y : 0;
        y = terrain.loaded(feet) ? y - .08 : feet.y > 0 ? -.1 : 0;
        velocity = new Vec3d(x == move.x ? x * friction : 0, y * .9800000190734863, z == move.z ? z * friction : 0);
        return feet;
    }

    private static double backOff(double v) { return Math.abs(v) <= .05 ? 0 : v - Math.copySign(.05, v); }
    private static double threshold(double v) { return Math.abs(v) < .003 ? 0 : v; }
}
