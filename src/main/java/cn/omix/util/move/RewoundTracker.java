package cn.omix.util.move;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.LivingUpdateEvent;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.StrafeEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.util.IMinecraft;
import cn.omix.util.network.GameConnectionContext;
import cn.omix.util.player.MovementUtil;
import net.minecraft.entity.EntityType;
import net.minecraft.item.Items;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.network.packet.s2c.play.*;

import java.util.Arrays;

/** Flight and Speed share the same movement samples and three-second window, even across toggles. */
public final class RewoundTracker implements IMinecraft {
    private final RewoundGame game = new RewoundGame();
    private final long[] sent = new long[795];
    private int nextSent;
    private long activeUntil;
    private long pearlUntil;
    private long pearlSpawnUntil;
    private long respawnUntil;
    private boolean pearlSpawned;
    private double lastGroundY;
    private double lastDistance;
    private StrafeEvent strafe;

    public RewoundTracker() {
        RewoundGame.register();
    }

    public static long now() { return net.minecraft.util.Util.getMeasuringTimeMs(); }
    public double lastDistance() { return lastDistance; }
    public double lastGroundY() { return lastGroundY; }
    public boolean isBedWars() { return game.isBedWars(); }
    public boolean canSelfDamage() { return game.canSelfDamage(now()); }
    public boolean active() { return activeUntil > now(); }
    public void activate() { activeUntil = now() + 3000; }
    public float progress() { return Math.clamp(1F - (activeUntil - now()) / 3000F, 0F, 1F); }
    public boolean canBoostSpeed() { return activeUntil - now() > 70L + latency(); }

    private int latency() {
        var entry = mc.player.networkHandler.getPlayerListEntry(mc.player.getUuid());
        return entry == null ? 0 : Math.max(0, entry.getLatency());
    }

    @EventTarget
    private void onWorld(WorldEvent event) {
        if (event.getWorld() == null) game.reset();
        Arrays.fill(sent, 0);
        nextSent = 0;
        activeUntil = pearlUntil = pearlSpawnUntil = respawnUntil = 0;
        pearlSpawned = false;
        lastGroundY = lastDistance = 0;
        strafe = null;
    }

    @EventTarget
    private void onLivingUpdate(LivingUpdateEvent event) {
        strafe = null;
    }

    @EventTarget
    private void onStrafe(StrafeEvent event) {
        // Move runs after the remaining listeners have resolved yaw and cancellation.
        strafe = event;
    }

    public boolean strafeCancelled() { return strafe != null && strafe.isCancelled(); }

    public double direction() {
        if (strafe == null) return MovementUtil.getDirection();
        var input = mc.player.input.getMovementInput();
        return MovementUtil.getDirection(strafe.getYaw(), input.y, input.x);
    }

    @EventTarget
    @EventPriority(0)
    private void onMotion(MotionEvent event) {
        if (mc.player == null || !event.isPre()) return;
        double dx = mc.player.getX() - mc.player.lastX;
        double dz = mc.player.getZ() - mc.player.lastZ;
        lastDistance = Math.sqrt(dx * dx + dz * dz);
        if (mc.player.isOnGround()) lastGroundY = mc.player.getY();
    }

    @EventTarget
    @EventPriority(Integer.MAX_VALUE)
    private void onPacket(PacketEvent event) {
        if (event.getType() != PacketEvent.Type.Send || event.isCancelled() || mc.player == null || !mc.isOnThread()) return;
        recordSend(now());
        if (event.getPacket() instanceof PlayerInteractItemC2SPacket use
                && mc.player.getStackInHand(use.getHand()).isOf(Items.ENDER_PEARL)) {
            pearlThrown();
        }
    }

    public void pearlThrown() {
        long expected = now() + latency();
        pearlSpawnUntil = expected + 70;
        pearlUntil = expected + 500;
        pearlSpawned = false;
    }

    private void recordSend(long time) {
        sent[nextSent] = time;
        nextSent = (nextSent + 1) % sent.length;
    }

    /** Silent position packets bypass the normal outgoing listener. Reserve their whole burst first. */
    public boolean reserveDamagePackets(int count) {
        if (count <= 0 || count >= sent.length) return false;
        long now = now();
        long oldest = sent[(nextSent + count) % sent.length];
        if (oldest != 0 && now - oldest < 1000) return false;
        for (int i = 0; i < count; i++) recordSend(now);
        return true;
    }

    /** Called on the client thread, in packet order, before vanilla applies the packet. */
    public boolean receive(Packet<?> packet) {
        if (packet instanceof CustomPayloadS2CPacket payload && payload.payload() instanceof RewoundGame.Message message) {
            game.receive(GameConnectionContext.serverAddress(mc), message, now());
            return true;
        }
        if (mc.player == null) return false;
        if (packet instanceof PlayerPositionLookS2CPacket) {
            long now = now();
            if ((pearlSpawned && now < pearlUntil) || now < respawnUntil) activate();
            pearlSpawned = false;
            respawnUntil = 0;
        } else if (packet instanceof EntitySpawnS2CPacket spawn && spawn.getEntityType() == EntityType.ENDER_PEARL
                && now() < pearlSpawnUntil && (spawn.getEntityData() == 0 || spawn.getEntityData() == mc.player.getId())) {
            pearlSpawned = true;
        } else if (packet instanceof ExplosionS2CPacket explosion
                && explosion.playerKnockback().filter(v -> v.length() > 0.05).isPresent()) {
            activate();
        } else if (packet instanceof PlayerAbilitiesS2CPacket abilities && game.inGame()
                && mc.player.getAbilities().allowFlying && !abilities.allowFlying()) {
            respawnUntil = now() + 70;
        }
        return false;
    }
}
