package cn.omix.module.impl.player;

import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.AttackEvent;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.TickEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.combat.Aura;
import cn.omix.module.impl.combat.TPAura;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.util.Util;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.DyedColorComponent;
import net.minecraft.component.type.EquippableComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntitiesDestroyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityAnimationS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.scoreboard.Team;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class AntiBot extends Module {
    public final BoolValue basic = new BoolValue("Basic", true);
    public final BoolValue matrixBot = new BoolValue("MatrixBot", false);
    public final BoolValue sentinel = new BoolValue("Sentinel", false);

    public final BoolValue tab = new BoolValue("Tab", true, basic::getValue);
    public final ModeValue tabMode = new ModeValue(
            "TabMode",
            "Contains",
            () -> basic.getValue() && tab.getValue(),
            "Equals",
            "Contains"
    );
    public final BoolValue entityID = new BoolValue("EntityID", true, basic::getValue);
    public final BoolValue sleep = new BoolValue("Sleep", false, basic::getValue);
    public final BoolValue color = new BoolValue("Color", false, basic::getValue);
    public final BoolValue livingTime = new BoolValue("LivingTime", false, basic::getValue);
    public final NumberValue livingTimeTicks = new NumberValue(
            "LivingTimeTicks",
            40.0F,
            1.0F,
            200.0F,
            1.0F,
            () -> basic.getValue() && livingTime.getValue()
    );
    public final BoolValue ground = new BoolValue("Ground", true, basic::getValue);
    public final BoolValue air = new BoolValue("Air", false, basic::getValue);
    public final BoolValue invalidGround = new BoolValue("InvalidGround", true, basic::getValue);
    public final BoolValue swing = new BoolValue("Swing", false, basic::getValue);
    public final BoolValue health = new BoolValue("Health", false, basic::getValue);
    public final NumberValue minHealth = new NumberValue(
            "MinHealth",
            0.0F,
            0.0F,
            100.0F,
            0.5F,
            () -> basic.getValue() && health.getValue()
    );
    public final NumberValue maxHealth = new NumberValue(
            "MaxHealth",
            20.0F,
            0.0F,
            100.0F,
            0.5F,
            () -> basic.getValue() && health.getValue()
    );
    public final BoolValue derp = new BoolValue("Derp", true, basic::getValue);
    public final BoolValue wasInvisible = new BoolValue("WasInvisible", false, basic::getValue);
    public final BoolValue armor = new BoolValue("Armor", false, basic::getValue);
    public final BoolValue ping = new BoolValue("Ping", false, basic::getValue);
    public final BoolValue needHit = new BoolValue("NeedHit", false, basic::getValue);
    public final BoolValue spawnInCombat = new BoolValue("SpawnInCombat", false, basic::getValue);
    public final BoolValue duplicateInWorld = new BoolValue("DuplicateInWorld", false, basic::getValue);
    public final BoolValue duplicateInTab = new BoolValue("DuplicateInTab", false, basic::getValue);
    public final ModeValue duplicateCompareMode = new ModeValue(
            "DuplicateCompareMode",
            "OnTime",
            () -> basic.getValue() && (duplicateInTab.getValue() || duplicateInWorld.getValue()),
            "OnTime",
            "WhenSpawn"
    );
    public final BoolValue experimentalNPCDetection = new BoolValue("ExperimentalNPCDetection", false, basic::getValue);
    public final BoolValue illegalName = new BoolValue("IllegalName", false, basic::getValue);
    public final BoolValue removeFromWorld = new BoolValue("RemoveFromWorld", false);
    public final NumberValue removeInterval = new NumberValue(
            "Remove-Interval",
            20.0F,
            1.0F,
            100.0F,
            1.0F,
            removeFromWorld::getValue
    );
    public final BoolValue debug = new BoolValue("Debug", false);

    private final Set<Integer> touchedGround = ConcurrentHashMap.newKeySet();
    private final Set<Integer> touchedAir = ConcurrentHashMap.newKeySet();
    private final Map<Integer, Integer> invalidGroundVL = new ConcurrentHashMap<>();
    private final Set<Integer> swung = ConcurrentHashMap.newKeySet();
    private final Set<Integer> invisible = ConcurrentHashMap.newKeySet();
    private final Set<Integer> hasRemovedEntities = ConcurrentHashMap.newKeySet();
    private final Set<Integer> spawnedInCombat = ConcurrentHashMap.newKeySet();
    private final Set<Integer> hit = ConcurrentHashMap.newKeySet();
    private final Set<UUID> duplicate = ConcurrentHashMap.newKeySet();

    private final Object matrixLock = new Object();
    private final Map<PlayerEntity, double[]> matrixSamples = new HashMap<>();
    private final Set<PlayerEntity> matrixNotAlwaysInRadius = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean matrixCollectSample = true;

    private final AtomicInteger worldGeneration = new AtomicInteger();

    public AntiBot() {
        super("AntiBot", Category.Player);
    }

    @Override
    public void onEnable() {
        clearAll();
    }

    @Override
    public void onDisable() {
        clearAll();
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (!isNativeBehaviorActive() || mc.player == null || mc.world == null) return;
        updateSuffix();
        handleMatrixBot();

        int interval = Math.max(1, Math.round(removeInterval.getValue()));
        if (!removeFromWorld.getValue() || mc.player.age <= 0 || mc.player.age % interval != 0) return;

        List<PlayerEntity> bots = new ArrayList<>();
        for (PlayerEntity player : mc.world.getPlayers()) {
            if (player != mc.player && isBot(player)) {
                bots.add(player);
            }
        }
        if (bots.isEmpty()) return;

        for (PlayerEntity bot : bots) {
            mc.world.removeEntity(bot.getId(), Entity.RemovalReason.DISCARDED);
            if (debug.getValue()) {
                Util.logToChat(String.format("AntiBot: &fRemoved &r%s &fdue to it being a bot.", getPlayerName(bot)));
            }
        }
    }

    @EventTarget
    public void onPacket(PacketEvent event) {
        if (event.getType() != PacketEvent.Type.Received || !isNativeBehaviorActive()) return;
        Packet<?> packet = event.getPacket();
        if (!(packet instanceof EntityS2CPacket
                || packet instanceof EntityAnimationS2CPacket
                || packet instanceof PlayerListS2CPacket
                || packet instanceof EntitySpawnS2CPacket
                || packet instanceof EntitiesDestroyS2CPacket)) {
            return;
        }

        int generation = worldGeneration.get();
        mc.execute(() -> {
            if (!isNativeBehaviorActive() || mc.player == null || mc.world == null) return;
            if (generation != worldGeneration.get()) return;

            if (packet instanceof EntityS2CPacket entityPacket) {
                handleEntityPacket(entityPacket);
            } else if (packet instanceof EntityAnimationS2CPacket animationPacket) {
                handleAnimationPacket(animationPacket);
            } else if (packet instanceof PlayerListS2CPacket playerListPacket) {
                handlePlayerListPacket(playerListPacket);
            } else if (packet instanceof EntitySpawnS2CPacket spawnPacket) {
                handleSpawnPlayerPacket(spawnPacket);
            } else if (packet instanceof EntitiesDestroyS2CPacket destroyPacket) {
                for (int id : destroyPacket.getEntityIds()) {
                    hasRemovedEntities.add(id);
                }
            }
        });
    }

    @EventTarget
    public void onAttack(AttackEvent event) {
        if (!isNativeBehaviorActive()) return;
        Entity target = event.getEntity();
        if (target instanceof LivingEntity) {
            hit.add(target.getId());
        }
    }

    @EventTarget
    public void onWorld(WorldEvent event) {
        clearAll();
    }

    private void updateSuffix() {
        if (matrixBot.getValue()) {
            setSuffix(basic.getValue() ? "Matrix+Basic" : "Matrix");
        } else if (sentinel.getValue()) {
            setSuffix("Sentinel");
        } else if (basic.getValue()) {
            setSuffix("Basic");
        } else {
            setSuffix("Custom");
        }
    }

    private void handleMatrixBot() {
        if (!matrixBot.getValue() || mc.player == null || mc.world == null) return;

        List<PlayerEntity> bots = new ArrayList<>();
        synchronized (matrixLock) {
            if (matrixNotAlwaysInRadius.size() > 1000) {
                matrixNotAlwaysInRadius.clear();
            }
            matrixSamples.keySet().removeIf(player -> !isLoadedPlayer(player) || matrixNotAlwaysInRadius.contains(player));

            for (PlayerEntity player : mc.world.getPlayers()) {
                if (player == mc.player) continue;
                if (!isInMatrixCheckArea(player, 10.0F) && !matrixNotAlwaysInRadius.contains(player)) {
                    matrixNotAlwaysInRadius.add(player);
                    matrixSamples.remove(player);
                }
            }

            if (matrixCollectSample) {
                matrixSamples.clear();
                for (PlayerEntity player : mc.world.getPlayers()) {
                    if (player == mc.player || matrixNotAlwaysInRadius.contains(player)) continue;
                    matrixSamples.put(player, new double[]{player.getX(), player.getZ()});
                }
            } else {
                for (Map.Entry<PlayerEntity, double[]> entry : matrixSamples.entrySet()) {
                    PlayerEntity player = entry.getKey();
                    double[] sample = entry.getValue();
                    if (player == null || matrixNotAlwaysInRadius.contains(player) || !isLoadedPlayer(player)) {
                        continue;
                    }

                    double xDiff = sample[0] - player.getX();
                    double zDiff = sample[1] - player.getZ();
                    double speed = Math.hypot(xDiff, zDiff) * 10.0;

                    if (isMatrixBot(player, speed)) {
                        bots.add(player);
                    }
                }

                for (PlayerEntity bot : bots) {
                    matrixSamples.remove(bot);
                }
            }

            matrixCollectSample = !matrixCollectSample;
        }

        for (PlayerEntity bot : bots) {
            mc.world.removeEntity(bot.getId(), Entity.RemovalReason.DISCARDED);
            if (debug.getValue()) {
                Util.logToChat(String.format(
                        Locale.ROOT,
                        "AntiBot/MatrixBot: &fRemoved &r%s&f. Speed: &b%.2f&f.",
                        getPlayerName(bot),
                        getHorizontalSpeed(bot)
                ));
            }
        }
    }

    private boolean isLoadedPlayer(PlayerEntity player) {
        return player != null
                && !player.isRemoved()
                && mc.world != null
                && mc.world.getEntityById(player.getId()) == player;
    }

    private boolean isMatrixBot(PlayerEntity player, double speed) {
        return player != mc.player
                && !matrixNotAlwaysInRadius.contains(player)
                && speed > 8.0
                && isInMatrixCheckArea(player, 5.0F);
    }

    private boolean isInMatrixCheckArea(PlayerEntity player, float radius) {
        return mc.player != null
                && mc.player.distanceTo(player) <= radius
                && within(player.getY(), mc.player.getY() - 1.5, mc.player.getY() + 1.5);
    }

    private double getHorizontalSpeed(PlayerEntity player) {
        double xDiff = player.getX() - player.lastX;
        double zDiff = player.getZ() - player.lastZ;
        return Math.hypot(xDiff, zDiff) * 10.0;
    }

    private boolean within(double value, double min, double max) {
        return value >= min && value <= max;
    }

    private void handleEntityPacket(EntityS2CPacket packet) {
        Entity entity = packet.getEntity(mc.world);
        if (!(entity instanceof PlayerEntity player)) return;

        int id = player.getId();
        if (packet.isOnGround()) {
            touchedGround.add(id);
        } else {
            touchedAir.add(id);
        }

        if (packet.isOnGround()) {
            if (player.lastY != player.getY()) {
                invalidGroundVL.merge(id, 1, Integer::sum);
            }
        } else {
            invalidGroundVL.compute(id, (key, value) -> {
                int vl = (value == null ? 0 : value) / 2;
                return vl <= 0 ? null : vl;
            });
        }

        if (player.isInvisible()) {
            invisible.add(id);
        }
    }

    private void handleAnimationPacket(EntityAnimationS2CPacket packet) {
        Entity entity = mc.world.getEntityById(packet.getEntityId());
        if (entity instanceof LivingEntity && packet.getAnimationId() == EntityAnimationS2CPacket.SWING_MAIN_HAND) {
            swung.add(entity.getId());
        }
    }

    private void handlePlayerListPacket(PlayerListS2CPacket packet) {
        if (!duplicateCompareMode.is("WhenSpawn")
                || !packet.getActions().contains(PlayerListS2CPacket.Action.ADD_PLAYER)) {
            return;
        }

        ClientPlayNetworkHandler networkHandler = mc.getNetworkHandler();
        for (PlayerListS2CPacket.Entry entry : packet.getPlayerAdditionEntries()) {
            GameProfile profile = entry.profile();
            if (profile == null) continue;
            String name = profile.name();
            UUID entryId = entry.profileId() != null ? entry.profileId() : profile.id();
            if (name == null || entryId == null) continue;

            boolean duplicateWorld = duplicateInWorld.getValue()
                    && mc.world.getPlayers().stream().anyMatch(player ->
                            !entryId.equals(player.getUuid()) && name.equals(getPlayerName(player)));
            boolean duplicateTab = duplicateInTab.getValue()
                    && networkHandler != null
                    && networkHandler.getPlayerList().stream().anyMatch(info -> {
                        GameProfile infoProfile = info.getProfile();
                        return infoProfile != null
                                && !entryId.equals(infoProfile.id())
                                && name.equals(infoProfile.name());
                    });

            if (duplicateWorld || duplicateTab) {
                duplicate.add(entryId);
            }
        }
    }

    private void handleSpawnPlayerPacket(EntitySpawnS2CPacket packet) {
        if (packet.getEntityType() != EntityType.PLAYER) return;
        if (isInCombat() && !hasRemovedEntities.contains(packet.getEntityId())) {
            spawnedInCombat.add(packet.getEntityId());
        }
    }

    private boolean isInCombat() {
        Aura aura = getModule(Aura.class);
        if (aura != null && aura.isEnabled() && aura.getTarget() != null) {
            return true;
        }
        TPAura tpAura = getModule(TPAura.class);
        return tpAura != null && tpAura.isEnabled() && tpAura.getTarget() != null;
    }

    private void clearAll() {
        worldGeneration.incrementAndGet();
        hit.clear();
        swung.clear();
        touchedGround.clear();
        touchedAir.clear();
        invalidGroundVL.clear();
        invisible.clear();
        hasRemovedEntities.clear();
        spawnedInCombat.clear();
        duplicate.clear();
        synchronized (matrixLock) {
            matrixSamples.clear();
            matrixNotAlwaysInRadius.clear();
            matrixCollectSample = true;
        }
    }

    public boolean isBasicEnabled() {
        return isEnabled() && basic.getValue();
    }

    public boolean isBot(LivingEntity entity) {
        if (getScriptMode() != null) {
            return cn.omix.util.script.ModeHost.query(this, cn.omix.script.api.ModeHooks.IS_BOT, entity, false);
        }
        if (!isEnabled() || mc.player == null || mc.world == null) return false;
        if (!(entity instanceof PlayerEntity player) || player == mc.player) return false;

        int id = player.getId();

        if (matrixBot.getValue() && isInvalidMatrixBotArmor(player)) return true;
        if (sentinel.getValue() && (player.getWidth() <= 0.3F || player.getHeight() <= 0.3F)) return true;
        if (!basic.getValue()) return false;

        if (sleep.getValue() && player.isSleeping()) return true;

        Text displayName = player.getDisplayName();
        String rawName = getPlayerName(player);
        String displayText = displayName != null ? displayName.getString() : rawName;

        if (experimentalNPCDetection.getValue()) {
            String display = strip(displayText).toLowerCase(Locale.ROOT);
            if (display.contains("npc") || display.contains("cit-")) return true;
        }
        if (illegalName.getValue() && (rawName.contains(" ") || displayText.contains(" "))) return true;
        if (color.getValue() && !hasColorFormatting(displayName)) return true;
        if (livingTime.getValue() && player.age < livingTimeTicks.getValue()) return true;
        if (ground.getValue() && !touchedGround.contains(id)) return true;
        if (air.getValue() && !touchedAir.contains(id)) return true;
        if (spawnInCombat.getValue() && spawnedInCombat.contains(id)) return true;
        if (swing.getValue() && !swung.contains(id)) return true;
        if (health.getValue() && (player.getHealth() > maxHealth.getValue() || player.getHealth() < minHealth.getValue())) {
            return true;
        }
        if (entityID.getValue() && (id >= 1000000000 || id <= -1)) return true;
        if (derp.getValue() && (player.getPitch() > 90.0F || player.getPitch() < -90.0F)) return true;
        if (wasInvisible.getValue() && invisible.contains(id)) return true;
        if (armor.getValue() && hasNoArmor(player)) return true;
        if (ping.getValue() && mc.getNetworkHandler() != null) {
            PlayerListEntry info = mc.getNetworkHandler().getPlayerListEntry(player.getUuid());
            if (info != null && info.getLatency() == 0) return true;
        }
        if (needHit.getValue() && !hit.contains(id)) return true;
        if (invalidGround.getValue() && invalidGroundVL.getOrDefault(id, 0) >= 10) return true;
        if (tab.getValue() && !isInTab(player)) return true;
        if (duplicateCompareMode.is("WhenSpawn")
                && (duplicateInWorld.getValue() || duplicateInTab.getValue())
                && duplicate.contains(player.getGameProfile().id())) {
            return true;
        }
        if (duplicateInWorld.getValue() && duplicateCompareMode.is("OnTime") && hasDuplicateInWorld(player)) return true;
        if (duplicateInTab.getValue() && duplicateCompareMode.is("OnTime") && hasDuplicateInTab(player)) return true;

        return rawName.isEmpty() || rawName.equals(getPlayerName(mc.player));
    }

    private boolean hasNoArmor(PlayerEntity player) {
        return player.getEquippedStack(EquipmentSlot.FEET).isEmpty()
                && player.getEquippedStack(EquipmentSlot.LEGS).isEmpty()
                && player.getEquippedStack(EquipmentSlot.CHEST).isEmpty()
                && player.getEquippedStack(EquipmentSlot.HEAD).isEmpty();
    }

    private boolean isInvalidMatrixBotArmor(PlayerEntity player) {
        ItemStack helmet = player.getEquippedStack(EquipmentSlot.HEAD);
        ItemStack chestplate = player.getEquippedStack(EquipmentSlot.CHEST);
        if (helmet.isEmpty() || chestplate.isEmpty()) return true;

        int helmetColor = getLeatherArmorColor(helmet, EquipmentSlot.HEAD);
        int chestplateColor = getLeatherArmorColor(chestplate, EquipmentSlot.CHEST);
        return !(chestplateColor > 0 && helmetColor > 0 && chestplateColor == helmetColor);
    }

    private int getLeatherArmorColor(ItemStack stack, EquipmentSlot expectedSlot) {
        EquippableComponent equippable = stack.get(DataComponentTypes.EQUIPPABLE);
        if (equippable == null || equippable.slot() != expectedSlot) return -1;
        if (!stack.isIn(ItemTags.DYEABLE)) return -1;

        DyedColorComponent dyed = stack.get(DataComponentTypes.DYED_COLOR);
        int rgb = dyed != null ? dyed.rgb() : DyedColorComponent.DEFAULT_COLOR;
        return rgb & 0xFFFFFF;
    }

    private boolean isInTab(PlayerEntity player) {
        ClientPlayNetworkHandler networkHandler = mc.getNetworkHandler();
        if (networkHandler == null) return false;

        boolean equals = tabMode.is("Equals");
        Text displayName = player.getDisplayName();
        String targetName = strip(displayName != null ? displayName.getString() : getPlayerName(player));
        if (targetName.isEmpty()) return false;

        for (PlayerListEntry info : networkHandler.getPlayerList()) {
            if (matchesTabEntry(targetName, info, equals)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesTabEntry(String targetName, PlayerListEntry info, boolean equals) {
        if (info == null) return false;
        if (info.getDisplayName() != null) {
            return matchesName(targetName, strip(info.getDisplayName().getString()), equals);
        }

        GameProfile profile = info.getProfile();
        if (profile == null || profile.name() == null) return false;

        String profileName = strip(profile.name());
        if (matchesName(targetName, profileName, equals)) {
            return true;
        }

        Team team = info.getScoreboardTeam();
        if (team != null) {
            String decoratedName = strip(Team.decorateName(team, Text.literal(profile.name())).getString());
            return matchesName(targetName, decoratedName, equals);
        }
        return false;
    }

    private static boolean matchesName(String targetName, String networkName, boolean equals) {
        if (networkName.isEmpty()) return false;
        return equals ? targetName.equalsIgnoreCase(networkName) : targetName.contains(networkName);
    }

    private boolean hasDuplicateInWorld(PlayerEntity player) {
        if (mc.world == null) return false;
        String name = getPlayerName(player);
        long count = 0;
        for (PlayerEntity candidate : mc.world.getPlayers()) {
            if (name.equals(getPlayerName(candidate)) && ++count > 1) {
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateInTab(PlayerEntity player) {
        ClientPlayNetworkHandler networkHandler = mc.getNetworkHandler();
        if (networkHandler == null) return false;

        String name = getPlayerName(player);
        long count = 0;
        for (PlayerListEntry info : networkHandler.getPlayerList()) {
            GameProfile profile = info.getProfile();
            if (profile != null && name.equals(profile.name()) && ++count > 1) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasColorFormatting(Text text) {
        if (text == null) return false;
        return text.visit((style, asString) -> {
            if (asString.isEmpty()) return Optional.empty();
            if (style.getColor() != null
                    || style.isBold()
                    || style.isItalic()
                    || style.isUnderlined()
                    || style.isStrikethrough()
                    || style.isObfuscated()) {
                return Optional.of(Boolean.TRUE);
            }
            String cleaned = asString.replace("\u00a7r", "").replace("\u00a7R", "");
            if (cleaned.contains("\u00a7")) {
                return Optional.of(Boolean.TRUE);
            }
            return Optional.empty();
        }, Style.EMPTY).isPresent();
    }

    private static String getPlayerName(PlayerEntity player) {
        if (player == null) return "";
        GameProfile profile = player.getGameProfile();
        if (profile != null && profile.name() != null) {
            return profile.name();
        }
        return player.getName().getString();
    }

    private static String strip(String text) {
        if (text == null) return "";
        String stripped = Formatting.strip(text);
        return stripped == null ? "" : stripped;
    }
}
