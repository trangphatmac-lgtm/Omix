package cn.omix.module.impl.move;

import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.MoveInputEvent;
import cn.omix.event.impl.MoveMathEvent;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.IMinecraft;
import injection.accessor.ClientPlayerEntityAccessor;
import injection.accessor.LivingEntityAccessor;
import net.minecraft.block.BedBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.EntityPosition;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.s2c.common.CommonPingS2CPacket;
import net.minecraft.network.packet.s2c.play.BundleS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;

import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Predicate;

/** Each activation owns its probes and inbound queue. Both run on the client thread. */
abstract class ResyncMovement implements IMinecraft {
    static final double AIR_FRICTION = 0.91;
    private static final double VERTICAL_DRAG = 0.98F;
    private static final double EDGE_REACH = 0.58;
    private static final double OVERHANG = 0.78;
    private static final double SHUFFLE = 0.004;

    private enum Phase { IDLE, INJECTING, COMMITTING, RECOVERING }
    private enum Intent { INIT, BOOST, HOVER, BRAKE }

    record Step(Vec3d pos, boolean onGround) {}
    private record Probe(Intent intent, ArrayDeque<Step> steps, Vec3d velTarget, Vec3d room,
                         int sx, int sz, double fallAfter) {}

    private final Module owner;
    private final NumberValue speed;
    private final BoolValue autoJump;
    private final double glideSum, glideDecay;
    private final ResyncView view = new ResyncView();
    private final ArrayDeque<Packet<? super ClientPlayPacketListener>> heldPackets = new ArrayDeque<>();
    private ClientPlayerEntity pilot;
    private Phase phase = Phase.IDLE;
    private Probe probe;
    private Step currentStep;
    private boolean initialized, tickActive, sendGlide, sendJump, sendSneak;
    private boolean jumpCooldown = true, boostNext, forcePos, externalPush;
    private boolean gotSetback, gotVelocity, replaying;
    private int ackPings, waitTicks, recoveryTicks;
    private Vec3d lockedVel = Vec3d.ZERO;
    private double tickStartY, fallTrack = EDGE_REACH, dropTrack = 1.9;

    ResyncMovement(Module owner, NumberValue speed, BoolValue autoJump, double glideSum, double glideDecay) {
        this.owner = owner;
        this.speed = speed;
        this.autoJump = autoJump;
        this.glideSum = glideSum;
        this.glideDecay = glideDecay;
    }

    abstract boolean hoverEnabled();

    boolean boostEnabled() {
        return true;
    }

    final boolean isHoverProbe() {
        return probe != null && probe.intent() == Intent.HOVER;
    }

    /** Return true to force the normal movement sender to include coordinates. */
    abstract boolean applyProbeStep(MotionEvent event, ClientPlayerEntity player, Step step, boolean firstTick);

    private boolean sameSession() {
        return pilot != null && pilot == mc.player && pilot.getEntityWorld() == mc.world
                && pilot.networkHandler == mc.getNetworkHandler();
    }

    ResyncView view() {
        return owner.isNativeBehaviorActive() && sameSession() ? view : null;
    }

    void stop() {
        if (!mc.isOnThread()) {
            mc.execute(this::stop);
            return;
        }
        try {
            if (sameSession() && !replaying) replayInbound();
        } finally {
            reset();
        }
    }

    void onPlayerUpdate() {
        if (mc.player == null || mc.world == null) return;
        if (!sameSession()) {
            reset();
            pilot = mc.player;
        }
        tryFlushAck();
        // Replaying a correction can itself trigger a mode or world change.
        if (sameSession()) stepBegin(pilot);
    }

    void onPlayerPostTick() {
        if (!sameSession()) return;
        if (tickActive || holding()) view.tick(pilot.getEntityPos(), pilot.age, holding());
        else if (!mc.isPaused()) view.reset();
        stepEnd(pilot);
    }

    void onMoveInput(MoveInputEvent event) {
        if (!tickActive || !sameSession()) return;
        event.setJumping(sendJump || sendGlide);
        if (boostEnabled()) event.setSneaking(sendSneak);
    }

    void onMoveMath(MoveMathEvent event) {
        if (event.isCancelled() || !tickActive || !sameSession()) return;
        if (sendGlide) {
            pilot.networkHandler.sendPacket(new ClientCommandC2SPacket(pilot,
                    ClientCommandC2SPacket.Mode.START_FALL_FLYING));
        }
        if (holding()) {
            event.setCancelled();
            return;
        }
        if (phase != Phase.COMMITTING) return;
        Vec3d cur = pilot.getVelocity();
        switch (probe.intent()) {
            case HOVER -> pilot.setVelocity(cur.x, cur.horizontalLength() > 0.001 ? 0.000009 : 0.0006, cur.z);
            case BOOST -> {
                if (boostEnabled()) {
                    pilot.setVelocity(solveBoost(pilot, cur, probe));
                    pilot.setOnGround(false);
                } else if (!pilot.isOnGround() && cur.y < 0.0) {
                    // Finish a pending probe as a hover if Boost was switched off mid-flight.
                    pilot.setVelocity(cur.x, 0.0, cur.z);
                }
            }
            case BRAKE -> pilot.setOnGround(true);
            case INIT -> { }
        }
    }

    void onMotion(MotionEvent event) {
        if (!event.isPre() || event.isCancelled() || !sameSession()) return;
        boolean reportStep = holding() && applyProbeStep(event, pilot, currentStep, sendGlide);
        if (!reportStep) {
            if (!forcePos || currentStep != null || event.isCancelled()) return;
            forcePos = false;
        }
        // Use the normal movement sender so its position and rotation history stay in sync.
        ((ClientPlayerEntityAccessor) pilot).omix$setPositionPacketTicks(20);
    }

    /** Called at packet application, after receive-event cancellation. */
    boolean receive(Packet<?> packet) {
        if (replaying || !sameSession()) return false;
        if (!tickActive && phase == Phase.IDLE && !(packet instanceof PlayerRespawnS2CPacket)) return false;
        if (packet instanceof BundleS2CPacket bundle) {
            for (var sub : bundle.getPackets()) {
                if (sub instanceof PlayerPositionLookS2CPacket || sub instanceof EntityVelocityUpdateS2CPacket
                        || sub instanceof CommonPingS2CPacket || sub instanceof PlayerRespawnS2CPacket) {
                    var handler = pilot.networkHandler;
                    for (var part : bundle.getPackets()) {
                        if (!sameSession() || !captureInbound(part)) part.apply(handler);
                    }
                    return true;
                }
            }
            return false;
        }
        return captureInbound(packet);
    }

    private boolean captureInbound(Packet<?> packet) {
        if (packet instanceof PlayerRespawnS2CPacket) {
            reset();
            return false;
        }
        if (packet instanceof PlayerPositionLookS2CPacket pos) {
            if (pos.teleportId() >= 0) {
                replayInbound();
                clearPhase();
                view.reset();
                return false;
            }
            Vec3d absolute = EntityPosition.apply(EntityPosition.fromEntity(pilot),
                    pos.change(), pos.relatives()).position();
            if (phase != Phase.RECOVERING && (phase != Phase.INJECTING
                    || absolute.squaredDistanceTo(pilot.getEntityPos()) > 1.0E-8)) {
                replayInbound();
                clearPhase();
                phase = Phase.RECOVERING;
                recoveryTicks = 5;
            }
            gotSetback = true;
            ackPings = 0;
            return heldPackets.add(pos);
        }
        if (packet instanceof EntityVelocityUpdateS2CPacket velocity && velocity.getEntityId() == pilot.getId()) {
            if (!holding()) {
                externalPush = true;
                return false;
            }
            gotVelocity = gotSetback;
            ackPings = 0;
            return heldPackets.add(velocity);
        }
        if (packet instanceof CommonPingS2CPacket ping && holding()) {
            ackPings++;
            return heldPackets.add(ping);
        }
        return false;
    }

    private boolean holding() {
        return phase == Phase.INJECTING || phase == Phase.RECOVERING;
    }

    private void tryFlushAck() {
        boolean ready = gotSetback && ackPings >= (gotVelocity ? 1 : 3);
        if (phase == Phase.RECOVERING && (ready || --recoveryTicks <= 0)) {
            recoveryTicks = 0;
            forcePos = true;
            phase = Phase.IDLE;
            replayInbound();
        } else if (phase == Phase.INJECTING && probe.steps().isEmpty() && ready) {
            phase = Phase.COMMITTING;
            replayInbound();
        }
    }

    private void replayInbound() {
        if (heldPackets.isEmpty()) return;
        var player = pilot;
        var sent = (ClientPlayerEntityAccessor) player;
        float yaw = player.getYaw(), pitch = player.getPitch();
        player.setYaw(sent.getLastYaw());
        player.setPitch(sent.getLastPitch());
        replaying = true;
        try {
            while (!heldPackets.isEmpty()) heldPackets.removeFirst().apply(player.networkHandler);
        } finally {
            replaying = false;
            heldPackets.clear();
            gotSetback = gotVelocity = false;
            ackPings = 0;
            player.setYaw(yaw);
            player.setPitch(pitch);
        }
    }

    private void clearPhase() {
        heldPackets.clear();
        gotSetback = gotVelocity = false;
        ackPings = waitTicks = recoveryTicks = 0;
        phase = Phase.IDLE;
        probe = null;
        currentStep = null;
        tickActive = forcePos = false;
    }

    void reset() {
        clearPhase();
        view.reset();
        pilot = null;
        initialized = boostNext = externalPush = false;
        jumpCooldown = true;
        fallTrack = EDGE_REACH;
        dropTrack = 1.9;
    }

    private void stepBegin(ClientPlayerEntity p) {
        tickActive = false;
        currentStep = null;
        sendGlide = sendJump = sendSneak = false;
        if (phase == Phase.RECOVERING) {
            lockedVel = p.getVelocity();
            tickActive = true;
            return;
        }

        var options = mc.options;
        PlayerInput keys = new PlayerInput(options.forwardKey.isPressed(), options.backKey.isPressed(),
                options.leftKey.isPressed(), options.rightKey.isPressed(), options.jumpKey.isPressed(),
                options.sneakKey.isPressed(), options.sprintKey.isPressed());
        if (phase == Phase.IDLE && !canRun(p, keys)) {
            jumpCooldown = true;
            fallTrack = EDGE_REACH;
            dropTrack = 1.9;
            externalPush = false;
            return;
        }

        lockedVel = p.getVelocity();
        tickStartY = p.getY();
        tickActive = true;
        if (phase == Phase.INJECTING) {
            currentStep = probe.steps().poll();
            sendSneak = probe.intent() == Intent.BOOST;
            // A completed probe with enough acknowledgements already moved to COMMITTING.
            if (currentStep == null && ++waitTicks > 40) {
                owner.setEnabled(false);
                return;
            }
        } else if (phase == Phase.IDLE) {
            probe = selectProbe(p, keys);
            if (probe != null) {
                phase = Phase.INJECTING;
                sendGlide = true;
                waitTicks = 0;
                currentStep = probe.steps().poll();
            }
        }
        jumpCooldown = sendJump || sendGlide;
    }

    private void stepEnd(ClientPlayerEntity p) {
        if (holding()) {
            p.setVelocity(lockedVel);
            ((LivingEntityAccessor) p).setJumpingCooldown(0);
            return;
        }
        if (!tickActive) return;

        double dy = p.getY() - tickStartY;
        if (phase == Phase.COMMITTING) {
            initialized = true;
            if (probe.intent() != Intent.INIT) fallTrack = probe.fallAfter();
            if (probe.intent() == Intent.HOVER) {
                p.setVelocity(p.getVelocity().subtract(0.0, dy * VERTICAL_DRAG, 0.0));
                boostNext = true;
            }
            probe = null;
            phase = Phase.IDLE;
        }
        externalPush = false;
        fallTrack += Math.max(0.0, -dy);
        dropTrack = dy > 0.0 ? 0.0 : dropTrack - dy;
    }

    private static boolean canRun(ClientPlayerEntity p, PlayerInput keys) {
        return mc.currentScreen == null && p.isAlive() && p.networkHandler != null && p.networkHandler.isLoaded()
                && !p.hasVehicle() && !p.isSleeping() && !p.isSpectator() && !p.getAbilities().allowFlying
                && !p.getAbilities().flying && !p.isGliding() && !p.isTouchingWater() && !p.isInLava()
                && !p.isClimbing() && !keys.sneak() && (p.isOnGround() || !wearsElytra(p));
    }

    private static boolean wearsElytra(ClientPlayerEntity p) {
        return EquipmentSlot.VALUES.stream().anyMatch(slot -> LivingEntity.canGlideWith(p.getEquippedStack(slot), slot));
    }

    private Probe selectProbe(ClientPlayerEntity p, PlayerInput keys) {
        double fwd = (keys.forward() ? 1.0 : 0.0) - (keys.backward() ? 1.0 : 0.0);
        double left = (keys.left() ? 1.0 : 0.0) - (keys.right() ? 1.0 : 0.0);
        boolean moving = fwd != 0.0 || left != 0.0;
        double dirX = 0.0, dirZ = 0.0;
        if (moving) {
            float yaw = p.getYaw() * MathHelper.RADIANS_PER_DEGREE;
            double sin = MathHelper.sin(yaw), cos = MathHelper.cos(yaw);
            Vec3d norm = new Vec3d(left * cos - fwd * sin, 0.0, fwd * cos + left * sin).normalize();
            dirX = norm.x;
            dirZ = norm.z;
        }

        Vec3d vel = p.getVelocity();
        double along = vel.x * dirX + vel.z * dirZ;
        double hSpeed = Math.hypot(vel.x, vel.z);
        double drift = Math.abs(vel.x * dirZ - vel.z * dirX);
        if (p.isOnGround()) {
            fallTrack = dropTrack = 0.0;
            boolean straight = hSpeed <= 0.36 || (along > 0.0 && drift <= hSpeed * 0.2);
            sendJump = keys.jump() || (autoJump.getValue() && !wearsElytra(p) && moving && straight);
            if (sendJump || !moving || !straight) return null;
        }

        if (jumpCooldown || externalPush) return null;
        Box standing = p.getDimensions(EntityPose.STANDING).getBoxAt(p.getEntityPos());
        if (!isCleanArea(p.getEntityWorld(), standing.stretch(vel.x, p.isOnGround() ? 0.0 : vel.y, vel.z))) return null;
        Vec3d reach = probeReach(p, vel, dirX, dirZ);
        if (reach == null || (!p.isOnGround() && reach.y > vel.y)) return null;

        if (!initialized) return new Probe(Intent.INIT, new ArrayDeque<>(), Vec3d.ZERO, Vec3d.ZERO, 0, 0, fallTrack);

        if (hoverEnabled() && !p.isOnGround()) {
            if (moving && boostNext) {
                Probe boost = makeBoost(p, vel, reach, dirX, dirZ, along);
                if (boost != null) {
                    boostNext = false;
                    return boost;
                }
            }
            if (vel.y > -0.05) return null;
            Probe settle = makeHover(p);
            boostNext = settle != null;
            return settle;
        }

        if (dropTrack - vel.y > 1.9 && !p.isOnGround()) {
            Vec3d down = probeReach(p, new Vec3d(0.0, -0.9, 0.0), 0.0, 0.0);
            if (down != null && down.y <= -0.9) return makeHover(p);
        }
        if (!p.isOnGround() && hSpeed > 0.36 && (!moving || along < 0.0 || drift > hSpeed * 0.45)) {
            return makeBrake(p, vel.y);
        }
        return moving ? makeBoost(p, vel, reach, dirX, dirZ, along) : null;
    }

    private Probe makeHover(ClientPlayerEntity p) {
        BlockPos block = findBlock(p, 48, pos -> isStandable(p.getEntityWorld(), pos));
        if (block == null) return null;
        Vec3d g = new Vec3d(block.getX() + 0.5, block.getY() + 1.0, block.getZ() + 0.5);
        ArrayDeque<Step> steps = new ArrayDeque<>(3);
        steps.add(new Step(g, true));
        steps.add(new Step(g.add(SHUFFLE, 0.0, 0.0), true));
        steps.add(new Step(null, false));
        return new Probe(Intent.HOVER, steps, Vec3d.ZERO, Vec3d.ZERO, 0, 0, 0.0);
    }

    private Probe makeBrake(ClientPlayerEntity p, double vy) {
        BlockPos block = vy < 0.12 ? findBlock(p, 48, pos -> isStandable(p.getEntityWorld(), pos)) : null;
        if (block == null) return null;
        ArrayDeque<Step> steps = new ArrayDeque<>(2);
        steps.add(new Step(new Vec3d(block.getX() + 0.5, block.getY() + 1.0, block.getZ() + 0.5), false));
        steps.add(new Step(null, true));
        return new Probe(Intent.BRAKE, steps, Vec3d.ZERO, Vec3d.ZERO, 0, 0, fallTrack + Math.max(0.0, 0.021 - vy));
    }

    private Probe makeBoost(ClientPlayerEntity p, Vec3d vel, Vec3d reach, double dirX, double dirZ, double along) {
        if (!boostEnabled()) return null;
        boolean slides = p.isOnGround();
        double factor = slides || hoverEnabled() ? 4.0 : 7.0 / glideSum;
        double target = Math.min(speed.getValue() / 20.0 * factor, 8.0);
        if (along > target * (slides ? AIR_FRICTION : glideDecay)) return null;

        double firstFall = vel.y - 0.021, secondFall = (firstFall - p.getFinalGravity()) * VERTICAL_DRAG;
        double fallen = slides ? 0.0 : fallTrack + Math.max(0.0, -firstFall);
        double height = Math.max(0.05, -secondFall + 0.02);
        if (fallen + height > EDGE_REACH) return null;

        double tx = dirX * target, tz = dirZ * target, mx = tx - vel.x, mz = tz - vel.z;
        int sx = Math.abs(mx) < Math.abs(mz) * 0.2 ? 0 : (int) Math.signum(mx);
        int sz = Math.abs(mz) < Math.abs(mx) * 0.2 ? 0 : (int) Math.signum(mz);
        BlockPos edgeBlock = findLedgeBlock(p, sx, sz);
        if (edgeBlock == null && sx != 0 && sz != 0) {
            boolean xFirst = Math.abs(mx) > Math.abs(mz);
            edgeBlock = findLedgeBlock(p, xFirst ? sx : 0, xFirst ? 0 : sz);
            if (edgeBlock == null) {
                xFirst = !xFirst;
                edgeBlock = findLedgeBlock(p, xFirst ? sx : 0, xFirst ? 0 : sz);
            }
            if (xFirst) sz = 0;
            else sx = 0;
        }
        if (edgeBlock == null) return null;

        double f = slides ? 0.6F * 0.91F : AIR_FRICTION;
        Vec3d room = new Vec3d(
                Math.max(0.15, (reach.x * sx * f - 0.03) * f) * 0.97,
                0.0,
                Math.max(0.15, (reach.z * sz * f - 0.03) * f) * 0.97
        );
        Probe job = new Probe(Intent.BOOST, new ArrayDeque<>(2), new Vec3d(tx, 0.0, tz),
                room, sx, sz, fallen + Math.max(0.0, -secondFall));
        if (solveBoost(p, vel, job).equals(vel)) return null;

        double ex = edgeBlock.getX() + 0.5 + sx * OVERHANG;
        double ey = edgeBlock.getY() + 1.0 + height;
        double ez = edgeBlock.getZ() + 0.5 + sz * OVERHANG;
        job.steps().add(new Step(new Vec3d(ex, ey, ez), false));
        job.steps().add(new Step(new Vec3d(ex - sx * SHUFFLE, ey, ez - sz * SHUFFLE), false));
        return job;
    }

    private static BlockPos findLedgeBlock(ClientPlayerEntity p, int sx, int sz) {
        return (sx == 0 && sz == 0) ? null : findBlock(p, 48, pos -> isLedge(p, pos, sx, sz));
    }

    private static Vec3d solveBoost(ClientPlayerEntity p, Vec3d vel, Probe job) {
        double dx = job.sx() * Math.clamp((job.velTarget().x - vel.x) * job.sx(), 0.0, job.room().x);
        double dz = job.sz() * Math.clamp((job.velTarget().z - vel.z) * job.sz(), 0.0, job.room().z);
        for (double part = 1.0; part > 0.1; part -= 0.25) {
            Vec3d cand = new Vec3d(vel.x + dx * part, vel.y, vel.z + dz * part);
            Vec3d reached = probeReach(p, cand, cand.x, cand.z);
            if (reached != null && (dx == 0.0 || Math.abs(reached.x - cand.x) < 1.0E-7)
                    && (dz == 0.0 || Math.abs(reached.z - cand.z) < 1.0E-7)) {
                return cand;
            }
        }
        return vel;
    }

    private static Vec3d probeReach(ClientPlayerEntity p, Vec3d vel, double dx, double dz) {
        Box box = p.getDimensions(EntityPose.STANDING).getBoxAt(p.getEntityPos());
        Vec3d wanted = new Vec3d(vel.x + dx * 0.13, vel.y, vel.z + dz * 0.13);
        Vec3d center = box.getCenter();
        if (loadedChunk(p.getEntityWorld(), center.x + wanted.x, center.z + wanted.z) == null) return null;

        Vec3d moved = Entity.adjustMovementForCollisions(p, wanted, box, p.getEntityWorld(), List.of());
        boolean bx = Math.abs(moved.x - wanted.x) > 1.0E-7, bz = Math.abs(moved.z - wanted.z) > 1.0E-7;
        if (bx || bz) {
            Vec3d raised = Entity.adjustMovementForCollisions(p, new Vec3d(wanted.x, 0.0, wanted.z),
                    box.offset(0.0, p.getStepHeight(), 0.0), p.getEntityWorld(), List.of());
            if (raised.horizontalLengthSquared() > moved.horizontalLengthSquared() + 1.0E-7) return null;
        }
        return new Vec3d(bx ? 0.0 : vel.x, moved.y, bz ? 0.0 : vel.z);
    }

    private static WorldChunk loadedChunk(World world, double x, double z) {
        return world.getChunkManager().getWorldChunk(ChunkSectionPos.getSectionCoord(x), ChunkSectionPos.getSectionCoord(z));
    }

    private static BlockPos findBlock(ClientPlayerEntity p, int radius, Predicate<BlockPos> test) {
        BlockPos center = p.getBlockPos();
        World world = p.getEntityWorld();
        BlockPos.Mutable pos = new BlockPos.Mutable();
        // Visit the four sides of each ring in turn, starting with the column under the player.
        for (int r = 0; r <= radius; r++) {
            for (int i = -r; i < Math.max(1, r); i++) {
                int dx = i, dz = -r;
                for (int side = 0; side < (r == 0 ? 1 : 4); side++) {
                    int x = center.getX() + dx, z = center.getZ() + dz;
                    int nextX = -dz;
                    dz = dx;
                    dx = nextX;
                    WorldChunk chunk = loadedChunk(world, x, z);
                    if (chunk == null) continue;
                    pos.set(x, chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING, x, z), z);
                    if (test.test(pos)) return pos.toImmutable();
                    if (r > 10) continue;
                    for (int dy = 5; dy >= -10; dy--) {
                        pos.setY(center.getY() + dy);
                        if (test.test(pos)) return pos.toImmutable();
                    }
                }
            }
        }
        return null;
    }

    private static boolean isStandable(World world, BlockPos pos) {
        if (!isPlainBlock(world, pos)) return false;
        Box box = new Box(pos.getX() + 0.2, pos.getY() + 1.0, pos.getZ() + 0.2,
                pos.getX() + 0.8, pos.getY() + 2.8, pos.getZ() + 0.8);
        return world.isBlockSpaceEmpty(null, box) && isCleanArea(world, box);
    }

    private static boolean isLedge(ClientPlayerEntity p, BlockPos pos, int sx, int sz) {
        World world = p.getEntityWorld();
        if (!isPlainBlock(world, pos)) return false;
        if (sx != 0 && !isAir(world, pos.add(sx, 0, 0)) || sz != 0 && !isAir(world, pos.add(0, 0, sz))) return false;

        double fx = pos.getX() + 0.5 + sx * OVERHANG;
        double fy = pos.getY() + 1.0;
        double fz = pos.getZ() + 0.5 + sz * OVERHANG;
        Box box = new Box(fx - 0.3, fy, fz - 0.3, fx + 0.3, fy + 1.8 + EDGE_REACH, fz + 0.3);
        if (!world.isBlockSpaceEmpty(null, box) || !isCleanArea(world, box)) return false;

        Box below = box.offset(0.0, -p.getStepHeight(), 0.0);
        double fxFar = 0.05 + Math.clamp((fx - p.getX()) * sx, 0.0, 16.0);
        double fzFar = 0.05 + Math.clamp((fz - p.getZ()) * sz, 0.0, 16.0);
        return (sx == 0 || (world.isBlockSpaceEmpty(null, below.offset(sx * 0.05, 0.0, 0.0))
                && world.isBlockSpaceEmpty(null, below.offset(sx * fxFar, 0.0, 0.0))))
                && (sz == 0 || (world.isBlockSpaceEmpty(null, below.offset(0.0, 0.0, sz * 0.05))
                && world.isBlockSpaceEmpty(null, below.offset(0.0, 0.0, sz * fzFar))));
    }

    private static boolean isCleanArea(World world, Box box) {
        return world.getStatesInBox(box.expand(1.0)).allMatch(state -> {
            if (state.isAir()) return true;
            Block block = state.getBlock();
            return state.getFluidState().isEmpty() && !state.isIn(BlockTags.CLIMBABLE) && !(block instanceof BedBlock)
                    && block.getSlipperiness() == 0.6F && block.getVelocityMultiplier() == 1.0F
                    && block != Blocks.COBWEB && block != Blocks.SWEET_BERRY_BUSH && block != Blocks.POWDER_SNOW;
        });
    }

    private static boolean isPlainBlock(World world, BlockPos pos) {
        WorldChunk chunk = loadedChunk(world, pos.getX(), pos.getZ());
        if (chunk == null) return false;
        BlockState state = chunk.getBlockState(pos);
        return state.isFullCube(world, pos) && state.getBlock().getSlipperiness() == 0.6F
                && state.getBlock().getVelocityMultiplier() == 1.0F && chunk.getBlockState(pos.up()).isAir();
    }

    private static boolean isAir(World world, BlockPos pos) {
        WorldChunk chunk = loadedChunk(world, pos.getX(), pos.getZ());
        return chunk == null || chunk.getBlockState(pos).isAir();
    }
}
