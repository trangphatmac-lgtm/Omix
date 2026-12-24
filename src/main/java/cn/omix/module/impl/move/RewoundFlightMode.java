package cn.omix.module.impl.move;

import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.HandleInputEvent;
import cn.omix.event.impl.MotionEvent;
import cn.omix.event.impl.MoveEvent;
import cn.omix.event.impl.PlayerUpdateEvent;
import cn.omix.event.impl.Render2DEvent;
import cn.omix.event.impl.RotationRequestEvent;
import cn.omix.management.RotationManager;
import cn.omix.management.rotation.RotationRequest;
import cn.omix.util.IMinecraft;
import cn.omix.util.Util;
import cn.omix.util.misc.TimerSpeedUtil;
import cn.omix.util.move.RewoundMovement;
import cn.omix.util.move.RewoundTracker;
import cn.omix.util.network.PacketUtil;
import cn.omix.util.player.MovementUtil;
import cn.omix.util.player.RayCastUtil;
import injection.accessor.ClientPlayerEntityAccessor;
import injection.accessor.ClientPlayerInteractionManagerAccessor;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityStatusS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;

import java.util.concurrent.ThreadLocalRandom;

import static cn.omix.util.move.RewoundTracker.now;

/** One activation of Openadjust's Rewound flight. The LiquidBounce NCP modes have separate state. */
final class RewoundFlightMode implements IMinecraft {
    private enum State { DAMAGE, DROP, PEARL, FIREBALL, HOVER, DISABLER }

    private final Fly fly;
    private final RewoundTracker tracker = instance.getRewoundTracker();
    private final ClientPlayerEntity player = mc.player;
    private State state;
    private int stage;
    private int groundTicks;
    private double speed;
    private boolean waitingForDamage;
    private long boostStart = -1;
    private long dropStart;
    private long hoverStart = -1;
    private boolean blinking;
    private int projectileSlot;
    private boolean thrown;
    private RotationRequest aim;

    RewoundFlightMode(Fly fly) {
        this.fly = fly;
    }

    void start() {
        if (player == null || mc.world == null) return;
        if (fly.rewoundDisabler.getValue()) {
            if (tracker.active()) {
                state = State.DISABLER;
                return;
            }
            if (!player.isOnGround() && fly.rewoundPacket.getValue() && !MovementUtil.isMoving()
                    && (player.fallDistance < 4 || !fly.rewoundDrop.getValue())) {
                state = State.HOVER;
                return;
            }
            if (fly.rewoundPearl.getValue() && selectProjectile(Items.ENDER_PEARL, State.PEARL)) return;
            if (fly.rewoundFireball.getValue() && tracker.isBedWars()
                    && selectProjectile(Items.FIRE_CHARGE, State.FIREBALL)) return;
        }
        if (player.isOnGround()) {
            state = State.DAMAGE;
        } else if (fly.rewoundDrop.getValue() && player.fallDistance > 4) {
            state = State.DROP;
            dropStart = now();
        }
    }

    void stop() {
        TimerSpeedUtil.clearTemporaryOverride(this);
        RotationManager.release(aim);
        setBlinking(false);
        if (player != null && player == mc.player && MovementUtil.getSpeed() > RewoundMovement.baseSpeed()) {
            player.setVelocity(0.0, state == State.DISABLER ? 0.0 : player.getVelocity().y, 0.0);
        }
    }

    @EventTarget
    public void onPlayerUpdate(PlayerUpdateEvent event) {
        if (state == null || player != mc.player || !player.isAlive()) fly.setEnabled(false);
    }

    private boolean selectProjectile(Item item, State next) {
        var inventory = player.getInventory();
        for (int offset = 0; offset < 9; offset++) {
            int slot = (inventory.getSelectedSlot() + offset) % 9;
            if (!inventory.getStack(slot).isOf(item)) continue;
            projectileSlot = slot;
            state = next;
            return true;
        }
        return false;
    }

    private boolean aiming() {
        return !thrown && (state == State.PEARL || state == State.FIREBALL);
    }

    @EventTarget
    public void onRotationRequest(RotationRequestEvent event) {
        if (!aiming() || mc.player != player) return;
        aim = RotationRequest.builder(fly.getName(), new float[]{player.getYaw(), 90F}, 1200)
                .speed(0).silent(true).build();
        event.submit(aim);
    }

    @EventTarget
    public void onInput(HandleInputEvent event) {
        if (!aiming() || player != mc.player || mc.currentScreen != null || mc.interactionManager == null
                || aim == null || RotationManager.getActiveRequest() != aim) return;
        // Wait until the normal movement packet has actually sent the downward rotation.
        var sent = (ClientPlayerEntityAccessor) player;
        if (sent.getLastPitch() != 90F) return;
        var inventory = player.getInventory();
        var stack = inventory.getStack(projectileSlot);
        if (!stack.isOf(state == State.PEARL ? Items.ENDER_PEARL : Items.FIRE_CHARGE)) {
            fly.setEnabled(false);
            return;
        }
        if (player.getItemCooldownManager().isCoolingDown(stack)) return;
        var hit = state == State.FIREBALL
                ? RayCastUtil.raycastBlock(sent.getLastYaw(), 90F, player.getBlockInteractionRange()) : null;
        int slot = inventory.getSelectedSlot();
        float yaw = player.getYaw(), pitch = player.getPitch();
        try {
            inventory.setSelectedSlot(projectileSlot);
            player.setYaw(sent.getLastYaw());
            player.setPitch(90F);
            ActionResult result = hit != null && hit.getType() == HitResult.Type.BLOCK
                    ? mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit) : ActionResult.PASS;
            if (result == ActionResult.PASS) result = mc.interactionManager.interactItem(player, Hand.MAIN_HAND);
            if (result == ActionResult.FAIL) {
                fly.setEnabled(false);
            } else {
                thrown = true;
                // Prediction may already have consumed the last pearl before the use packet is sent.
                if (state == State.PEARL) tracker.pearlThrown();
            }
        } finally {
            inventory.setSelectedSlot(slot);
            player.setYaw(yaw);
            player.setPitch(pitch);
            RotationManager.release(aim);
            ((ClientPlayerInteractionManagerAccessor) mc.interactionManager).omix$syncSelectedSlot();
        }
    }

    @EventTarget
    public void onMotion(MotionEvent event) {
        if (!event.isPre() || event.isCancelled() || state == null || player != mc.player) return;
        if (state == State.DAMAGE) {
            if (stage == 0 && !waitingForDamage && player.isOnGround() && tracker.lastDistance() > 0.0) {
                if (!fly.rewoundDamage.is("None") && tracker.canSelfDamage() && sendDamage()) {
                    if (fly.rewoundDamage.is("Wait")) waitingForDamage = true;
                    else stage = 1;
                } else {
                    stage = 4;
                }
                if (fly.rewoundTimer.getValue()) boostStart = now();
            } else if (stage > 0 && (groundTicks++ & 1) == 0) {
                double offset = 1.0E-9 - ThreadLocalRandom.current().nextDouble() * 9.9999E-10;
                player.setPosition(player.getX(), player.getY() + offset, player.getZ());
            }
        } else if (state == State.HOVER && hoverStart < 0) {
            if (player.getY() - tracker.lastGroundY() < 0.1) {
                sendPosition(0.2, false);
                sendPosition(0.1, false);
                player.setPosition(player.getX(), player.getY() + 0.1, player.getZ());
                event.setY(player.getY());
            }
            hoverStart = now();
            Util.log("Fly Rewound 正在准备起飞");
        }
    }

    private boolean sendDamage() {
        var jump = player.getStatusEffect(StatusEffects.JUMP_BOOST);
        double fall = 3.1 + (jump == null ? 0 : jump.getAmplifier() + 1);
        double step = 0.06249;
        int pairs = (int) Math.ceil(fall / step);
        int count = pairs * 2 + 1;
        if (!tracker.reserveDamagePackets(count)) return false;
        for (int i = 0; i < pairs; i++) {
            sendPosition(step, false);
            sendPosition(0, false);
        }
        sendPosition(0, true);
        TimerSpeedUtil.setTemporaryOverride(this, Math.max(0.8F, 1F - count * 0.001F));
        ((ClientPlayerEntityAccessor) player).omix$setPositionPacketTicks(0);
        return true;
    }

    private void sendPosition(double offset, boolean grounded) {
        PacketUtil.sendPacketNoEvent(new PlayerMoveC2SPacket.PositionAndOnGround(
                player.getX(), player.getY() + offset, player.getZ(), grounded, player.horizontalCollision));
    }

    @EventTarget
    public void onMove(MoveEvent event) {
        if (state == null || event.isCancelled() || event.getType() != MovementType.SELF || player != mc.player) return;
        TimerSpeedUtil.clearTemporaryOverride(this);
        switch (state) {
            case DAMAGE -> moveDamage(event);
            case DROP -> moveDrop(event);
            case HOVER -> move(event, 0, 0);
            case PEARL, FIREBALL -> {
                if (state == State.FIREBALL || !thrown) move(event, 0, event.getY());
            }
            case DISABLER -> {
                if (!tracker.active()) {
                    fly.setEnabled(false);
                    return;
                }
                int vertical = (mc.options.jumpKey.isPressed() ? 1 : 0) - (mc.options.sneakKey.isPressed() ? 1 : 0);
                move(event, fly.rewoundHorizontal.getValue(), vertical * fly.rewoundVertical.getValue());
            }
        }
    }

    private void moveDamage(MoveEvent event) {
        double base = RewoundMovement.baseSpeed();
        double last = tracker.lastDistance();
        double y = 0;
        switch (stage) {
            case 0 -> {
                speed = waitingForDamage ? 0 : base;
                y = event.getY();
            }
            case 1 -> speed = fly.rewoundSpeed.getValue();
            case 2 -> {
                var jump = player.getStatusEffect(StatusEffects.JUMP_BOOST);
                y = (double) 0.42F + (jump == null ? 0 : (jump.getAmplifier() + 1) * 0.1F);
                speed *= 2.145;
            }
            case 3 -> speed = last - (last - base) * 0.66;
            default -> {
                speed = RewoundMovement.calculateFriction(last, base) - 0.00001;
                if (player.isOnGround() && speed > base) {
                    fly.setEnabled(false);
                    return;
                }
            }
        }
        if (!waitingForDamage) speed = player.age < 10 ? base : Math.max(speed, base);
        move(event, speed, y);
        if (stage > 0) {
            if (boostStart >= 0 && now() - boostStart < fly.rewoundTimerDuration.getValue().longValue()) {
                TimerSpeedUtil.setTemporaryOverride(this, fly.rewoundTimerSpeed.getValue());
            }
            stage++;
        }
    }

    private void moveDrop(MoveEvent event) {
        if (player.isOnGround() || now() - dropStart >= 3000 || player.getHealth() < 6F) {
            if (player.getHealth() < 6F) Util.log("Fly Rewound 生命值过低，已停止飞行");
            fly.setEnabled(false);
            return;
        }
        move(event, fly.rewoundDropSpeed.getValue(), 0);
        var feet = player.getBoundingBox();
        setBlinking(RewoundMovement.overVoid(feet) || RewoundMovement.overVoid(feet.offset(event.getX(), 0, event.getZ())));
    }

    private void move(MoveEvent event, double horizontal, double y) {
        double direction = tracker.direction();
        if (!MovementUtil.isMoving()) horizontal = 0;
        double x = -Math.sin(direction) * horizontal;
        double z = Math.cos(direction) * horizontal;
        event.setX(x);
        event.setY(y);
        event.setZ(z);
        player.setVelocity(x, y, z);
    }

    private void setBlinking(boolean next) {
        if (blinking == next) return;
        blinking = next;
        var blink = instance.getPacketManager().getBlink();
        if (next) blink.start(this);
        else blink.dispatch(this);
    }

    boolean blinking() { return blinking; }

    boolean bobbing() {
        return fly.rewoundBobbing.is("Always") || state == State.DAMAGE && fly.rewoundBobbing.is("Normal only");
    }

    void receive(Packet<?> packet) {
        if (state == null || player != mc.player) return;
        if (state == State.DAMAGE && waitingForDamage
                && (packet instanceof EntityDamageS2CPacket damage && damage.entityId() == player.getId()
                || packet instanceof EntityStatusS2CPacket status && status.getStatus() == 2
                && status.getEntity(mc.world) == player)) {
            waitingForDamage = false;
            stage = 1;
        }
        if (packet instanceof PlayerPositionLookS2CPacket) {
            if (state == State.HOVER && hoverStart >= 0) {
                if (now() - hoverStart < 3920) {
                    Util.log("Fly Rewound 悬停准备失败");
                    fly.setEnabled(false);
                    return;
                }
                tracker.activate();
            } else if (state == State.DAMAGE && !(fly.rewoundDisabler.getValue() && tracker.active())) {
                Util.log("Fly Rewound 收到位置纠正，已停止飞行");
                fly.setEnabled(false);
                return;
            }
        }
        if (state != State.DISABLER && fly.rewoundDisabler.getValue() && tracker.active()) {
            RotationManager.release(aim);
            setBlinking(false);
            TimerSpeedUtil.clearTemporaryOverride(this);
            state = State.DISABLER;
            Util.log("Fly Rewound 可飞行 3 秒");
        }
    }

    @EventTarget
    public void onRender2D(Render2DEvent event) {
        float progress;
        if (state == State.HOVER && hoverStart >= 0) progress = Math.min(1F, (now() - hoverStart) / 4250F);
        else if (state == State.DISABLER && fly.rewoundProgress.getValue()) progress = tracker.progress();
        else return;
        int x = mc.getWindow().getScaledWidth() / 2 - 50;
        int y = mc.getWindow().getScaledHeight() / 2 + 30;
        event.getContext().fill(x, y, x + 100, y + 3, 0x99000000);
        event.getContext().fill(x, y, x + Math.round(progress * 100), y + 3, 0xFF65D9FF);
    }
}
