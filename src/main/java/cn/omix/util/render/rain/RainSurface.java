package cn.omix.util.render.rain;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;

import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

import static org.lwjgl.opengl.GL33.*;

/** NeoRaven's wet film and impact rings advance on client ticks, independently of frame rate. */
public final class RainSurface {
    private static final int STEPS = 12;
    private static final int DROPS = 8;
    private final Map<PlayerEntity, Footfall> players = new WeakHashMap<>();
    private final Ring[] rings = new Ring[STEPS + DROPS];
    private final float[] positions = new float[rings.length * 4];
    private final float[] amplitudes = new float[rings.length];
    private int stepIndex, dropIndex, tick;
    private float wetness;
    private ClientWorld world;

    private record Ring(double x, double y, double z, int start, float radius) {}

    private static final class Footfall {
        double x, z, distance;
        boolean grounded;

        Footfall(PlayerEntity player) {
            x = player.getX();
            z = player.getZ();
            grounded = player.isOnGround();
        }
    }

    public void clear() {
        if (world == null) return;
        world = null;
        players.clear();
        Arrays.fill(rings, null);
        wetness = 0;
        stepIndex = dropIndex = tick = 0;
    }

    public boolean wet() {
        return wetness > .001F;
    }

    public void tick(ClientWorld current, Entity camera) {
        float rain = current.getRainGradient(1);
        if (current != world) {
            clear();
            world = current;
            wetness = rain;
        }
        tick++;
        wetness = rain > wetness ? Math.min(rain, wetness + .008F) : Math.max(rain, wetness - .0025F);
        if (!wet()) {
            if (!players.isEmpty()) players.clear();
            return;
        }
        if (camera == null) return;
        for (PlayerEntity player : world.getPlayers()) {
            if (player.isSpectator() || player.isInvisible() || player.squaredDistanceTo(camera) > 32 * 32) {
                players.remove(player);
                continue;
            }
            Footfall foot = players.computeIfAbsent(player, Footfall::new);
            double dx = player.getX() - foot.x;
            double dz = player.getZ() - foot.z;
            double stride = Math.sqrt(dx * dx + dz * dz);
            if (!player.isOnGround() || stride > 2) {
                foot.distance = 0;
            } else {
                foot.distance += stride;
                if (!foot.grounded || foot.distance >= 1.45) {
                    float radius = !foot.grounded ? 1.65F : player.isSprinting() ? 1.1F : .82F;
                    rings[stepIndex] = new Ring(player.getX(), player.getY(), player.getZ(), tick, radius);
                    stepIndex = (stepIndex + 1) % STEPS;
                    foot.distance = 0;
                }
            }
            foot.x = player.getX();
            foot.z = player.getZ();
            foot.grounded = player.isOnGround();
        }
    }

    public void splash(ClientWorld source, double x, double y, double z) {
        // White Drizzle sampled a quarter of vanilla impacts before RainSurface sampled 3%.
        if (source != world || !wet() || Math.random() >= .25 * .03) return;
        rings[STEPS + dropIndex] = new Ring(x, y, z, tick, .38F);
        dropIndex = (dropIndex + 1) % DROPS;
    }

    void upload(int program, double eyeX, double eyeY, double eyeZ, float partial) {
        int count = 0;
        for (Ring ring : rings) {
            if (ring == null) continue;
            float age = (tick - ring.start + partial) / (ring.radius < .5F ? 10 : 18);
            if (age < 0 || age >= 1) continue;
            positions[count * 4] = (float) (ring.x - eyeX);
            positions[count * 4 + 1] = (float) (ring.y - eyeY);
            positions[count * 4 + 2] = (float) (ring.z - eyeZ);
            positions[count * 4 + 3] = ring.radius * age;
            amplitudes[count++] = ring.radius * (1 - age) * (1 - age);
        }
        if (count > 0) {
            glUniform4fv(glGetUniformLocation(program, "uRing[0]"), positions);
            glUniform1fv(glGetUniformLocation(program, "uAmplitude[0]"), amplitudes);
        }
        glUniform1i(glGetUniformLocation(program, "uRingCount"), count);
        glUniform1f(glGetUniformLocation(program, "uWetness"), wetness);
    }
}
