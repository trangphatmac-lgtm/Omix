package cn.omix.module.impl.world;

import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.TickEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.util.world.adjustdetect.AntiCheatChatMessages;
import cn.omix.util.world.adjustdetect.AdjustHackerDetector;
import net.minecraft.network.packet.Packet;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Minecraft 1.21 adapter for Adjust's HackerDetector and its checks. */
public final class AntiCheat extends Module {
    private final BoolValue showAllDetections = new BoolValue("Show All Detections", true);
    private final BoolValue ignoreFriendly = new BoolValue("Ignore Friendly", true);
    private final BoolValue markerDetect = new BoolValue("Marker Detect", false);
    private final BoolValue nameMarker = new BoolValue("Name Marker", true);
    private final Set<UUID> tabMarked = new HashSet<>();
    // AutoL may query a victim after the Tab entry has disappeared.
    private final Set<UUID> markerFlags = new HashSet<>();
    private final AdjustHackerDetector detector = new AdjustHackerDetector();
    private final AntiCheatChatMessages chatMessages = new AntiCheatChatMessages();

    public AntiCheat() { super("AntiCheat", Category.World); }
    @Override public void onEnable() { clearDetections(); }
    @Override public void onDisable() { clearDetections(); }
    @EventTarget public void onWorld(WorldEvent event) { clearDetections(); }

    private void clearDetections() {
        detector.clear();
        tabMarked.clear();
        markerFlags.clear();
    }

    /** Called on the client thread after a server packet has been applied. */
    public void observePacket(Packet<?> packet) {
        if (isNativeBehaviorActive()) detector.enqueue(packet, false);
    }

    @EventTarget public void onTick(TickEvent event) {
        if (!isNativeBehaviorActive() || mc.world == null || mc.player == null || mc.isInSingleplayer()) {
            clearDetections();
            return;
        }
        updateTabMarkers();
        detector.tick(mc, player -> !ignoreFriendly.getValue()
                        || !instance.getFriendManager().isFriend(player.getGameProfile().name())
                        && !mc.player.isTeammate(player),
                (player, check, count, threshold, cheater) -> {
                    if (!showAllDetections.getValue() && !cheater) return;
                    Text message = Text.empty()
                            .append(Text.literal("Anti-Cheat ").formatted(Formatting.BOLD))
                            .append(Text.literal(player.getGameProfile().name()).formatted(cheater ? Formatting.RED : Formatting.WHITE))
                            .append(Text.literal(" failed check ").formatted(Formatting.GRAY))
                            .append(Text.literal(check).formatted(Formatting.WHITE))
                            .append(Text.literal(" x" + count + " (" + threshold + ")").formatted(Formatting.GRAY));
                    chatMessages.show(mc, player.getUuid(), message);
                });
    }

    private void updateTabMarkers() {
        tabMarked.clear();
        if (!markerDetect.getValue()) return;

        for (var entry : mc.player.networkHandler.getListedPlayerListEntries()) {
            var profile = entry.getProfile();
            if (mc.player.getUuid().equals(profile.id())) continue;
            var team = entry.getScoreboardTeam();
            // A custom Tab name replaces the team-decorated profile name.
            Text name = entry.getDisplayName();
            if (name == null && team != null) name = team.getSuffix();
            if (name == null || !Formatting.strip(name.getString()).stripTrailing().endsWith("✦")) continue;
            if (ignoreFriendly.getValue() && (instance.getFriendManager().isFriend(profile.name())
                    || mc.player.isTeamPlayer(team))) continue;
            tabMarked.add(profile.id());
            markerFlags.add(profile.id());
        }
    }

    public int getFlagCount(UUID player) {
        if (!isNativeBehaviorActive()) return 0;
        return detector.getFlagCount(player) + (markerFlags.contains(player) ? 1 : 0);
    }

    boolean hasMarkerDetection(UUID player) {
        return isNativeBehaviorActive() && markerDetect.getValue() && markerFlags.contains(player);
    }

    private boolean isTabMarked(UUID player) {
        return markerDetect.getValue() && tabMarked.contains(player);
    }

    public boolean isCheater(UUID player) {
        return isNativeBehaviorActive() && (isTabMarked(player) || detector.isCheater(player));
    }

    public boolean isNameMarkerEnabled() {
        return nameMarker.getValue();
    }

    public boolean shouldMarkName(UUID player) {
        return isNameMarkerEnabled() && isCheater(player);
    }
}
