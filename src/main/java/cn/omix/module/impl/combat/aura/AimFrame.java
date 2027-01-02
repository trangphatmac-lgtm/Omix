package cn.omix.module.impl.combat.aura;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Snapshot of one Aura update. All branches start from the same applied angles. */
record AimFrame(List<Target> targets, int previousId, Vec3d eye, Vec3d velocity, Angle start, Angle camera,
                double reach, double charge, double gcd, Visibility visibility, Controls controls, Terrain terrain,
                Angle previous, Map<Integer, Target> observations) {
    AimFrame(List<Target> targets, int previousId, Vec3d eye, Vec3d velocity, Angle start, Angle camera,
             double reach, double charge, double gcd, Visibility visibility) {
        this(targets, previousId, eye, velocity, start, camera, reach, charge, gcd, visibility,
                Controls.preview(eye, camera), Terrain.FLAT, start, Map.of());
    }

    record Controls(Box box, float yaw, float sideways, float forward, float speed, double jumpHeight,
                    boolean ground, boolean sprint, boolean jump, boolean sneak, boolean usingItem, boolean knockback,
                    int frames, int age, int hurtTime, int jumpCooldown) {
        static Controls preview(Vec3d eye, Angle camera) {
            Vec3d p = eye.subtract(0, 1.62, 0);
            return new Controls(new Box(p.x - .3, p.y, p.z - .3, p.x + .3, p.y + 1.8, p.z + .3),
                    (float) camera.yaw, 0, 0, .1f, .42, true, false, false, false, false, false, 3, -1, 0, 0);
        }
    }

    /** Queries on the live world are isolated from the editor's synthetic, flat ground. */
    interface Terrain {
        Terrain FLAT = new Terrain() {};
        default Vec3d collide(int id, Box box, Vec3d move) {
            if (move.y < 0 && box.minY + move.y < 0) return new Vec3d(move.x, -Math.max(0, box.minY), move.z);
            return move;
        }
        default boolean clear(Vec3d eye, Vec3d end, Target t, boolean entities, Visibility fallback) {
            return fallback.test(t, end, entities);
        }
        default List<Trace.Body> bodies(AimFrame frame, double range) {
            return frame.targets.stream().map(t -> new Trace.Body(t.id, t.box.expand(.1f), true)).toList();
        }
        default boolean lookingAtEntity(AimFrame frame) {
            return frame.targets.stream().anyMatch(t -> frame.hits(t, frame.start));
        }
        default boolean empty(int id, Box box) { return box.minY >= 0; }
        default boolean slime(Vec3d feet) { return false; }
        default boolean loaded(Vec3d feet) { return true; }
        default float friction(Vec3d feet) { return .6f; }
    }

    interface Visibility {
        boolean test(Target target, Vec3d point, boolean checkEntities);
    }

    record ServerPositions(Vec3d current, Vec3d prior, Vec3d older) {
        ServerPositions append(Vec3d p) { return new ServerPositions(p, current, prior); }
    }

    record Target(int id, Box box, Vec3d head, Vec3d motion, double health, double absorption,
                  int livingTime, double armor, int hurtTime, boolean ground, boolean sneak,
                  ServerPositions server, float headYaw, boolean usingItem, float speed) {
        Target(int id, Box box, Vec3d head, Vec3d motion, double health, double absorption,
               int livingTime, double armor, int hurtTime) {
            this(id, box, head, motion, health, absorption, livingTime, armor, hurtTime, box.minY <= 0, false,
                    null, 0, false, .1f);
        }

        Vec3d feet() { return bottom(box); }
        Vec3d tracked() { return server == null ? feet() : server.current; }
        Box at(Vec3d pos, boolean expand) {
            Box moved = box.offset(pos.subtract(feet()));
            return expand ? moved.expand(.1f) : moved;
        }
    }

    Vec3d feet() { return bottom(controls.box); }
    double eyeHeight() { return eye.y - controls.box.minY; }

    record Angle(double yaw, double pitch) {
        Angle {
            pitch = Math.clamp(pitch, -90, 90);
        }

        double dy(Angle goal) { return wrap(goal.yaw - yaw); }
        double dp(Angle goal) { return goal.pitch - pitch; }
        double distance(Angle goal) { return Math.hypot(dy(goal), dp(goal)); }
        Angle add(double y, double p) { return new Angle(yaw + y, pitch + p); }
        Angle blend(Angle goal, double y, double p) { return add(dy(goal) * y, dp(goal) * p); }
        Angle limit(Angle goal, double y, double p) {
            return add(Math.clamp(dy(goal), -y, y), Math.clamp(dp(goal), -p, p));
        }
        Vec3d vector() { return Vec3d.fromPolar((float) pitch, (float) yaw); }
        boolean finite() { return Double.isFinite(yaw) && Double.isFinite(pitch); }
        float[] array() { return new float[]{(float) yaw, (float) pitch}; }
    }

    /** A rotation always travels with the entity and the original aim point it belongs to. */
    record Aim(Target target, Vec3d point, Angle goal, Angle angle, double yawLimit, double pitchLimit) {
        Aim selected(AimFrame f, Angle pointAngle, Angle result) {
            Vec3d end = f.eye.add(pointAngle.vector().multiply(f.eye.distanceTo(target.box.getCenter()) + 3));
            Vec3d selected = target.box.raycast(f.eye, end).orElseGet(() ->
                    f.eye.add(pointAngle.vector().multiply(f.eye.distanceTo(point))));
            return new Aim(target, selected, pointAngle, result, yawLimit, pitchLimit);
        }
        Aim with(Angle next) { return new Aim(target, point, goal, next, yawLimit, pitchLimit); }
        Aim step(Angle next, double yaw, double pitch) { return new Aim(target, point, goal, next, yaw, pitch); }
        Aim raw() { return new Aim(target, point, goal, goal, -1, -1); }
    }

    Aim at(Target target, Vec3d point) {
        Angle angle = look(point);
        return new Aim(target, point, angle, angle, -1, -1);
    }

    Angle look(Vec3d point) {
        Vec3d delta = point.subtract(eye);
        double horizontal = delta.horizontalLength();
        double yaw = horizontal < 1e-7 ? start.yaw : Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90;
        double pitch = delta.lengthSquared() < 1e-12 ? start.pitch : -Math.toDegrees(Math.atan2(delta.y, horizontal));
        return new Angle(start.yaw + wrap(yaw - start.yaw), pitch);
    }

    double distance(Target t) { return eye.distanceTo(clamp(eye, t.box)); }
    double fov(Target t) { return camera.distance(look(t.box.getCenter())); }
    boolean hits(Target t, Angle a) { return hits(t, a, reach); }
    boolean hits(Target t, Angle a, double range) {
        return t.box.contains(eye) || t.box.raycast(eye, eye.add(a.vector().multiply(range))).isPresent();
    }

    Vec3d ray(Box box, Vec3d origin, Angle angle, double range) {
        if (box.contains(origin)) return origin;
        return box.raycast(origin, origin.add(angle.vector().multiply(range))).orElse(null);
    }

    boolean clear(Target target, Vec3d origin, Vec3d end, boolean entities) {
        return end != null && terrain.clear(origin, end, target, entities, visibility);
    }

    Angle quantize(Angle a, boolean truncate) {
        double y = start.dy(a) / gcd, p = start.dp(a) / gcd;
        return start.add((truncate ? (int) y : Math.round(y)) * gcd, (truncate ? (int) p : Math.round(p)) * gcd);
    }

    /** Interval covered by the most predicted boxes, preferring a pitch near the current crosshair. */
    Parameter.Range futurePitch(Target target, int ticks) {
        double[] endpoints = new double[(ticks + 1) * 2];
        Vec3d relative = target.motion.subtract(velocity);
        for (int i = 0; i <= ticks; i++) {
            Box b = target.box.offset(relative.multiply(i));
            Vec3d near = clamp(eye, b);
            endpoints[i * 2] = look(new Vec3d(near.x, b.maxY, near.z)).pitch;
            endpoints[i * 2 + 1] = look(new Vec3d(near.x, b.minY, near.z)).pitch;
        }
        int most = -1;
        double low = start.pitch, high = low;
        for (double candidate : endpoints) {
            int count = 0;
            double bottom = -90, top = 90;
            for (int i = 0; i < endpoints.length; i += 2) {
                if (candidate >= endpoints[i] && candidate <= endpoints[i + 1]) {
                    bottom = Math.max(bottom, endpoints[i]);
                    top = Math.min(top, endpoints[i + 1]);
                    count++;
                }
            }
            if (count > most || count == most && Math.abs(start.pitch - Math.clamp(start.pitch, bottom, top))
                    < Math.abs(start.pitch - Math.clamp(start.pitch, low, high))) {
                most = count;
                low = bottom;
                high = top;
            }
        }
        return new Parameter.Range(low, high);
    }

    static Box playerBox(Vec3d feet, double margin) {
        return new Box(feet.x - .3f, feet.y, feet.z - .3f,
                feet.x + .3f, feet.y + 1.8f, feet.z + .3f).expand(margin);
    }

    static Vec3d bottom(Box box) { return inside(box, .5, 0, .5); }

    static Vec3d clamp(Vec3d point, Box b) {
        return new Vec3d(Math.clamp(point.x, b.minX, b.maxX), Math.clamp(point.y, b.minY, b.maxY),
                Math.clamp(point.z, b.minZ, b.maxZ));
    }

    static Vec3d inside(Box box, double x, double y, double z) {
        return new Vec3d(box.minX + box.getLengthX() * x, box.minY + box.getLengthY() * y, box.minZ + box.getLengthZ() * z);
    }

    static double wrap(double angle) {
        angle %= 360;
        return angle >= 180 ? angle - 360 : angle < -180 ? angle + 360 : angle;
    }

    static double lerp(double a, double b, double t) { return a + (b - a) * t; }
    static double random() { return ThreadLocalRandom.current().nextDouble(); }
    static double jitter(double strength) { return (random() * 2 - 1) * strength; }
    static double interpolate(Parameter.Range r, double t) { return lerp(r.low(), r.high(), t); }
    static int exclusiveTicks(Parameter.Range r) {
        int min = (int) Math.round(r.low()), max = (int) Math.round(r.high());
        return max > min ? ThreadLocalRandom.current().nextInt(min, max) : min;
    }
    static double sample(Parameter.Range r) { return lerp(r.low(), r.high(), random()); }
    static int ticks(Parameter.Range r) { return ThreadLocalRandom.current().nextInt((int) Math.round(r.low()), (int) Math.round(r.high()) + 1); }
    static boolean chance(double percent) { return random() * 100 < percent; }
    static double smooth(double x) { return x * x * (3 - 2 * x); }

    static double distance2d(double y, double p, double y2, double p2) {
        float dy = (float) y - (float) y2, dp = (float) p - (float) p2;
        return Math.sqrt(dy * dy + dp * dp);
    }

    static double interiorAngle(double a, double b, double c) {
        if (a < .25 || b < .25 || c < .25) return 0;
        double result = Math.toDegrees(Math.acos((a * a + b * b - c * c) / (2 * a * b)));
        return Double.isFinite(result) ? result : 0;
    }

}
