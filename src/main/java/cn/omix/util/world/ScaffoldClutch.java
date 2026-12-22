package cn.omix.util.world;

import cn.omix.module.Module;
import cn.omix.module.impl.player.Stuck;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.IMinecraft;
import cn.omix.util.player.FallingPlayer;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/** One rescue window per unsupported stretch. The bridge owns placement and Stuck owns the freeze. */
public final class ScaffoldClutch implements IMinecraft {
    private static final double REACH = 4.5;
    private static final double ESSENTIAL_RANGE = 5.0;

    private final Module owner;
    private final NumberValue eyeTicks, heightTicks, groundDistance, stuckTime;
    private final BoolValue onlyEssential;
    private boolean active;
    private boolean timedOut;
    private long startedAt;

    public ScaffoldClutch(Module owner, NumberValue eyeTicks, NumberValue heightTicks,
                          NumberValue groundDistance, NumberValue stuckTime, BoolValue onlyEssential) {
        this.owner = owner;
        this.eyeTicks = eyeTicks;
        this.heightTicks = heightTicks;
        this.groundDistance = groundDistance;
        this.stuckTime = stuckTime;
        this.onlyEssential = onlyEssential;
    }

    public boolean isActive() { return active; }
    public boolean isTimedOut() { return timedOut; }
    public long getStartedAt() { return startedAt; }

    public void update(boolean enabled, BlockPos support) {
        if (!enabled || hasGround()) {
            reset(true);
            return;
        }
        if (timedOut) return;
        if (!active) {
            if (support != null && !predictedDanger(support)) return;
            startedAt = System.nanoTime();
            active = true;
        } else if (System.nanoTime() - startedAt >= (long) (stuckTime.getValue() * 1_000_000_000.0)) {
            reset(true);
            timedOut = true;
        }
    }

    // The wider rescue search may have found a face after the normal bridge search failed.
    public void updateFreeze(Vec3d hit) {
        if (!active) return;
        Stuck stuck = owner.getModule(Stuck.class);
        if (stuck == null) return;
        boolean reachable = hit != null && mc.player.getEyePos().squaredDistanceTo(hit) <= ESSENTIAL_RANGE * ESSENTIAL_RANGE;
        if (!onlyEssential.getValue() || reachable) {
            stuck.beginClutchFreeze(owner);
        } else {
            stuck.endClutchFreeze(owner, true);
        }
    }

    public void reset(boolean restoreStuck) {
        timedOut = false;
        startedAt = 0;
        if (!active) return;
        active = false;
        Stuck stuck = owner.getModule(Stuck.class);
        if (stuck != null) stuck.endClutchFreeze(owner, restoreStuck);
    }

    private boolean predictedDanger(BlockPos support) {
        FallingPlayer eye = new FallingPlayer(mc.player);
        eye.calculate(eyeTicks.getValue().intValue());
        if (eye.getEyePos().squaredDistanceTo(support.toCenterPos()) >= REACH * REACH) return true;
        FallingPlayer height = new FallingPlayer(mc.player);
        height.calculate(heightTicks.getValue().intValue());
        return height.getY() < support.getY();
    }

    private boolean hasGround() {
        Box box = mc.player.getBoundingBox();
        int minX = MathHelper.floor(box.minX + 1.0E-6);
        int maxX = MathHelper.floor(box.maxX - 1.0E-6);
        int minZ = MathHelper.floor(box.minZ + 1.0E-6);
        int maxZ = MathHelper.floor(box.maxZ - 1.0E-6);
        int startY = MathHelper.floor(box.minY - 1.0E-6);
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int y = startY; y >= mc.world.getBottomY() && box.minY - (y + 1.0) <= groundDistance.getValue(); y--) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockState state = mc.world.getBlockState(pos.set(x, y, z));
                    if (!state.isReplaceable() && state.getFluidState().isEmpty()) return true;
                }
            }
        }
        return false;
    }
}
