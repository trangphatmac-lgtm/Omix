package cn.omix.module.impl.world.scaffoldx;

import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.util.IMinecraft;
import cn.omix.util.player.MovementUtil;
import net.minecraft.entity.EntityPose;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/** Tracks the supporting surface and the line through recent placements. */
final class BridgePath implements IMinecraft {
    private final ScaffoldX settings;
    private final Deque<BlockPos> history = new ArrayDeque<>(4);
    private final Deque<Vec3d> samples = new ArrayDeque<>(4);
    private BlockPos support;
    private Vec3d origin;
    private Vec3d direction;
    private float snappedYaw = Float.NaN;
    float yaw;
    boolean moving;

    BridgePath(ScaffoldX settings) {
        this.settings = settings;
    }

    void update(float forward, float strafe) {
        moving = forward != 0 || strafe != 0;
        yaw = (float) Math.toDegrees(MovementUtil.getDirection(mc.player.getYaw(), forward, strafe));
        origin = direction = null;
        if (!settings.prediction.getValue()) samples.clear();
        if (!moving) return;
        if (Float.isNaN(snappedYaw) || Math.abs(MathHelper.wrapDegrees(yaw - snappedYaw)) > 30) {
            snappedYaw = (float) Math.rint(yaw / 45) * 45;
        }
        support = findSupport();
        if (support == null) return;
        direction = Vec3d.fromPolar(0, snappedYaw);
        origin = mc.player.getEntityPos();
        if (history.size() < 2) return;
        var previous = history.descendingIterator();
        Vec3d end = Vec3d.ofBottomCenter(previous.next());
        Vec3d start = Vec3d.ofBottomCenter(previous.next());
        Vec3d line = end.subtract(start).normalize();
        if (line.dotProduct(direction) >= .5) {
            Vec3d middle = start.lerp(end, .5);
            origin = middle.add(line.multiply(origin.subtract(middle).dotProduct(line))).withAxis(
                    net.minecraft.util.math.Direction.Axis.Y, mc.player.getY());
        }
    }

    BlockPos last() { return history.peekLast(); }
    Vec3d direction() { return direction; }

    Vec3d project(Vec3d point) {
        return direction == null ? point : origin.add(direction.multiply(point.subtract(origin).dotProduct(direction)));
    }

    double distanceTo(Box box) {
        if (direction == null || settings.godBridge() || settings.technique.is("Breezily")) {
            return box.squaredMagnitude(mc.player.getEntityPos());
        }
        // Distance from a horizontal infinite line to the block's footprint, plus its height difference.
        double cross = Math.abs(box.getCenter().subtract(origin).dotProduct(new Vec3d(-direction.z, 0, direction.x)));
        double halfWidth = (Math.abs(direction.z) * box.getLengthX() + Math.abs(direction.x) * box.getLengthZ()) * .5;
        double horizontal = Math.max(0, cross - halfWidth);
        double vertical = MathHelper.clamp(origin.y, box.minY, box.maxY) - origin.y;
        return horizontal * horizontal + vertical * vertical;
    }

    private record Surface(BlockPos pos, double height, double area, double distance) {
        boolean comparableTo(Surface best) {
            return height <= best.height + .001 && area + .02 >= best.area;
        }

        boolean betterThan(Surface other) {
            if (Math.abs(height - other.height) > .001) return height < other.height;
            if (Math.abs(area - other.area) > .02) return area > other.area;
            return distance < other.distance;
        }
    }

    private BlockPos findSupport() {
        Box feet = mc.player.getBoundingBox();
        Surface best = null, recent = null, previous = null;
        for (BlockPos pos : BlockPos.iterate(BlockPos.ofFloored(feet.minX - .001, feet.minY - 1, feet.minZ - .001),
                BlockPos.ofFloored(feet.maxX + .001, feet.minY - 1, feet.maxZ + .001))) {
            double area = 0, height = Double.POSITIVE_INFINITY;
            for (Box shape : mc.world.getBlockState(pos).getCollisionShape(mc.world, pos).getBoundingBoxes()) {
                Box box = shape.offset(pos);
                double x = Math.min(feet.maxX, box.maxX) - Math.max(feet.minX, box.minX);
                double z = Math.min(feet.maxZ, box.maxZ) - Math.max(feet.minZ, box.minZ);
                if (x <= 0 || z <= 0) continue;
                double delta = Math.abs(feet.minY - box.maxY);
                if (delta + .001 < height) {
                    height = delta;
                    area = x * z;
                } else if (Math.abs(delta - height) <= .001) area += x * z;
            }
            if (area <= 0) continue;
            double distance = pos.toCenterPos().subtract(mc.player.getEntityPos()).horizontalLengthSquared();
            Surface candidate = new Surface(pos.toImmutable(), height, area, distance);
            if (best == null || candidate.betterThan(best)) best = candidate;
            if (pos.equals(last())) recent = candidate;
            if (pos.equals(support)) previous = candidate;
        }
        if (best == null) return null;
        if (recent != null && recent.comparableTo(best)) return recent.pos;
        return previous != null && previous.comparableTo(best) ? previous.pos : best.pos;
    }

    Vec3d predicted() {
        Vec3d player = mc.player.getEntityPos();
        if (!settings.prediction.getValue() || direction == null || nearEdge(settings.cutoff.getValue())) return player;
        Vec3d edge = sampleEdge();
        if (edge == null) return player;
        Vec3d bootstrap = edge.subtract(edge.subtract(player).normalize().multiply(settings.backoff.getValue()));
        if (samples.isEmpty()) {
            return bootstrap.add(player.x - support.getX() - .5, 0, player.z - support.getZ() - .5);
        }
        Vec3d mean = Vec3d.ZERO;
        for (Vec3d sample : samples) mean = mean.add(sample);
        mean = mean.multiply(1.0 / samples.size()).rotateY(-angle());
        int warmup = settings.warmup.getValue().intValue();
        return bootstrap.lerp(edge.add(mean), warmup == 0 ? 1 : Math.min(1, (double) samples.size() / warmup));
    }

    private float angle() { return (float) Math.atan2(direction.z, direction.x); }

    Vec3d sampleEdge() {
        if (direction == null || !settings.prediction.getValue()) return null;
        Vec3d start = project(mc.player.getEntityPos());
        double distance = edgeDistance(start, direction, 3);
        return distance > 3 ? null : start.add(direction.multiply(distance));
    }

    void placed(BlockPos pos, Vec3d edge, boolean extraStep) {
        if (!extraStep && !pos.equals(last())) {
            if (history.size() == 4) history.removeFirst();
            history.addLast(pos);
        }
        if (edge != null && direction != null) {
            if (samples.size() == 4) samples.removeFirst();
            samples.addLast(mc.player.getEntityPos().subtract(edge).rotateY(angle()));
        }
    }

    // Omix requests a rotation before travel and interacts after the movement packet.
    // Advance the airborne eye by one tick without moving the intended block up a level.
    Vec3d interactionEye(Vec3d feet, boolean sneak) {
        if (!mc.player.isOnGround()) feet = feet.add(nextMotion()).add(0, mc.player.getVelocity().y, 0);
        return feet.add(0, mc.player.getEyeHeight(sneak ? EntityPose.CROUCHING : mc.player.getPose()), 0);
    }

    Vec3d nextMotion() {
        Vec3d velocity = mc.player.getVelocity().multiply(1, 0, 1);
        if (!moving) return velocity;
        double acceleration = mc.player.isOnGround() ? mc.player.getMovementSpeed() : mc.player.isSprinting() ? .026 : .02;
        return velocity.add(Vec3d.fromPolar(0, yaw).multiply(acceleration));
    }

    boolean nearEdge(double distance) {
        Vec3d motion = nextMotion();
        Vec3d along = motion.horizontalLengthSquared() > 9e-6 ? motion.normalize() : Vec3d.fromPolar(0, yaw);
        Vec3d feet = mc.player.getEntityPos();
        if (distance > 0 && edgeDistance(feet, along, distance) <= distance) return true;
        return unsupported(feet) || unsupported(feet.add(motion.multiply(1.55)));
    }

    static boolean unsupported(Vec3d feet) {
        double width = mc.player.getWidth() * .5 - .05;
        double depth = mc.player.getStepHeight() - mc.player.fallDistance;
        return depth <= 0 || !mc.world.getBlockCollisions(mc.player, new Box(feet.x - width, feet.y - depth,
                feet.z - width, feet.x + width, feet.y + .001, feet.z + width)).iterator().hasNext();
    }

    private record Interval(double enter, double exit) {}

    // Project the collision boxes expanded by the player's footprint onto the path.
    // The first gap in their union is the distance at which both feet leave the bridge.
    private static double edgeDistance(Vec3d start, Vec3d along, double limit) {
        double width = mc.player.getWidth() * .5;
        Box sweep = new Box(start, start.add(along.multiply(limit))).expand(width, 0, width);
        List<Interval> intervals = new ArrayList<>();
        for (BlockPos pos : BlockPos.iterate(BlockPos.ofFloored(sweep.minX, start.y - .6, sweep.minZ),
                BlockPos.ofFloored(sweep.maxX, start.y - .1, sweep.maxZ))) {
            for (Box local : mc.world.getBlockState(pos).getCollisionShape(mc.world, pos).getBoundingBoxes()) {
                Box box = local.offset(pos).expand(width, 0, width);
                if (box.maxY < start.y - .65 || box.minY > start.y) continue;
                double x = Math.abs(along.x) < 1e-7 ? 0 : along.x;
                double z = Math.abs(along.z) < 1e-7 ? 0 : along.z;
                if (x == 0 && (start.x <= box.minX || start.x >= box.maxX)
                        || z == 0 && (start.z <= box.minZ || start.z >= box.maxZ)) continue;
                double x1 = (box.minX - start.x) / x, x2 = (box.maxX - start.x) / x;
                double z1 = (box.minZ - start.z) / z, z2 = (box.maxZ - start.z) / z;
                double enter = Math.max(Math.min(x1, x2), Math.min(z1, z2));
                double exit = Math.min(Math.max(x1, x2), Math.max(z1, z2));
                if (enter <= exit && exit >= 0) intervals.add(new Interval(enter, exit));
            }
        }
        intervals.sort(Comparator.comparingDouble(Interval::enter));
        double end = 0;
        for (Interval interval : intervals) {
            if (interval.enter > end) break;
            end = Math.max(end, interval.exit);
            if (end > limit) break;
        }
        return end;
    }
}
