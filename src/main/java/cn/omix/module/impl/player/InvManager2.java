package cn.omix.module.impl.player;

import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.AttackEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.PlayerPostTickEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.player.NeoRavenItems.Gear;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.player.ClickSlotUtil;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.world.GameMode;
import org.lwjgl.glfw.GLFW;

import java.util.BitSet;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/** NeoRaven's Myau inventory pass. All search indices are PlayerInventory indices. */
public final class InvManager2 extends Module {
    private final NumberValue minDelay = new NumberValue("Min delay", 1, 0, 20, 1);
    private final NumberValue maxDelay = new NumberValue("Max delay", 2, 0, 20, 1);
    private final NumberValue openDelay = new NumberValue("Open delay", 1, 0, 20, 1);
    private final BoolValue autoPause = new BoolValue("Auto Pause", false);
    private final BoolValue autoArmor = new BoolValue("Auto armor", true);
    private final NumberValue autoArmorInterval = new NumberValue("Auto armor interval", 0, 0, 100, 1, autoArmor::getValue);
    private final BoolValue dropTrash = new BoolValue("Drop trash", false);
    private final BoolValue silentSwing = new BoolValue("Silent swing", false);
    private final BoolValue checkDurability = new BoolValue("Check durability", true);
    private final NumberValue swordSlot = new NumberValue("Sword slot", 1, 0, 9, 1);
    private final NumberValue pickaxeSlot = new NumberValue("Pickaxe slot", 3, 0, 9, 1);
    private final NumberValue shovelSlot = new NumberValue("Shovel slot", 4, 0, 9, 1);
    private final NumberValue axeSlot = new NumberValue("Axe slot", 5, 0, 9, 1);
    private final NumberValue blocksSlot = new NumberValue("Blocks slot", 2, 0, 9, 1);
    private final NumberValue blockLimit = new NumberValue("Block limit", 128, 64, 2304, 1, dropTrash::getValue);
    private final NumberValue projectileSlot = new NumberValue("Projectile slot", 7, 0, 9, 1);
    private final NumberValue projectileLimit = new NumberValue("Projectile limit", 64, 16, 2304, 1, dropTrash::getValue);
    private final NumberValue goldAppleSlot = new NumberValue("Gold apple slot", 9, 0, 9, 1);
    private final NumberValue bowSlot = new NumberValue("Bow slot", 8, 0, 9, 1);
    private final BoolValue silentSort = new BoolValue("Silent sort", false);
    private final NumberValue silentDelay = new NumberValue("Silent delay", 2, 0, 20, 1, silentSort::getValue);

    private static final Gear[] ARMOR = {Gear.HELMET, Gear.CHESTPLATE, Gear.LEGGINGS, Gear.BOOTS};
    private static final int SILENT_IDLE_TICKS = 6;
    private static final int SILENT_ACTION_CAP = 40;
    private int actionDelay, openTicks;
    private int lastAttackTick = -1;
    private long lastArmorAction;
    private boolean inventoryOpen, screenWasOpen, silentActive;
    private int silentSettle, silentIdle, silentActions, lastSilentSignature;

    public InvManager2() {
        super("InvManager2", Category.Player);
    }

    public boolean handlesInventory() {
        return isNativeBehaviorActive() && (autoArmor.getValue() || dropTrash.getValue()
                || slot(swordSlot) > 0 || slot(pickaxeSlot) > 0 || slot(shovelSlot) > 0 || slot(axeSlot) > 0
                || slot(blocksSlot) > 0 || slot(projectileSlot) > 0 || slot(goldAppleSlot) > 0 || slot(bowSlot) > 0);
    }

    @Override
    public void onDisable() {
        reset();
    }

    private void reset() {
        actionDelay = openTicks = 0;
        inventoryOpen = screenWasOpen = silentActive = false;
        silentSettle = silentIdle = silentActions = lastSilentSignature = 0;
        lastArmorAction = 0;
        lastAttackTick = -1;
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        reset();
    }

    @EventTarget
    public void onUpdate(PlayerPostTickEvent event) {
        if (mc.player == null || mc.interactionManager == null) return;
        if (autoPause.getValue() && mc.player.isUsingItem()) return;
        if (actionDelay > 0) actionDelay--;
        if (openTicks > 0) openTicks--;
        if (mc.currentScreen != null) screenWasOpen = true;

        if (!(mc.currentScreen instanceof InventoryScreen screen)
                || screen.getScreenHandler() != mc.player.playerScreenHandler
                || mc.player.currentScreenHandler != mc.player.playerScreenHandler) {
            inventoryOpen = false;
            silentTick();
            return;
        }
        if (!inventoryOpen) {
            inventoryOpen = true;
            openTicks = slot(openDelay) + 1;
            lastArmorAction = System.currentTimeMillis();
        }
        if (openTicks == 0 && actionDelay == 0 && validGameMode()) manageInventory();
    }

    private boolean validGameMode() {
        GameMode mode = mc.interactionManager.getCurrentGameMode();
        return mode == GameMode.SURVIVAL || mode == GameMode.ADVENTURE;
    }

    private void silentTick() {
        if (!silentSort.getValue()) {
            silentActive = false;
            return;
        }
        if (mc.currentScreen != null) return;
        if (screenWasOpen) {
            screenWasOpen = false;
            armSilent();
        }
        if (mc.player.currentScreenHandler != mc.player.playerScreenHandler) return;
        if (!silentActive) {
            if (inventorySignature() == lastSilentSignature) return;
            armSilent();
        }
        if (silentSettle > 0) {
            silentSettle--;
            return;
        }
        if (actionDelay > 0) return;
        if (!validGameMode()) {
            endSilent();
        } else if (manageInventory()) {
            silentIdle = 0;
            if (++silentActions >= SILENT_ACTION_CAP) endSilent();
        } else if (++silentIdle >= SILENT_IDLE_TICKS) {
            endSilent();
        }
    }

    private void armSilent() {
        silentActive = true;
        silentIdle = silentActions = 0;
        silentSettle = slot(silentDelay) + 1;
    }

    private void endSilent() {
        silentActive = false;
        lastSilentSignature = inventorySignature();
    }

    private int inventorySignature() {
        int hash = 7;
        for (int i = 0; i < PlayerInventory.OFF_HAND_SLOT; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            hash = hash * 31 + i;
            if (stack.isEmpty()) continue;
            // ItemStack.hashCode includes components (including damage), but omits the count.
            hash = hash * 31 + ItemStack.hashCode(stack);
            hash = hash * 31 + stack.getCount();
        }
        return hash;
    }

    @EventTarget
    public void onPacket(PacketEvent event) {
        if (event.getType() == PacketEvent.Type.Send && event.getPacket() instanceof ClickSlotC2SPacket) restartDelay();
    }

    private void restartDelay() {
        int min = slot(minDelay);
        int max = Math.max(min, slot(maxDelay));
        actionDelay = ThreadLocalRandom.current().nextInt(min + 1, max + 2);
    }

    /** Equip first, then claim hotbar slots in priority order, then discard one stack. */
    private boolean manageInventory() {
        PlayerInventory inventory = mc.player.getInventory();
        BitSet keep = new BitSet(40);
        boolean equip = autoArmor.getValue() && System.currentTimeMillis() - lastArmorAction >= slot(autoArmorInterval) * 50L;
        for (int i = 0; i < ARMOR.length; i++) {
            // Armour always considers both searches, independently of the tool durability toggle.
            int healthy = bestGear(ARMOR[i], 0, true, true);
            int best = bestGear(ARMOR[i], 0, true, false);
            if (healthy >= 0) keep.set(healthy);
            if (best >= 0) keep.set(best);
            int worn = 39 - i;
            if (!equip || best < 0 || healthy == worn || best == worn) continue;
            if (inventory.getStack(worn).isEmpty()) {
                click(healthy >= 0 ? healthy : best, 0, SlotActionType.QUICK_MOVE);
                lastArmorAction = System.currentTimeMillis();
            } else if (inventory.getEmptySlot() >= 0) {
                click(worn, 0, SlotActionType.QUICK_MOVE);
            } else {
                drop(worn);
            }
            return true;
        }

        int blocks = largest(blocksSlot, NeoRavenItems::buildingBlock);
        int projectiles = largest(projectileSlot, NeoRavenItems::projectile);
        if (projectiles < 0) projectiles = largest(projectileSlot, stack -> stack.isOf(Items.FISHING_ROD));
        BitSet claimed = new BitSet(9);
        if (assign(swordSlot, bestTool(Gear.SWORD, swordSlot), claimed, keep)
                || assign(pickaxeSlot, bestTool(Gear.PICKAXE, pickaxeSlot), claimed, keep)
                || assign(shovelSlot, bestTool(Gear.SHOVEL, shovelSlot), claimed, keep)
                || assign(axeSlot, bestTool(Gear.AXE, axeSlot), claimed, keep)
                || assign(blocksSlot, blocks, claimed, keep)
                || assign(projectileSlot, projectiles, claimed, keep)
                || assign(goldAppleSlot, largest(goldAppleSlot, NeoRavenItems::goldenApple), claimed, keep)
                || assign(bowSlot, bestTool(Gear.BOW, bowSlot), claimed, keep)) return true;
        return dropTrash.getValue() && discard(keep, blocks, projectiles);
    }

    private int bestTool(Gear gear, NumberValue preference) {
        int start = slot(preference) - 1;
        if (start < 0) return -1;
        int best = bestGear(gear, start, false, checkDurability.getValue());
        return best < 0 && checkDurability.getValue() ? bestGear(gear, start, false, false) : best;
    }

    private int bestGear(Gear gear, int start, boolean armor, boolean durability) {
        int size = armor ? PlayerInventory.OFF_HAND_SLOT : PlayerInventory.MAIN_SIZE;
        int best = -1;
        double value = switch (gear) {
            case PICKAXE, SHOVEL, AXE -> 1;
            default -> 0;
        };
        for (int i = 0; i < size; i++) {
            int index = (start + i) % size;
            ItemStack stack = mc.player.getInventory().getStack(index);
            if (NeoRavenItems.gear(stack) != gear || durability && NeoRavenItems.tooDamaged(stack)) continue;
            double score = NeoRavenItems.inventoryValue(gear, stack);
            // Ties prefer worn armour (last in the scan), but the preferred hotbar slot for tools.
            if (score > value || armor && score == value) {
                value = score;
                best = index;
            }
        }
        return best;
    }

    private int largest(NumberValue preference, Predicate<ItemStack> matches) {
        int start = Math.max(0, slot(preference) - 1);
        int best = -1, size = 0;
        for (int i = 0; i < PlayerInventory.MAIN_SIZE; i++) {
            int index = (start + i) % PlayerInventory.MAIN_SIZE;
            ItemStack stack = mc.player.getInventory().getStack(index);
            if (stack.getCount() > size && matches.test(stack)) {
                size = stack.getCount();
                best = index;
            }
        }
        return best;
    }

    private boolean assign(NumberValue preference, int source, BitSet claimed, BitSet keep) {
        if (source < 0) return false;
        keep.set(source);
        int target = slot(preference) - 1;
        if (target < 0 || claimed.get(target)) return false;
        claimed.set(target);
        if (source == target) return false;
        click(source, target, SlotActionType.SWAP);
        return true;
    }

    private boolean discard(BitSet keep, int blockSlot, int projectileSlot) {
        var inventory = mc.player.getInventory();
        int blocks = blockSlot < 0 ? 0 : inventory.getStack(blockSlot).getCount();
        int projectiles = projectileSlot < 0 ? 0 : inventory.getStack(projectileSlot).getCount();
        for (int i = 0; i < PlayerInventory.MAIN_SIZE; i++) {
            if (keep.get(i)) continue;
            ItemStack stack = inventory.getStack(i);
            if (stack.isEmpty()) continue;
            if (NeoRavenItems.buildingBlock(stack)) {
                blocks += stack.getCount();
                if (blocks <= slot(blockLimit)) continue;
            } else if (NeoRavenItems.projectile(stack)) {
                projectiles += stack.getCount();
                if (projectiles <= slot(projectileLimit)) continue;
            } else if (NeoRavenItems.special(stack)) {
                continue;
            }
            drop(i);
            return true;
        }
        return false;
    }

    private void click(int index, int button, SlotActionType action) {
        int screenSlot = index >= 36 ? 8 - (index - 36) : index < 9 ? index + 36 : index;
        ClickSlotUtil.clickSlot(screenSlot, button, action);
        restartDelay();
        suppressSwing();
    }

    private void drop(int index) {
        click(index, 1, SlotActionType.THROW);
        if (silentSwing.getValue()) mc.player.networkHandler.sendPacket(new HandSwingC2SPacket(Hand.MAIN_HAND));
        else mc.player.swingHand(Hand.MAIN_HAND);
        suppressSwing();
    }

    @EventTarget
    public void onAttack(AttackEvent event) {
        if (mc.player != null) lastAttackTick = mc.player.age;
    }

    private void suppressSwing() {
        if (!silentSwing.getValue() || (lastAttackTick >= 0 && mc.player.age - lastAttackTick <= 1)
                || mc.options.attackKey.isPressed()
                || GLFW.glfwGetMouseButton(mc.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS) return;
        if (mc.player.handSwinging && mc.player.handSwingTicks <= 1) {
            mc.player.handSwinging = false;
            mc.player.handSwingTicks = 0;
        }
    }

    private static int slot(NumberValue setting) {
        return setting.getValue().intValue();
    }
}
