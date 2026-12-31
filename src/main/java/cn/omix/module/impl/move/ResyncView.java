package cn.omix.module.impl.move;

import cn.omix.Client;
import cn.omix.module.impl.player.Freecam;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;

import java.util.Arrays;

/** Per-activation render history. Only sample real positions, never the probe coordinates. */
public final class ResyncView {
    // Leave headroom above the eight-block boost limit, but never pan across a teleport.
    private static final double MAX_STEP_SQUARED = 12.0 * 12.0;
    private final Vec3d[] samples = new Vec3d[4];
    private int next, lastAge;
    private Vec3d lastPosition, average, start, control, end;

    void reset() {
        lastPosition = null;
    }

    boolean hasSample(Entity entity) {
        return lastAge == entity.age && entity.getEntityPos().equals(lastPosition);
    }

    /** A linear render segment keeps vanilla horizontal movement and follows raised surfaces. */
    void tickGround(Vec3d previous, Vec3d pos, int age, double drop) {
        start = age == lastAge + 1 && previous.equals(lastPosition) ? end : previous;
        end = pos.subtract(0, drop, 0);
        control = null;
        lastPosition = pos;
        lastAge = age;
    }

    void tick(Vec3d pos, int age, boolean holding) {
        if (lastPosition != null) {
            if (age == lastAge) return;
            if (age != lastAge + 1 || pos.squaredDistanceTo(lastPosition) > MAX_STEP_SQUARED) reset();
        }
        if (lastPosition == null) {
            if (!holding) return;
            Arrays.fill(samples, pos);
            average = end = pos;
        }

        lastAge = age;
        lastPosition = pos;
        samples[next] = pos;
        next = (next + 1) % samples.length;

        // Spread a burst across the held ticks. Adjacent quadratic segments meet
        // halfway between their control points, sharing both position and velocity.
        start = end;
        control = average;
        Vec3d sum = Vec3d.ZERO;
        for (Vec3d sample : samples) sum = sum.add(sample);
        average = sum.multiply(1.0 / samples.length);
        end = control.lerp(average, 0.5);
    }

    public static Vec3d position(Entity entity, float tickProgress) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (entity != mc.player || entity != mc.getCameraEntity() || Freecam.isActive()) return null;
        Client client = Client.instance;
        if (client == null || client.getModuleManager() == null) return null;
        Fly fly = client.getModuleManager().getModule(Fly.class);
        ResyncView view = fly == null ? null : fly.resyncView();
        if (view == null) {
            Speed speed = client.getModuleManager().getModule(Speed.class);
            view = speed == null ? null : speed.resyncView();
        }
        return view == null ? null : view.interpolate(entity.getEntityPos(), entity.age, tickProgress);
    }

    Vec3d interpolate(Vec3d pos, int age, float tickProgress) {
        if (age != lastAge || !pos.equals(lastPosition)) return null;
        double t = Math.clamp(tickProgress, 0.0F, 1.0F);
        if (control == null) return start.lerp(end, t);
        return start.lerp(control, t).lerp(control.lerp(end, t), t);
    }
}
