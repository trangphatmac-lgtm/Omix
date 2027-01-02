package cn.omix.module.impl.combat.aura;

import cn.omix.Client;
import cn.omix.event.impl.Render3DEvent;
import cn.omix.event.impl.RotationRequestEvent;
import cn.omix.util.render.Render3D;
import cn.omix.management.RotationManager;
import cn.omix.management.rotation.RotationRequest;
import cn.omix.module.impl.combat.Aura;
import cn.omix.util.IMinecraft;
import injection.accessor.LivingEntityAccessor;
import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntityPositionS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityPositionSyncS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.awt.Color;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import static cn.omix.module.impl.combat.aura.AimFrame.*;

/** The Minecraft boundary. No editor state or native ImGui objects participate in a tick. */
public final class AuraRotation implements IMinecraft {
    private RotationGraph graph = BlueprintPreset.STARTER.create();
    private RotationProgram program = new RotationProgram(graph);
    private RotationProgram.Result pending;
    private RotationRequest request;
    private int rendered;
    private final Map<LivingEntity, ServerPositions> positions = new WeakHashMap<>();

    public RotationGraph edit() { return graph.copy(); }
    public JsonObject snapshot() { return graph.toJson(); }

    public void apply(RotationGraph draft) {
        RotationGraph next = draft.copy();
        RotationProgram compiled = new RotationProgram(next);
        reset();
        graph = next;
        program = compiled;
    }

    public void reset() {
        release();
        program.reset();
        positions.clear();
        rendered = 0;
    }

    private void release() {
        RotationManager.release(request);
        request = null;
        pending = null;
    }

    /** Called on the client thread after vanilla has decoded relative or absolute movement. */
    public static void recordServerUpdate(Packet<?> packet) {
        if (mc.world == null || Client.instance == null || Client.instance.getModuleManager() == null) return;
        Aura aura = Client.instance.getModuleManager().getModule(Aura.class);
        if (aura == null || !aura.isNativeBehaviorActive() || !aura.getRotationMode().is("Advance")) return;
        AuraRotation active = aura.getBlueprint();
        if (!active.program.needsServerPositions) return;
        Entity entity = switch (packet) {
            case EntityS2CPacket move -> move.getEntity(mc.world);
            case EntityPositionS2CPacket position -> mc.world.getEntityById(position.entityId());
            case EntityPositionSyncS2CPacket sync -> mc.world.getEntityById(sync.id());
            case EntitySpawnS2CPacket spawn -> mc.world.getEntityById(spawn.getEntityId());
            default -> null;
        };
        if (entity instanceof LivingEntity living && entity != mc.player) {
            Vec3d pos = living.getTrackedPosition().getPos();
            ServerPositions old = active.positions.get(living);
            active.positions.put(living, old == null || old.current().squaredDistanceTo(pos) > 100
                    ? new ServerPositions(pos, pos, pos) : old.append(pos));
        }
    }

    /** Keep the 23-tick snapshot buffer warm even before a target enters Rotation Range. */
    public void observe() {
        release();
        if (program.needsHistory) program.observe(capture(List.of(), null, 0));
        else program.reset();
    }

    private Target snapshot(LivingEntity entity) {
        Vec3d motion = entity.getEntityPos().subtract(entity.lastX, entity.lastY, entity.lastZ);
        if (motion.lengthSquared() > 9) motion = Vec3d.ZERO;
        Vec3d pos = entity.getTrackedPosition().getPos();
        if (pos.squaredDistanceTo(entity.getEntityPos()) > 100) pos = entity.getEntityPos();
        ServerPositions server = positions.get(entity);
        if (server == null || !pos.equals(server.current())) {
            server = new ServerPositions(pos, pos.subtract(motion.multiply(2)), pos.subtract(motion.multiply(4)));
            if (program.needsServerPositions) positions.put(entity, server);
        }
        return new Target(entity.getId(), entity.getBoundingBox(), entity.getEyePos(), motion, entity.getHealth(),
                entity.getAbsorptionAmount(), entity.age, entity.getArmor(), entity.hurtTime, entity.isOnGround(), entity.isSneaking(),
                server, entity.getHeadYaw(), entity.isUsingItem() && !entity.hasVehicle(), entity.getMovementSpeed());
    }

    private AimFrame capture(List<LivingEntity> targets, LivingEntity previous, double reach) {
        var player = mc.player;
        List<Target> candidates = new ArrayList<>(targets.size());
        Map<Integer, Target> observations = Map.of();
        if (program.needsHistory && Client.instance != null && Client.instance.getTargetManager() != null) {
            observations = new HashMap<>();
            for (LivingEntity entity : Client.instance.getTargetManager().getTargets()) {
                if (entity != player && entity.isAlive()) observations.put(entity.getId(), snapshot(entity));
            }
        }
        for (LivingEntity entity : targets) {
            Target candidate = observations.get(entity.getId());
            candidates.add(candidate == null ? snapshot(entity) : candidate);
        }
        Angle camera = new Angle(player.getYaw(), player.getPitch());
        Angle start = RotationManager.isRotating()
                ? new Angle(RotationManager.currentRotations[0], RotationManager.currentRotations[1]) : camera;
        float sensitivity = mc.options.getMouseSensitivity().getValue().floatValue() * .6f + .2f;
        double step = sensitivity * sensitivity * sensitivity * 8f * .15;
        Angle last = RotationManager.isRotating()
                ? new Angle(RotationManager.lastRotations[0], RotationManager.lastRotations[1])
                : new Angle(player.lastYaw, player.lastPitch);
        var input = player.input.getMovementInput();
        var jump = player.getStatusEffect(StatusEffects.JUMP_BOOST);
        Controls controls = new Controls(player.getBoundingBox(), player.getYaw(), input.x, input.y, player.getMovementSpeed(),
                .42f + (jump == null ? 0 : (jump.getAmplifier() + 1) * .1f), player.isOnGround(), player.isSprinting(),
                player.input.playerInput.jump(), player.input.playerInput.sneak(), player.isUsingItem() && !player.hasVehicle(),
                player.getMainHandStack().getEnchantments().getEnchantments().stream().anyMatch(e -> e.matchesKey(Enchantments.KNOCKBACK)),
                rendered, player.age, player.hurtTime, player instanceof LivingEntityAccessor a ? a.getJumpingCooldown() : 0);
        rendered = 0;
        return new AimFrame(candidates, previous == null ? Integer.MIN_VALUE : previous.getId(),
                player.getEyePos(), player.getVelocity(), start, camera, reach, player.getAttackCooldownProgress(.5f),
                step, AuraRotation::visible, controls, WORLD, last, observations);
    }

    public LivingEntity select(List<LivingEntity> targets, LivingEntity previous, double reach) {
        pending = program.run(capture(targets, previous, reach));
        if (pending != null) {
            for (LivingEntity entity : targets) if (entity.getId() == pending.entityId()) return entity;
        }
        // Release the previous request without restarting clocks driving conditional branches.
        release();
        return null;
    }

    private static final Terrain WORLD = new Terrain() {
        private Entity entity(int id) {
            return id == MotionHistory.PLAYER ? mc.player : mc.world.getEntityById(id);
        }

        @Override public Vec3d collide(int id, Box box, Vec3d move) {
            Entity entity = entity(id);
            return Entity.adjustMovementForCollisions(entity, move, box, mc.world,
                    mc.world.getEntityCollisions(entity, box.stretch(move)));
        }

        @Override public boolean clear(Vec3d eye, Vec3d end, Target t, boolean entities, Visibility fallback) {
            return unobstructed(t, eye, end, entities);
        }

        @Override public List<Trace.Body> bodies(AimFrame frame, double range) {
            return mc.world.getOtherEntities(mc.player, mc.player.getBoundingBox().expand(range + 1),
                            e -> e.canHit() && !e.isSpectator()).stream()
                    .map(e -> new Trace.Body(e.getId(), e.getBoundingBox().expand(.1f), e instanceof LivingEntity)).toList();
        }

        @Override public boolean lookingAtEntity(AimFrame frame) {
            return mc.crosshairTarget != null && mc.crosshairTarget.getType() == HitResult.Type.ENTITY;
        }

        @Override public boolean empty(int id, Box box) {
            return mc.world.isSpaceEmpty(entity(id), box);
        }

        @Override public boolean slime(Vec3d feet) {
            return mc.world.getBlockState(BlockPos.ofFloored(feet.x, feet.y - .2, feet.z)).isOf(Blocks.SLIME_BLOCK);
        }

        @Override public boolean loaded(Vec3d feet) {
            BlockPos block = BlockPos.ofFloored(feet);
            return mc.world.isChunkLoaded(block.getX() >> 4, block.getZ() >> 4);
        }

        @Override public float friction(Vec3d feet) {
            return mc.world.getBlockState(BlockPos.ofFloored(feet).down()).getBlock().getSlipperiness();
        }
    };

    private static boolean visible(Target target, Vec3d point, boolean checkEntities) {
        Vec3d eye = mc.player.getEyePos();
        return unobstructed(target, eye, target.box().raycast(eye, point).orElse(point), checkEntities);
    }

    private static boolean unobstructed(Target target, Vec3d eye, Vec3d point, boolean checkEntities) {
        if (mc.world.raycast(new RaycastContext(eye, point, RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE, mc.player)).getType() != HitResult.Type.MISS) return false;
        if (!checkEntities) return true;
        return mc.world.getOtherEntities(mc.player, new Box(eye, point).expand(.1),
                e -> e.getId() != target.id() && e.canHit() && !e.isSpectator()).stream()
                .noneMatch(e -> e.getBoundingBox().expand(.1f).raycast(eye, point).isPresent());
    }

    public void renderPredictions(Render3DEvent event) {
        if (rendered < 256) rendered++;
        if (mc.player == null || pending == null) return;
        float tick = event.getTickDelta();
        for (var projection : program.debug()) {
            Vec3d target = projection.from().lerp(projection.to(), tick);
            Vec3d player = projection.playerFrom().lerp(projection.playerTo(), tick);
            Box body = mc.player.getBoundingBox().offset(player.subtract(mc.player.getEntityPos())).expand(.1f);
            Render3D.drawBox(event, projection.target().at(target, true), Color.RED, false, true, 3);
            Render3D.drawBox(event, body, Color.BLUE, false, true, 3);
        }
    }

    public float[] rotations(LivingEntity target) {
        return pending != null && pending.entityId() == target.getId() ? pending.angle().array() : null;
    }

    public void submit(RotationRequestEvent event, String owner, LivingEntity target) {
        if (pending == null || target.getId() != pending.entityId()) return;
        request = pending.request(owner);
        event.submit(request);
    }
}
