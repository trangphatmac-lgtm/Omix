package cn.omix.module.impl.move;

import cn.omix.util.IMinecraft;
import cn.omix.util.player.EntityUtil;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.item.EnderPearlItem;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.function.BooleanBiFunction;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.Heightmap;
import net.minecraft.world.RaycastContext;

import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** Ballistics for a stationary throw after Stuck has stopped player movement. */
final class PearlRescue implements IMinecraft {
    private static final int RADIUS = 64;
    private static final int MAX_TICKS = 160;
    private static final long SEARCH_NANOS = 4_000_000L;
    private static final double DRAG = 0.99F;
    private static final double GRAVITY = 0.03;
    // ProjectileEntity adds independent triangular noise to each normalized component
    // before multiplying by power. Ender pearls use a divergence of 1.
    private static final double SPREAD = 0.0172275 * EnderPearlItem.POWER;
    private static final double[] TRAVEL = new double[MAX_TICKS + 1];
    private static final double[] DROP = new double[MAX_TICKS + 1];

    static {
        // ThrownEntity applies gravity and then drag before each collision check.
        // Position after t ticks = origin + launchVelocity * TRAVEL[t] - (0, DROP[t], 0).
        double scale = 1.0, fall = 0.0;
        for (int t = 1; t <= MAX_TICKS; t++) {
            scale *= DRAG;
            fall = (fall + GRAVITY) * DRAG;
            TRAVEL[t] = TRAVEL[t - 1] + scale;
            DROP[t] = DROP[t - 1] + fall;
        }
    }

    record Aim(float yaw, float pitch, int ticks) {
        // Match ProjectileEntity.setVelocity, including the sign used for the trig table.
        private Vec3d launchVelocity() {
            float y = yaw * MathHelper.RADIANS_PER_DEGREE;
            float p = pitch * MathHelper.RADIANS_PER_DEGREE;
            float horizontal = MathHelper.cos(p);
            return new Vec3d(-MathHelper.sin(y) * horizontal, -MathHelper.sin(p), MathHelper.cos(y) * horizontal)
                    .normalize().multiply(EnderPearlItem.POWER);
        }
    }
    private record Candidate(Aim aim, double score, double distance) {}

    private final Vec3d eye = mc.player.getEyePos();
    private final Vec3d origin = eye.subtract(0, 0.1F, 0);
    private final String target;
    private final List<Vec3d> enemies;
    private final PriorityQueue<Candidate> candidates = new PriorityQueue<>(Comparator
            .comparingDouble(Candidate::score)
            .thenComparingInt(c -> c.aim().ticks())
            .thenComparingDouble(Candidate::distance));

    PearlRescue(String target) {
        this.target = target;
        enemies = switch (target) {
            case "Avoid Enemies", "Chase Enemies" -> mc.world.getPlayers().stream()
                    .filter(p -> p != mc.player && EntityUtil.isSelected(p))
                    .filter(p -> !instance.getFriendManager().isFriend(p.getGameProfile().name()))
                    .map(Entity::getEntityPos).toList();
            default -> List.of();
        };
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int x = mc.player.getBlockX() - RADIUS; x <= mc.player.getBlockX() + RADIUS; x++) {
            for (int z = mc.player.getBlockZ() - RADIUS; z <= mc.player.getBlockZ() + RADIUS; z++) {
                double dx = x + 0.5 - origin.x, dz = z + 0.5 - origin.z;
                if (dx * dx + dz * dz > RADIUS * RADIUS) continue;
                int y = mc.world.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z) - 1;
                if (y < mc.world.getBottomY() || y > origin.y + 32) continue;
                pos.set(x, y, z);
                BlockState state = mc.world.getBlockState(pos);
                if (dangerous(state)) continue;
                var shape = state.getCollisionShape(mc.world, pos);
                if (!shape.isEmpty()) addArcs(dx, y + shape.getMax(Direction.Axis.Y) - origin.y, dz);
            }
        }
    }

    boolean isCurrent(String selection) {
        return target.equals(selection) && eye.squaredDistanceTo(mc.player.getEyePos()) < 1.0E-6;
    }

    boolean hasCandidates() {
        return !candidates.isEmpty();
    }

    Aim findAim() {
        // A cliff can block thousands of low arcs. Resume in score order next tick.
        long start = System.nanoTime();
        while (!candidates.isEmpty()) {
            Aim aim = candidates.remove().aim();
            int latest = trace(origin, aim.launchVelocity(), aim.ticks(), true);
            if (latest > 0) return new Aim(aim.yaw(), aim.pitch(), latest);
            if (System.nanoTime() - start >= SEARCH_NANOS) break;
        }
        return null;
    }

    private void addArcs(double dx, double dy, double dz) {
        // The expanding sphere of possible positions crosses a point twice (low and high arc).
        double horizontalSq = dx * dx + dz * dz;
        double previous = -horizontalSq - dy * dy;
        for (int t = 1; t <= MAX_TICKS; t++) {
            double radius = EnderPearlItem.POWER * TRAVEL[t];
            double height = dy + DROP[t];
            double delta = radius * radius - height * height - horizontalSq;
            if ((delta >= 0) != (previous >= 0)) {
                double fraction = previous / (previous - delta);
                double rise = dy + MathHelper.lerp(fraction, DROP[t - 1], DROP[t]);
                double scale = EnderPearlItem.POWER * TRAVEL[t - 1] / Math.sqrt(horizontalSq + rise * rise);
                // An ascending crossing cannot land on the upper face.
                if (rise * scale - DROP[t - 1] >= dy) {
                    float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    float pitch = (float) -Math.toDegrees(Math.atan2(rise, Math.sqrt(horizontalSq)));
                    Vec3d landing = origin.add(dx * scale, dy, dz * scale);
                    double distance = landing.squaredDistanceTo(mc.player.getEntityPos());
                    candidates.add(new Candidate(new Aim(yaw, pitch, t), score(landing, distance, t), distance));
                }
                if (delta < 0) break;
            }
            previous = delta;
        }
    }

    private double score(Vec3d landing, double distance, int ticks) {
        if (target.equals("Nearest")) return distance;
        if (enemies.isEmpty()) return ticks;
        double nearest = Double.POSITIVE_INFINITY;
        for (Vec3d enemy : enemies) nearest = Math.min(nearest, enemy.squaredDistanceTo(landing));
        return target.equals("Avoid Enemies") ? -nearest : nearest;
    }

    static final class Flight {
        private final int launch = mc.player.age;
        private final Vec3d origin = mc.player.getEyePos();
        private final int latency;
        private int arrival;
        private EnderPearlEntity pearl;

        Flight(int ticks) {
            var entry = mc.player.networkHandler.getPlayerListEntry(mc.player.getUuid());
            latency = entry == null ? 0 : MathHelper.clamp(MathHelper.ceil(entry.getLatency() / 50.0), 0, 20);
            arrival = launch + ticks + latency;
        }

        boolean shouldCheck(int now) {
            return (now - launch) % 10 == 0;
        }

        boolean expired(int now) {
            return now > arrival + 10 || now > launch + MAX_TICKS + latency + 10;
        }

        int remaining(int now) {
            int elapsed = now - launch;
            if (pearl == null && elapsed <= latency + 20) {
                double size = 4.0 * elapsed + 4;
                for (EnderPearlEntity entity : mc.world.getEntitiesByClass(EnderPearlEntity.class,
                        Box.of(origin, size, size, size), p -> p.getOwner() == mc.player && p.age <= elapsed + 1)) {
                    if (pearl == null || entity.age < pearl.age) pearl = entity;
                }
            }
            // The tracked projectile already includes spawn latency and random spread.
            if (pearl != null && !pearl.isRemoved()) {
                int ticks = trace(pearl.getEntityPos(), pearl.getVelocity(), MAX_TICKS, false);
                if (ticks > 0) arrival = now + ticks;
            }
            return Math.max(0, arrival - now) + 2;
        }
    }

    private static int trace(Vec3d pos, Vec3d velocity, int limit, boolean requireSafeLanding) {
        Vec3d start = pos, launch = velocity;
        for (int t = 1; t <= limit; t++) {
            boolean water = !requireSafeLanding && !mc.world.getFluidState(BlockPos.ofFloored(pos)).isEmpty();
            velocity = velocity.subtract(0, GRAVITY, 0).multiply(water ? 0.8F : DRAG);
            Vec3d next = pos.add(velocity);
            if (!mc.world.isChunkLoaded(MathHelper.floor(next.x) >> 4, MathHelper.floor(next.z) >> 4)) return -1;
            BlockHitResult hit = mc.world.getCollisionsIncludingWorldBorder(new RaycastContext(
                    pos, next, RaycastContext.ShapeType.COLLIDER,
                    requireSafeLanding ? RaycastContext.FluidHandling.ANY : RaycastContext.FluidHandling.NONE, mc.player));
            boolean collided = hit.getType() == HitResult.Type.BLOCK;
            Vec3d end = collided ? hit.getPos() : next;
            float margin = ProjectileUtil.DEFAULT_MARGIN + (requireSafeLanding ? (float) (SPREAD * TRAVEL[t]) : 0);
            if (ProjectileUtil.getEntityCollision(mc.world, mc.player, pos, end, new Box(pos, end).expand(1 + margin),
                    Entity::canBeHitByProjectile, margin) != null) {
                return requireSafeLanding ? -1 : t;
            }
            if (collided) {
                if (!requireSafeLanding) return t;
                if (t != limit || hit.getSide() != Direction.UP || dangerous(mc.world.getBlockState(hit.getBlockPos()))) return -1;
                return safeArrival(start, launch, hit.getPos().y, t);
            }
            if (next.y < mc.world.getBottomY() && velocity.y < 0) break;
            pos = next;
        }
        return -1;
    }

    // In air the random launch error grows linearly with TRAVEL, independently on each axis.
    private static Box spreadBounds(Vec3d start, Vec3d launch, int tick) {
        Vec3d center = start.add(launch.multiply(TRAVEL[tick])).subtract(0, DROP[tick], 0);
        return new Box(center, center).expand(SPREAD * TRAVEL[tick]);
    }

    private static int safeArrival(Vec3d start, Vec3d launch, double floor, int nominal) {
        // Find the descending crossings of the lowest and highest possible trajectories.
        int first = nominal, last = nominal;
        while (first > 0 && spreadBounds(start, launch, first - 1).minY <= floor) first--;
        if (first == 0) return -1; // Some throws never clear the ledge.
        while (last <= MAX_TICKS && spreadBounds(start, launch, last).maxY > floor) last++;
        if (last > MAX_TICKS) return -1;

        // Teleportation uses the position BEFORE impact. Cover every possible previous
        // position, plus the remainder of the last step up to the latest contact.
        Box landing = spreadBounds(start, launch, first - 1);
        for (int t = first; t < last; t++) landing = landing.union(spreadBounds(start, launch, t));
        double half = mc.player.getWidth() / 2;
        Box before = spreadBounds(start, launch, last - 1);
        Box after = spreadBounds(start, launch, last);
        double fraction = (before.maxY - floor) / (before.maxY - after.maxY);
        double reach = MathHelper.lerp(fraction, TRAVEL[last - 1], TRAVEL[last]);
        Vec3d contact = start.add(launch.multiply(reach)).withAxis(Direction.Axis.Y, floor);
        Box area = landing.expand(half, 0, half).union(new Box(contact, contact).expand(SPREAD * reach, 0, SPREAD * reach));
        Box body = area.withMinY(floor).withMaxY(landing.maxY + mc.player.getHeight());
        if (!safeFootprint(body)) return -1;

        // Reject side/ceiling impacts anywhere along the approach, even when the center ray clears.
        Box previous = spreadBounds(start, launch, 0);
        for (int t = 1; t < first; t++) {
            Box next = spreadBounds(start, launch, t);
            Box sweep = previous.union(next);
            if (!mc.world.getWorldBorder().contains(sweep)) return -1;
            for (var obstacle : mc.world.getBlockOrFluidCollisions(mc.player, sweep)) {
                Box padded = obstacle.getBoundingBox().expand(SPREAD * TRAVEL[t]);
                Vec3d from = previous.getCenter(), to = next.getCenter();
                if (padded.contains(from) || padded.contains(to) || padded.raycast(from, to).isPresent()) return -1;
            }
            previous = next;
        }
        return last;
    }

    private static boolean safeFootprint(Box body) {
        if (!mc.world.getWorldBorder().contains(body) || !mc.world.isSpaceEmpty(mc.player, body, true)) return false;
        for (BlockPos pos : BlockPos.iterate(body)) {
            if (dangerous(mc.world.getBlockState(pos))) return false;
        }
        // Check the entire support area, including gaps between the outermost rays.
        Box sole = body.withMaxY(body.minY).withMinY(body.minY - 0.001);
        for (BlockPos pos : BlockPos.iterate(sole.contract(1.0E-7))) {
            BlockState state = mc.world.getBlockState(pos);
            if (dangerous(state)) return false;
            var shape = state.getCollisionShape(mc.world, pos);
            if (shape == VoxelShapes.fullCube()) continue;
            Box local = sole.intersection(new Box(pos)).offset(-pos.getX(), -pos.getY(), -pos.getZ());
            if (VoxelShapes.matchesAnywhere(VoxelShapes.cuboid(local), shape, BooleanBiFunction.ONLY_FIRST)) return false;
        }
        return true;
    }

    private static boolean dangerous(BlockState state) {
        return !state.getFluidState().isEmpty() || state.isIn(BlockTags.FIRE) || state.isIn(BlockTags.CAMPFIRES)
                || state.isOf(Blocks.MAGMA_BLOCK) || state.isOf(Blocks.CACTUS) || state.isOf(Blocks.POWDER_SNOW)
                || state.isOf(Blocks.WITHER_ROSE) || state.isOf(Blocks.SWEET_BERRY_BUSH)
                || state.isOf(Blocks.POINTED_DRIPSTONE) || state.isIn(BlockTags.PORTALS);
    }

    static boolean canFallFor(int ticks) {
        double y = mc.player.getY(), vy = mc.player.getVelocity().y;
        double gravity = mc.player.getFinalGravity();
        if (mc.player.hasStatusEffect(StatusEffects.SLOW_FALLING)) gravity = Math.min(gravity, 0.01);
        // Entity.attemptTickInVoid starts void damage 64 blocks below the world's minimum Y.
        for (int i = 0; i < ticks; i++) {
            y += vy;
            if (y <= mc.world.getBottomY() - 64) return false;
            vy = (vy - gravity) * 0.98F;
        }
        return true;
    }
}
