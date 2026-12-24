package cn.omix.util.move;

import cn.omix.util.IMinecraft;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.util.math.Box;

/** Shared Openadjust movement math. Flight applies its extra decay after this calculation. */
public final class RewoundMovement implements IMinecraft {
    private RewoundMovement() {}

    public static double baseSpeed() {
        var effect = mc.player.getStatusEffect(StatusEffects.SPEED);
        return effect == null ? 0.2873 : 0.2873 * (1.0 + 0.2 * (effect.getAmplifier() + 1));
    }

    public static double calculateFriction(double lastDistance, double baseSpeed) {
        return Math.min(
                Math.max(lastDistance - lastDistance / 160.0, lastDistance - (lastDistance - baseSpeed) / 33.3),
                lastDistance - (lastDistance - baseSpeed) * 0.02
        );
    }

    /** Check the entire footprint down to the dimension floor, including negative heights. */
    public static boolean overVoid(Box feet) {
        int bottom = mc.world.getBottomY();
        if (feet.minY <= bottom) return true;
        Box below = new Box(feet.minX, bottom, feet.minZ, feet.maxX, feet.minY, feet.maxZ);
        return !mc.world.getBlockCollisions(mc.player, below).iterator().hasNext();
    }
}
