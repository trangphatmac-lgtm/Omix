package cn.omix.module.impl.world.scaffoldx;

import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.util.IMinecraft;
import injection.accessor.ClientPlayerInteractionManagerAccessor;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.FallingBlock;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;

import java.util.Comparator;

/** The real hotbar selection survives silent placement, including a manual scroll mid-bridge. */
final class ScaffoldInventory implements IMinecraft {
    private final ScaffoldX settings;
    private final ClientPlayerEntity player = mc.player;
    private int original = -1;
    private int selected = -1;
    private int remaining;

    ScaffoldInventory(ScaffoldX settings) {
        this.settings = settings;
    }

    private record Stack(int slot, int count, boolean preferred, boolean solid, float slip, double hardness) {
        double hardnessPenalty() { return hardness >= .8 && hardness <= 2 ? 0 : Math.abs(hardness - 1.7); }
    }

    // Prefer plain building blocks, then use up the smaller of otherwise equivalent stacks.
    private static final Comparator<Stack> ORDER = Comparator.comparing(Stack::preferred)
            .thenComparing(Stack::solid).thenComparingDouble(Stack::slip)
            .thenComparingDouble(stack -> -stack.hardnessPenalty()).thenComparingInt(stack -> -stack.count())
            .thenComparingDouble(stack -> -Math.abs(stack.hardness() - 1.7));

    private static Block usable(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)) return null;
        Block block = item.getBlock();
        if (block instanceof FallingBlock || block == Blocks.TNT || block == Blocks.COBWEB || block == Blocks.NETHER_PORTAL) return null;
        return block.getDefaultState().isFullCube(EmptyBlockView.INSTANCE, BlockPos.ORIGIN) ? block : null;
    }

    int count() {
        if (!settings.autoBlock.getValue()) {
            ItemStack held = player.getMainHandStack();
            return usable(held) == null ? 0 : held.getCount();
        }
        int total = 0;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (usable(stack) != null) total += stack.getCount();
        }
        return total;
    }

    private int bestSlot() {
        Stack best = null;
        int reserve = settings.reserve.getValue().intValue();
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            Block block = usable(stack);
            if (block == null) continue;
            var state = block.getDefaultState();
            boolean preferred = block.getSlipperiness() <= .6F && !state.hasBlockEntity()
                    && block != Blocks.CRAFTING_TABLE && block != Blocks.ENCHANTING_TABLE && block != Blocks.CAULDRON;
            Stack candidate = new Stack(i, stack.getCount(), preferred, state.isSolidBlock(mc.world, BlockPos.ORIGIN),
                    block.getSlipperiness(), state.getHardness(mc.world, BlockPos.ORIGIN));
            if (best == null || (candidate.count > reserve && best.count <= reserve)
                    || (candidate.count > reserve) == (best.count > reserve) && ORDER.compare(candidate, best) > 0) {
                best = candidate;
            }
        }
        return best == null ? -1 : best.slot;
    }

    boolean holding(int serverSlot) {
        return selected >= 0 && selected == serverSlot && original == player.getInventory().getSelectedSlot();
    }

    private boolean continuous() {
        return settings.alwaysHold.getValue() || settings.sprintBridge();
    }

    void tick() {
        if (selected >= 0 && (!settings.autoBlock.getValue() || player.getInventory().getSelectedSlot() != original
                || usable(player.getInventory().getStack(selected)) == null || !continuous() && --remaining <= 0)) {
            release();
        }
        if (settings.autoBlock.getValue() && continuous() && select()) {
            withBlock(null);
        }
    }

    private boolean select() {
        ItemStack held = player.getMainHandStack();
        if (!settings.autoBlock.getValue() || usable(held) != null) {
            release();
            return usable(held) != null;
        }
        int slot = bestSlot();
        if (slot < 0) {
            release();
            return false;
        }
        original = player.getInventory().getSelectedSlot();
        selected = slot;
        remaining = settings.resetDelay.getValue().intValue();
        return true;
    }

    boolean place(BlockHitResult hit) {
        if (!select()) return false;
        try {
            return withBlock(hit);
        } finally {
            if (remaining <= 0 && !continuous()) release();
        }
    }

    // Let vanilla sync its own slot cache and predict the correct stack count. Between
    // interactions only the server slot is held, so all HUD and hand renderers stay native.
    private boolean withBlock(BlockHitResult hit) {
        int previous = player.getInventory().getSelectedSlot();
        int slot = selected;
        if (slot >= 0) player.getInventory().setSelectedSlot(slot);
        try {
            if (hit == null) {
                sync();
                return true;
            }
            return mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit).isAccepted();
        } finally {
            if (slot >= 0 && player.getInventory().getSelectedSlot() == slot) {
                player.getInventory().setSelectedSlot(previous);
            }
        }
    }

    private void sync() {
        if (mc.interactionManager != null) {
            ((ClientPlayerInteractionManagerAccessor) mc.interactionManager).omix$syncSelectedSlot();
        }
    }

    void release() {
        boolean restore = selected >= 0 && player == mc.player && player.getInventory().getSelectedSlot() == original;
        original = selected = -1;
        remaining = 0;
        if (restore) sync();
    }
}
