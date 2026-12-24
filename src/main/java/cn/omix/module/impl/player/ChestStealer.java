package cn.omix.module.impl.player;

import cn.omix.event.base.annotation.EventPriority;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.PlayerUpdateEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.player.NeoRavenItems.Gear;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.opai.OpaiHud;
import cn.omix.util.player.ClickSlotUtil;
import cn.omix.util.player.chest.ChestScreenGuard;
import injection.accessor.PlayerListHudAccessor;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.PotionItem;
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.network.packet.s2c.play.ScreenHandlerSlotUpdateS2CPacket;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.scoreboard.Team;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** NeoRaven's ordered chest pass and its single-callback Instant variant. */
public final class ChestStealer extends Module {
    private static final List<String> BLOCKED_CHESTS = List.of("ender", "team", "island", "末影", "队伍");

    private final BoolValue instant = new BoolValue("Instant", false);
    private final BoolValue autoClose = new BoolValue("Auto close", true);
    private final BoolValue ignoreTrash = new BoolValue("Ignore trash", true);
    private final BoolValue chestIntegrity = new BoolValue("Chest integrity", true);
    private final BoolValue armor = new BoolValue("Pick armor", true);
    private final BoolValue blocks = new BoolValue("Pick blocks", true);
    private final BoolValue bow = new BoolValue("Pick bow", false);
    private final BoolValue food = new BoolValue("Pick food", true);
    private final BoolValue potions = new BoolValue("Pick potions", false);
    private final BoolValue projectiles = new BoolValue("Pick projectiles", true);
    private final BoolValue sword = new BoolValue("Pick sword", true);
    private final BoolValue tools = new BoolValue("Pick tools", false);
    private final NumberValue startDelay = new NumberValue("Start delay", 50, 0, 1000, 10).withSuffix("ms");
    private final NumberValue minDelay = new NumberValue("Min delay", 50, 0, 1000, 10).withSuffix("ms");
    private final NumberValue maxDelay = new NumberValue("Max delay", 50, 0, 1000, 10).withSuffix("ms");

    private GenericContainerScreenHandler active;
    private boolean contentsReceived, instantDone;
    private LootSession session;
    private long nextActionAt;
    private Prediction prediction;

    public ChestStealer() {
        super("ChestStealer", Category.Player);
    }

    /** The HUD can retain a completed session while its exit animation plays. */
    public static final class LootSession {
        public final GenericContainerScreenHandler container;
        public final List<Integer> slots;
        public final List<LootTransfer> transfers = new ArrayList<>();
        public int processed;
        public boolean finished, completed, replacedScreen;
        public long endedAt;

        private LootSession(GenericContainerScreenHandler container, List<Integer> slots) {
            this.container = container;
            this.slots = List.copyOf(slots);
        }

        public int nextSlot() {
            return slots.get(Math.min(processed, slots.size() - 1));
        }

        private void finish(boolean completed) {
            if (finished) return;
            this.completed = completed;
            finished = true;
            endedAt = System.currentTimeMillis();
        }
    }

    public record LootTransfer(int slot, ItemStack stack, long time) {}

    @Override
    public void onEnable() {
        reset();
        // Enabling mid-window may happen after the initial inventory packet.
        if (mc.player != null && mc.player.currentScreenHandler instanceof GenericContainerScreenHandler chest) {
            active = chest;
            contentsReceived = true;
        }
    }

    @Override
    public void onDisable() {
        reset();
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        reset();
    }

    private void reset() {
        if (session != null) session.finish(false);
        session = null;
        active = null;
        contentsReceived = instantDone = false;
        nextActionAt = 0;
        prediction = null;
    }

    private void attach(GenericContainerScreenHandler chest) {
        if (active == chest) return;
        reset();
        active = chest;
    }

    /** Called on the client thread after vanilla has populated all chest and player slots. */
    public void onContents(GenericContainerScreenHandler chest) {
        attach(chest);
        contentsReceived = true;
        prediction = null;
        if (instant.getValue() && !instantDone) runPass(chest);
    }

    @EventTarget
    @EventPriority(20)
    public void onPlayerUpdate(PlayerUpdateEvent event) {
        if (mc.player == null || !(mc.player.currentScreenHandler instanceof GenericContainerScreenHandler chest)) {
            reset();
            return;
        }
        attach(chest);
        runPass(chest);
    }

    private void runPass(GenericContainerScreenHandler chest) {
        if (mc.interactionManager == null || !ChestScreenGuard.canUseContainer()) return;
        if (instant.getValue()) {
            if (!instantDone && !blocked()) takeInstant(chest);
            return;
        }

        long now = System.currentTimeMillis();
        instantDone = false;
        if (nextActionAt == 0) {
            if (blocked()) return;
            var slots = slotsToSteal(chest.getInventory(), mc.player.getInventory());
            if (slots.isEmpty()) {
                if (autoClose.getValue() && contentsReceived) mc.player.closeHandledScreen();
                return;
            }
            startSession(chest, slots);
            nextActionAt = now + startDelay.getValue().longValue();
            return;
        }
        if (now < nextActionAt) return;
        if (session.processed == session.slots.size()) {
            finish(session);
            nextActionAt = 0;
            return;
        }
        LootSession pass = session;
        takeSlot(pass);
        if (pass != session) return;
        double min = Math.min(minDelay.getValue(), maxDelay.getValue());
        double max = Math.max(minDelay.getValue(), maxDelay.getValue());
        nextActionAt = now + Math.round(min + (max - min) * ThreadLocalRandom.current().nextDouble());
    }

    private void takeInstant(GenericContainerScreenHandler chest) {
        var slots = slotsToSteal(chest.getInventory(), mc.player.getInventory());
        // The open-screen packet can precede the initial contents by several player ticks.
        if (slots.isEmpty() && !contentsReceived) return;
        instantDone = true;
        nextActionAt = 0;
        if (slots.isEmpty()) {
            if (autoClose.getValue()) mc.player.closeHandledScreen();
            return;
        }
        ItemStack[] before = autoClose.getValue() ? null : copySlots(chest);
        startSession(chest, slots);
        LootSession pass = session;
        while (pass.processed < pass.slots.size()) {
            // A click listener may close the menu, change implementations or disable the module.
            if (pass != session || mc.player == null || mc.player.currentScreenHandler != chest) {
                pass.finish(false);
                return;
            }
            takeSlot(pass);
        }
        if (pass != session || mc.player == null) return;
        finish(pass);
        if (before != null && mc.player.currentScreenHandler == chest) {
            prediction = new Prediction(chest.getRevision(), before, copySlots(chest), System.currentTimeMillis() + 5000);
        }
    }

    private void startSession(GenericContainerScreenHandler chest, List<Integer> slots) {
        if (session != null && !session.finished && session.processed == 0 && session.slots.equals(slots)) return;
        if (session != null) session.finish(false);
        session = new LootSession(chest, slots);
    }

    private void takeSlot(LootSession pass) {
        int slot = pass.nextSlot();
        ItemStack before = pass.container.getSlot(slot).getStack().copy();
        ClickSlotUtil.shiftClick(slot);
        int moved = before.getCount() - pass.container.getSlot(slot).getStack().getCount();
        if (moved > 0) pass.transfers.add(new LootTransfer(slot, before.copyWithCount(moved), System.currentTimeMillis()));
        pass.processed++;
    }

    private void finish(LootSession pass) {
        pass.finish(pass.processed == pass.slots.size());
        if (mc.player.currentScreenHandler == pass.container && (autoClose.getValue()
                || pass.replacedScreen && OpaiHud.enabled(OpaiHud.Widget.STATUS_BAR))) mc.player.closeHandledScreen();
    }

    /** Share the exact selection with the island, including frames before the initial delay. */
    public LootSession visualSession() {
        if (!isNativeBehaviorActive() || mc.player == null
                || !(mc.player.currentScreenHandler instanceof GenericContainerScreenHandler chest)) return null;
        attach(chest);
        if (instantDone || blocked()) return null;
        if (session == null) {
            var slots = slotsToSteal(chest.getInventory(), mc.player.getInventory());
            if (slots.isEmpty()) return null;
            startSession(chest, slots);
        }
        return session.finished ? null : session;
    }

    private static ItemStack[] copySlots(GenericContainerScreenHandler chest) {
        return chest.slots.stream().map(slot -> slot.getStack().copy()).toArray(ItemStack[]::new);
    }

    private record Prediction(int revision, ItemStack[] before, ItemStack[] after, long until) {}

    @EventTarget
    public void onPacket(PacketEvent event) {
        if (prediction != null && event.getType() == PacketEvent.Type.Send
                && event.getPacket() instanceof ClickSlotC2SPacket) prediction = null;
    }

    /** Only undo exact pre-click mirrors of changed slots. A new revision or snapshot is authoritative. */
    public void onSlotUpdate(ScreenHandlerSlotUpdateS2CPacket packet) {
        if (prediction == null) return;
        if (mc.player == null || mc.player.currentScreenHandler != active || System.currentTimeMillis() > prediction.until) {
            prediction = null;
            return;
        }
        if (packet.getSyncId() != active.syncId) return;
        if (packet.getRevision() != prediction.revision) {
            prediction = null;
            return;
        }
        int slot = packet.getSlot();
        if (slot < 0 || slot >= prediction.before.length) return;
        ItemStack before = prediction.before[slot], after = prediction.after[slot];
        if (ItemStack.areEqual(before, after)) return;
        if (ItemStack.areEqual(packet.getStack(), before)) {
            active.setStackInSlot(slot, packet.getRevision(), after.copy());
        } else {
            prediction.before[slot] = after;
        }
    }

    private boolean blocked() {
        if (!chestIntegrity.getValue()) return false;
        if (mc.currentScreen instanceof GenericContainerScreen screen) {
            if (screen.getTitle().getContent() instanceof TranslatableTextContent text
                    && text.getKey().equals("container.enderchest")) return true;
            String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
            if (BLOCKED_CHESTS.stream().anyMatch(title::contains)) return true;
        }
        return inLobby();
    }

    private boolean inLobby() {
        var server = mc.getCurrentServerEntry();
        if (server == null || mc.isInSingleplayer() || mc.world == null) return false;
        if (!server.address.toLowerCase(Locale.ROOT).endsWith("hypixel.net")) {
            var header = ((PlayerListHudAccessor) mc.inGameHud.getPlayerListHud()).omix$getHeader();
            if (header == null || !header.getString().toLowerCase(Locale.ROOT).contains("hypixel.net")) return false;
        }
        var scoreboard = mc.world.getScoreboard();
        var sidebar = scoreboard.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
        if (sidebar == null) return false;
        var lines = scoreboard.getScoreboardEntries(sidebar).stream().filter(entry -> !entry.hidden())
                .sorted(Comparator.comparingInt(ScoreboardEntry::value).reversed()
                        .thenComparing(ScoreboardEntry::owner, String.CASE_INSENSITIVE_ORDER))
                .limit(3).map(entry -> Team.decorateName(scoreboard.getScoreHolderTeam(entry.owner()), entry.name()))
                .map(text -> Formatting.strip(text.getString())).toList();
        return !lines.isEmpty() && lines.getFirst().contains("  L")
                || lines.size() == 3 && "SKYWARS".equals(Formatting.strip(sidebar.getDisplayName().getString()))
                && lines.get(2).startsWith("Player");
    }

    /** Score the chest and inventory separately so equal chest candidates retain chest order. */
    public List<Integer> slotsToSteal(Inventory chest, PlayerInventory inventory) {
        List<Integer> slots = new ArrayList<>();
        if (instant.getValue() || !ignoreTrash.getValue()) {
            for (int i = 0; i < chest.size(); i++) {
                if (!chest.getStack(i).isEmpty()) slots.add(i);
            }
            return slots;
        }

        var owned = bestValues(inventory, PlayerInventory.OFF_HAND_SLOT);
        var offered = bestValues(chest, chest.size());
        boolean hasApple = false, hasRod = false;
        for (int i = 0; i < PlayerInventory.MAIN_SIZE; i++) {
            ItemStack stack = inventory.getStack(i);
            hasApple |= NeoRavenItems.goldenApple(stack);
            hasRod |= stack.isOf(Items.FISHING_ROD);
        }
        for (int i = 0; i < chest.size(); i++) {
            ItemStack stack = chest.getStack(i);
            if (stack.isEmpty()) continue;
            Gear gear = NeoRavenItems.gear(stack);
            if (gear != null) {
                double value = NeoRavenItems.chestValue(gear, stack);
                if (value <= owned.getOrDefault(gear, -1D) || value < offered.get(gear)) continue;
                boolean wanted = switch (gear) {
                    case HELMET, CHESTPLATE, LEGGINGS, BOOTS -> armor.getValue();
                    case SWORD -> sword.getValue();
                    case BOW -> bow.getValue();
                    case PICKAXE, SHOVEL, AXE -> tools.getValue();
                };
                if (wanted) slots.add(i);
            } else if (blocks.getValue() && stack.getItem() instanceof BlockItem item && NeoRavenItems.placeable(item.getBlock())
                    || bow.getValue() && stack.isOf(Items.ARROW)
                    || food.getValue() && stack.contains(DataComponentTypes.FOOD) && (!hasApple || NeoRavenItems.goldenApple(stack))
                    || potions.getValue() && stack.getItem() instanceof PotionItem
                    || projectiles.getValue() && (NeoRavenItems.projectile(stack) || stack.isOf(Items.ENDER_PEARL)
                    || !hasRod && stack.isOf(Items.FISHING_ROD))) {
                slots.add(i);
            }
        }
        return slots;
    }

    private static EnumMap<Gear, Double> bestValues(Inventory inventory, int size) {
        var best = new EnumMap<Gear, Double>(Gear.class);
        for (int i = 0; i < size; i++) {
            ItemStack stack = inventory.getStack(i);
            Gear gear = NeoRavenItems.gear(stack);
            if (gear != null) best.merge(gear, NeoRavenItems.chestValue(gear, stack), Math::max);
        }
        return best;
    }
}
