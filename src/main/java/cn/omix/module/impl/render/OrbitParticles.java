package cn.omix.module.impl.render;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.PacketLogEvent;
import cn.omix.event.impl.Render3DEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ColorValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.render.orbit.OrbitMotion;
import cn.omix.util.render.orbit.OrbitParticleRenderer;
import injection.accessor.PlayerInteractEntityC2SPacketAccessor;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.item.ItemRenderState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.awt.Color;
import java.util.concurrent.ThreadLocalRandom;

/** Port of NeoRaven's WeaponWispsModule, WispMotion and WeaponWispRenderer (a9b6fcc5). */
public final class OrbitParticles extends Module {
    private static final long SWORD_HOME = 1, PLAYER_HOME = 2;
    private static final long MAX_HAND_AGE = 250_000_000L;

    private final BoolValue followTheme = new BoolValue("Follow theme", true);
    private final ColorValue color = new ColorValue("Color", new Color(180, 196, 255), () -> !followTheme.getValue());
    private final NumberValue size = new NumberValue("Size", 0.075, 0.03, 0.18, 0.005).withSuffix(" m");
    private final NumberValue heldRadius = new NumberValue("Held radius", 0.8, 0.3, 1.8, 0.05).withSuffix(" m");
    private final NumberValue attackRadius = new NumberValue("Attack radius", 0.8, 0.3, 1.8, 0.05).withSuffix(" m");
    private final NumberValue speed = new NumberValue("Speed", 1, 0.25, 3, 0.05);
    private final NumberValue trail = new NumberValue("Trail length", 0.45, 0.1, 1, 0.05).withSuffix(" s");
    private final NumberValue attackDuration = new NumberValue("Attack duration", 1.8, 0.5, 4, 0.1).withSuffix(" s");

    private final OrbitMotion motion = new OrbitMotion();
    private final OrbitParticleRenderer renderer = new OrbitParticleRenderer();
    private ClientWorld world;
    private ClientPlayerEntity owner;
    private LivingEntity target;
    private Vec3d previousOwner;
    private Vec3d[] handHome;
    private long began, attackUntil, handTime, driftSeed;
    private boolean drawInHand, bladeCaptured;

    public OrbitParticles() {
        super("Orbit Particles", Category.Render);
    }

    @Override
    public void onEnable() {
        reset();
    }

    @Override
    public void onDisable() {
        reset();
        mc.execute(renderer::close);
    }

    @EventTarget
    private void onWorld(WorldEvent event) {
        reset();
    }

    private void reset() {
        motion.clear();
        world = null;
        owner = null;
        target = null;
        previousOwner = null;
        handHome = null;
        drawInHand = bladeCaptured = false;
        attackUntil = handTime = 0;
        began = System.nanoTime();
        driftSeed = ThreadLocalRandom.current().nextLong();
    }

    private boolean ready() {
        if (world != mc.world || owner != mc.player) {
            reset();
            world = mc.world;
            owner = mc.player;
        }
        return world != null && owner != null && owner.isAlive() && !owner.isSpectator();
    }

    private boolean firstPersonSword() {
        return mc.options.getPerspective().isFirstPerson() && mc.getCameraEntity() == owner
                && owner.getMainHandStack().isIn(ItemTags.SWORDS);
    }

    private int tint() {
        return followTheme.getValue() ? getModule(HUD.class).getColor() : color.getValue().getRGB();
    }

    private float fade(long now) {
        return (float) Math.min(1, (now - began) / 180_000_000.0);
    }

    // Observe the final outgoing decision, including delayed sends, without modifying the packet.
    @EventTarget
    private void onPacket(PacketLogEvent event) {
        if (event.isPacketCancelled() || event.getDirection() != PacketEvent.Type.Send
                || !(event.getPacket() instanceof PlayerInteractEntityC2SPacket packet)) return;
        ClientWorld sentWorld = mc.world;
        mc.execute(() -> {
            if (!isNativeBehaviorActive() || sentWorld != mc.world || !ready()
                    || owner.networkHandler.getConnection() != event.getConnection()
                    || !owner.getMainHandStack().isIn(ItemTags.SWORDS)) return;
            packet.handle(new PlayerInteractEntityC2SPacket.Handler() {
                public void interact(Hand hand) {}
                public void interactAt(Hand hand, Vec3d pos) {}
                public void attack() {
                    Entity entity = world.getEntityById(((PlayerInteractEntityC2SPacketAccessor) packet).omix$getEntityId());
                    if (entity instanceof LivingEntity living && living != owner && living.isAlive()) {
                        target = living;
                        attackUntil = System.nanoTime() + (long) (attackDuration.getValue() * 1e9);
                    }
                }
            });
        });
    }

    @EventTarget
    @EventPriority(20)
    private void renderWorld(Render3DEvent event) {
        drawInHand = bladeCaptured = false;
        if (!ready()) {
            motion.clear();
            target = null;
            handHome = null;
            return;
        }
        if (mc.isPaused()) return;
        Vec3d player = owner.getLerpedPos(event.getTickDelta());
        if (previousOwner != null && player.squaredDistanceTo(previousOwner) > 12 * 12) {
            reset();
            world = mc.world;
            owner = mc.player;
        }
        previousOwner = player;
        renderer.captureWorld(event);
        long now = System.nanoTime();
        double seconds = (now - began) / 1e9;
        if (target != null && (!owner.getMainHandStack().isIn(ItemTags.SWORDS) || now >= attackUntil
                || target.getEntityWorld() != world || !target.isAlive() || owner.squaredDistanceTo(target) > 24 * 24)) {
            target = null;
            driftSeed = ThreadLocalRandom.current().nextLong();
        }
        if (!firstPersonSword()) handHome = null;
        boolean useSword = target == null && handHome != null && now - handTime < MAX_HAND_AGE;
        long key;
        Vec3d[] destination;
        if (target != null) {
            key = ((long) target.getId() << 2) | 3;
            Vec3d center = target.getLerpedPos(event.getTickDelta());
            double radius = Math.max(.4, target.getWidth() * 1.35) * attackRadius.getValue() / .8;
            destination = new Vec3d[OrbitMotion.COUNT];
            for (int i = 0; i < destination.length; i++) {
                destination[i] = center.add(OrbitMotion.strike(i, seconds, speed.getValue(), radius, target.getHeight()));
            }
        } else if (useSword) {
            key = SWORD_HOME;
            if (motion.settledAt(key, now)) {
                drawInHand = true;
                return;
            }
            Vec3d[] mapped = renderer.mapHand(seconds, speed.getValue(), heldRadius.getValue() / .8, driftSeed);
            if (mapped != null) handHome = mapped;
            destination = handHome;
        } else {
            key = PLAYER_HOME;
            destination = new Vec3d[OrbitMotion.COUNT];
            for (int i = 0; i < destination.length; i++) {
                destination[i] = player.add(OrbitMotion.home(i, seconds, speed.getValue(), heldRadius.getValue(), owner.getHeight()));
            }
        }
        motion.update(now, key, destination, trail.getValue());
        if (useSword && motion.settledAt(key, now)) {
            drawInHand = true;
            return;
        }
        double drawSize = size.getValue();
        if (useSword) drawSize += (renderer.handWorldSize(drawSize) - drawSize) * motion.progress(now);
        boolean crossBody = target != null && owner.canSee(target);
        renderer.drawWorld(motion, now, trail.getValue(), drawSize, tint(), fade(now), crossBody);
    }

    public void captureBlade(ItemStack stack, Matrix4f item, ItemRenderState model) {
        if (!isNativeBehaviorActive() || !ready() || mc.isPaused() || !firstPersonSword()
                || !stack.isIn(ItemTags.SWORDS) || model.isEmpty()) return;
        renderer.captureBlade(item, model);
        bladeCaptured = true;
    }

    // The held item is queued first. Draw after its buffers flush and the camera rotation is popped.
    public void renderHand(float fov) {
        if (!bladeCaptured || !isNativeBehaviorActive()) return;
        bladeCaptured = false;
        long now = System.nanoTime();
        renderer.captureHandProjection(fov);
        Vec3d[] mapped = renderer.mapHand((now - began) / 1e9, speed.getValue(), heldRadius.getValue() / .8, driftSeed);
        if (mapped == null) return;
        handHome = mapped;
        handTime = now;
        if (target != null || !drawInHand) return;
        motion.update(now, SWORD_HOME, handHome, trail.getValue());
        renderer.drawHand(motion, now, trail.getValue(), size.getValue(), tint(), fade(now));
    }
}
