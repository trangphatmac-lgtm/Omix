package cn.omix.module.impl.world.scaffoldx;

import cn.omix.module.impl.world.Scaffold;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.util.IMinecraft;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** OpenOnyx placement offsets, visible face selection and hit point strategies. */
final class PlacementSearch implements IMinecraft {
    private static final List<BlockPos> NORMAL = offsets(1);
    private static final List<BlockPos> DOWN = offsets(2);

    private final BridgePath path;
    private final Vec3d eye;
    private final Aim reference = Aim.sent();
    private final String strategy;
    private final boolean relaxed;

    PlacementSearch(ScaffoldX settings, BridgePath path, Vec3d feet, boolean sneaking, boolean relaxed) {
        this.path = path;
        this.eye = path.interactionEye(feet, sneaking);
        this.strategy = settings.normal() ? settings.rotationMode.getValue() : "Center";
        this.relaxed = relaxed;
    }

    // The normal offset stencil can miss supports that are still within interaction reach.
    static Placement rescue(BlockPos base, boolean down, boolean fixedY) {
        if (base == null) return null;
        Scaffold.PlaceInfo info = Scaffold.findBlockData(base, down, fixedY);
        if (info == null) return null;
        BlockPos support = info.blockPos();
        Direction face = info.facing();
        Vec3d point = support.toCenterPos().add(Vec3d.of(face.getVector()).multiply(.5));
        return new Placement(support, support.offset(face), face, support.getY(), point, Aim.at(mc.player.getEyePos(), point));
    }

    private static List<BlockPos> offsets(int radius) {
        List<BlockPos> offsets = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                offsets.add(new BlockPos(x, 0, z));
                offsets.add(new BlockPos(x, -1, z));
            }
        }
        offsets.sort(Comparator.comparingDouble((BlockPos p) -> p.getSquaredDistance(BlockPos.ORIGIN))
                .thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ));
        return List.copyOf(offsets);
    }

    Placement find(BlockPos base, boolean down, boolean expand) {
        if (base == null) return null;
        BlockState state = mc.world.getBlockState(base);
        if (!state.isReplaceable()) {
            var shape = state.getOutlineShape(mc.world, base);
            if (!shape.isEmpty()) {
                Box box = shape.getBoundingBox();
                if (box.maxY >= 1 && box.minX <= .5 && box.maxX >= .5 && box.minZ <= .5 && box.maxZ >= .5) return null;
            }
        }
        if (expand) return at(base);
        List<BlockPos> positions = new ArrayList<>();
        for (BlockPos offset : down ? DOWN : NORMAL) {
            BlockPos pos = base.add(offset);
            if (mc.world.getBlockState(pos).isReplaceable()) positions.add(pos);
        }
        positions.sort(Comparator.comparingDouble(pos -> path.distanceTo(new Box(pos))));
        for (BlockPos pos : positions) {
            Placement result = at(pos);
            if (result != null) return result;
        }
        return null;
    }

    private Placement at(BlockPos target) {
        BlockState state = mc.world.getBlockState(target);
        if (!state.isReplaceable() || mc.world.isOutOfHeightLimit(target)) return null;
        boolean replace = !state.isAir() && state.getFluidState().isEmpty();
        float smallestTurn = Float.POSITIVE_INFINITY;
        Direction side = null;
        BlockPos support = null;
        for (Direction face : Direction.values()) {
            BlockPos pos = replace ? target : target.offset(face.getOpposite());
            if (!replace && mc.world.getBlockState(pos).isReplaceable()) continue;
            Vec3d normal = Vec3d.of(face.getVector());
            Vec3d center = pos.toCenterPos().add(normal.multiply(.5));
            if (!relaxed && eye.subtract(center).dotProduct(normal) < 0) continue;
            float turn = reference.distance(Aim.at(eye, center));
            if (turn < smallestTurn) {
                smallestTurn = turn;
                support = pos;
                side = face;
            }
        }
        if (support == null) return null;
        var shape = mc.world.getBlockState(support).getOutlineShape(mc.world, support);
        if (shape.isEmpty()) return null;
        Box face = face(shape.getBoundingBox().offset(support), side);
        double minY = face.minY;
        if (face.maxY >= support.getY() + .9 && face.getLengthY() > 0) {
            face = face.withMinY(Math.max(face.minY, support.getY() + .6));
        }
        Vec3d point = hitPoint(face, side);
        if (eye.squaredDistanceTo(point) > MathHelper.square(mc.player.getBlockInteractionRange())) return null;
        return new Placement(support, target, side, minY, point, Aim.at(eye, point));
    }

    private static Box face(Box box, Direction side) {
        return switch (side) {
            case UP -> box.withMinY(box.maxY);
            case DOWN -> box.withMaxY(box.minY);
            case EAST -> box.withMinX(box.maxX);
            case WEST -> box.withMaxX(box.minX);
            case NORTH -> box.withMaxZ(box.minZ);
            case SOUTH -> box.withMinZ(box.maxZ);
        };
    }

    private Vec3d hitPoint(Box face, Direction side) {
        if (strategy.equals("Center")) return face.getCenter();
        Box inset = face.expand(-face.getLengthX() * .15, -face.getLengthY() * .15, -face.getLengthZ() * .15);
        if (strategy.equals("Random")) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            return new Vec3d(inset.minX + random.nextDouble() * inset.getLengthX(),
                    inset.minY + random.nextDouble() * inset.getLengthY(),
                    inset.minZ + random.nextDouble() * inset.getLengthZ());
        }
        if (strategy.equals("EdgePoint") && path.moving) {
            Vec3d center = inset.getCenter();
            return new Vec3d(mc.player.getX() > center.x ? inset.minX : inset.maxX,
                    mc.player.getY() > center.y ? inset.minY : inset.maxY,
                    mc.player.getZ() > center.z ? inset.minZ : inset.maxZ);
        }
        if (strategy.equals("Stabilized") && path.direction() != null && side.getAxis().isHorizontal()) {
            Vec3d crossing = intersection(inset, side, path.direction());
            if (crossing != null) {
                Vec3d feet = mc.player.getEntityPos();
                Vec3d outside = feet.add(feet.subtract(path.project(feet)).normalize().multiply(2));
                Box bounds = new Box(crossing.withAxis(Direction.Axis.Y, feet.y - 2), outside.add(0, 1, 0));
                Box clipped = new Box(clamp(bounds, inset.getMinPos()), clamp(bounds, inset.getMaxPos()));
                if (clipped.getLengthY() * (clipped.getLengthX() + clipped.getLengthZ()) >= .0001) inset = clipped;
            }
        }
        return nearest(inset, side);
    }

    private Vec3d intersection(Box box, Direction side, Vec3d vector) {
        Vec3d normal = Vec3d.of(side.getVector());
        double divisor = normal.dotProduct(vector);
        return Math.abs(divisor) < 1e-7 ? null
                : eye.add(vector.multiply(box.getCenter().subtract(eye).dotProduct(normal) / divisor));
    }

    // If the look line misses the inset face, minimize its distance to each of the four edge segments.
    private Vec3d nearest(Box box, Direction side) {
        Vec3d look = reference.vector();
        Vec3d projected = intersection(box, side, look);
        if (projected != null && box.squaredMagnitude(projected) < 1e-12) return projected;
        Vec3d best = box.getCenter();
        double distance = Double.POSITIVE_INFINITY;
        for (Direction.Axis axis : Direction.Axis.values()) {
            if (axis == side.getAxis()) continue;
            for (Vec3d corner : List.of(box.getMinPos(), box.getMaxPos())) {
                Vec3d edge = Vec3d.ZERO.withAxis(axis, box.getMax(axis) - box.getMin(axis));
                if (corner.equals(box.getMaxPos())) edge = edge.negate();
                Vec3d offset = corner.subtract(eye);
                Vec3d perpendicular = edge.subtract(look.multiply(edge.dotProduct(look)));
                double length = perpendicular.lengthSquared();
                double t = length < 1e-12 ? .5 : MathHelper.clamp(-offset.dotProduct(perpendicular) / length, 0, 1);
                Vec3d candidate = corner.add(edge.multiply(t));
                Vec3d delta = candidate.subtract(eye);
                double squared = delta.crossProduct(look).lengthSquared();
                if (squared < distance) {
                    distance = squared;
                    best = candidate;
                }
            }
        }
        return best;
    }

    static Vec3d clamp(Box box, Vec3d point) {
        return new Vec3d(MathHelper.clamp(point.x, box.minX, box.maxX), MathHelper.clamp(point.y, box.minY, box.maxY),
                MathHelper.clamp(point.z, box.minZ, box.maxZ));
    }
}
