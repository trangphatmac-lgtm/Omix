package cn.omix.module.impl.world.scaffoldx;

import cn.omix.event.impl.RotationRequestEvent;
import cn.omix.management.RotationManager;
import cn.omix.management.movement.MovementCorrection;
import cn.omix.management.rotation.RotationRequest;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.module.value.impl.RangeValue;
import cn.omix.util.IMinecraft;
import net.minecraft.util.math.MathHelper;

import java.util.concurrent.ThreadLocalRandom;

final class ScaffoldRotation implements IMinecraft {
    private final ScaffoldX settings;
    private RotationRequest request;
    private Aim goal;
    private int hold;
    private int lastVariance;

    ScaffoldRotation(ScaffoldX settings) {
        this.settings = settings;
    }

    static int ticks(RangeValue range) {
        return ThreadLocalRandom.current().nextInt(Math.round(range.getLower()), Math.round(range.getUpper()) + 1);
    }

    static float sample(RangeValue range) {
        return range.getLower() + ThreadLocalRandom.current().nextFloat() * (range.getUpper() - range.getLower());
    }

    void release() {
        RotationManager.release(request);
        request = null;
        goal = null;
        hold = 0;
    }

    boolean requested() { return request != null; }

    private MovementCorrection correction() {
        return switch (settings.correction.getValue()) {
            case "Silent" -> MovementCorrection.Silent;
            case "Strict" -> MovementCorrection.Strict;
            default -> MovementCorrection.None;
        };
    }

    void submit(RotationRequestEvent event, Aim target, Placement placement, BridgePath path, float keepYSpeed, boolean rescuing) {
        Aim start = RotationManager.isRotating()
                ? new Aim(RotationManager.currentRotations[0], RotationManager.currentRotations[1]) : Aim.camera();
        boolean changeLook = settings.correction.is("Change look");
        if (target != null) {
            goal = target;
            hold = changeLook ? 0 : settings.resetTicks.getValue().intValue() - 1;
        } else if (goal == null || changeLook) {
            release();
            return;
        } else if (hold > 0) {
            hold--;
        } else {
            goal = Aim.camera();
        }
        Aim result;
        if (settings.sprintBridge() || (rescuing && placement != null)) {
            result = goal;
        } else {
            if (settings.clutch.getValue() && path.moving && Aim.sent().distance(goal) > 1
                    && path.nearEdge(settings.clutchDistance.getValue())) {
                float speed = settings.clutchSpeed.getValue();
                result = start.toward(goal, speed, speed);
            } else if (settings.keepY()) {
                result = start.toward(goal, keepYSpeed, 39);
            } else if (settings.smoothing.is("Acceleration")) {
                result = accelerate(start, goal, placement);
            } else {
                result = linear(start, goal, false);
            }
            result = normalize(start, result);
        }
        if (target == null && hold == 0 && result.distance(Aim.camera()) <= settings.threshold.getValue()) {
            release();
            return;
        }
        request = RotationRequest.builder(settings.getName(), new float[]{result.yaw(), result.pitch()}, 600)
                .instant(true).silent(!changeLook).continuousYaw(true).movementCorrection(correction()).build();
        event.submit(request);
    }

    private Aim normalize(Aim start, Aim target) {
        double sensitivity = mc.options.getMouseSensitivity().getValue() * .6 + .2;
        double step = sensitivity * sensitivity * sensitivity * 1.2;
        float variance = settings.variance.getValue();
        int extra = 0;
        if (variance > 0) {
            int bound = Math.max(1, (int) (variance / step));
            if (bound == 1) extra = lastVariance > 0 ? -1 : 1;
            else {
                do {
                    extra = ThreadLocalRandom.current().nextInt(-bound, bound + 1);
                } while (extra == 0 || extra == lastVariance);
            }
            lastVariance = extra;
        }
        double yaw = Math.round(MathHelper.wrapDegrees(target.yaw() - start.yaw()) / step) + extra;
        double pitch = Math.round((target.pitch() - start.pitch()) / step);
        return new Aim(start.yaw() + (float) (yaw * step),
                MathHelper.clamp(start.pitch() + (float) (pitch * step), -90, 90));
    }

    private static float sigmoid(float distance, float sharpness, float halfSpeed) {
        return (float) (1 / (1 + Math.exp(-sharpness * (distance / 120F - halfSpeed))));
    }

    private Aim linear(Aim start, Aim target, boolean estimating) {
        boolean sigmoid = settings.smoothing.is("Sigmoid");
        RangeValue horizontal = sigmoid ? settings.sigmoidHorizontal : settings.horizontal;
        RangeValue vertical = sigmoid ? settings.sigmoidVertical : settings.vertical;
        float scale = sigmoid ? sigmoid(Math.min(180, start.distance(target)), settings.sharpness.getValue(),
                settings.halfSpeed.getValue()) : 1;
        return start.toward(target, scale * (estimating ? horizontal.getLower() : sample(horizontal)),
                scale * (estimating ? vertical.getLower() : sample(vertical)));
    }

    private Aim accelerate(Aim start, Aim target, Placement placement) {
        float[] previous = RotationManager.lastRotations;
        float yawVelocity = previous == null ? 0 : MathHelper.wrapDegrees(start.yaw() - previous[0]);
        float pitchVelocity = previous == null ? 0 : start.pitch() - previous[1];
        float factor = settings.deceleration.getValue() ? sigmoid(start.distance(target),
                settings.decelSharpness.getValue(), settings.decelHalf.getValue()) : 1;
        // Scaffold targets block faces. Use the interaction distance and crosshair hit for dynamic acceleration.
        boolean dynamic = settings.dynamic.getValue() && placement != null;
        boolean over = dynamic && placement.matches(start.trace(mc.player.getBlockInteractionRange()));
        float bias = dynamic ? (float) mc.player.getEyePos().distanceTo(placement.point()) * settings.distanceFactor.getValue() : 0;
        float yaw = axis(MathHelper.wrapDegrees(target.yaw() - start.yaw()), yawVelocity,
                over ? settings.crossYaw : settings.yawAcceleration, bias, factor,
                settings.yawError.getValue(), settings.yawConstant.getValue());
        float pitch = axis(target.pitch() - start.pitch(), pitchVelocity,
                over ? settings.crossPitch : settings.pitchAcceleration, bias, factor,
                settings.pitchError.getValue(), settings.pitchConstant.getValue());
        return new Aim(start.yaw() + yaw, start.pitch() + pitch);
    }

    private float axis(float delta, float velocity, RangeValue limit, float bias, float factor, float relative, float constant) {
        float change = MathHelper.clamp(MathHelper.wrapDegrees(delta - velocity),
                -sample(limit) + bias, sample(limit) + bias) * factor;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (settings.accelerationError.getValue()) change *= 1 + random.nextFloat(-relative, relative);
        if (settings.constantError.getValue()) change += random.nextFloat(-constant, constant);
        return velocity + change;
    }

    int remainingTicks(Aim target) {
        Aim start = Aim.sent();
        if (settings.clutch.getValue()) {
            return (int) Math.ceil(Math.min(180, start.distance(target)) / settings.clutchSpeed.getValue());
        }
        if (settings.smoothing.is("Acceleration")) {
            Aim next = accelerate(start, target, null);
            return Math.min(80, (int) (start.distance(target) / Math.max(.001F, start.distance(next))));
        }
        for (int ticks = 0; ticks < 80; ticks++) {
            start = linear(start, target, true);
            if (start.distance(target) <= 2) return ticks;
        }
        return 80;
    }
}
