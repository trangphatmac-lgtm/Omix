package cn.omix.module.impl.world;

import cn.omix.Client;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.PacketEvent;
import cn.omix.event.impl.UpdateEvent;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import cn.omix.music.TritiumMusic;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.packet.s2c.play.GameStateChangeS2CPacket;
import net.minecraft.network.packet.s2c.play.WorldTimeUpdateS2CPacket;

public class WorldTweaks extends Module {
    public final NumberValue ctimeVal = new NumberValue("Time", 21000, 0, 23000, 1000);
    public final ModeValue weather = new ModeValue("Weather", "Normal", "Normal", "Clear", "Rain", "Snow");
    public final NumberValue intensity = new NumberValue("Intensity", 1, 0.1f, 1, 0.1f);
    public final ModeValue customSkyModes = new ModeValue("CustomSkyModes", "Normal",
            "Normal", "Aurora", "Nebula", "Galaxy", "GoldenHour");
    public final BoolValue overridePack = new BoolValue("OverridePack", true, () -> !customSkyModes.is("Normal"));
    public final BoolValue stars = new BoolValue("Stars", true);
    public final BoolValue clouds = new BoolValue("Clouds", true);
    public final BoolValue moon = new BoolValue("Moon", true);
    public final BoolValue sun = new BoolValue("Sun", true);
    private volatile String musicWeather;
    private volatile ClientWorld.Properties overriddenProperties;
    private float oldRainGradient;
    private boolean oldRaining;
    private long oldTime;

    public WorldTweaks() {
        super("WorldTweaks", Category.World);
    }

    public static WorldTweaks getActive() {
        Client client = Client.instance;
        if (client == null || client.getModuleManager() == null) return null;

        WorldTweaks module = client.getModuleManager().getModule(WorldTweaks.class);
        return module != null && module.isNativeBehaviorActive() ? module : null;
    }

    @Override
    public void onEnable() {
        if (mc.world != null) oldTime = mc.world.getTimeOfDay();
    }

    @Override
    public void onDisable() {
        restoreWeather();
        if (mc.world != null) mc.world.getLevelProperties().setTimeOfDay(oldTime);
    }

    public String musicWeather() {
        return musicWeather;
    }

    private void restoreWeather() {
        musicWeather = null;
        if (mc.world != null && overriddenProperties == mc.world.getLevelProperties()) {
            overriddenProperties.setRaining(oldRaining);
            mc.world.setRainGradient(oldRainGradient);
        }
        overriddenProperties = null;
    }

    @EventTarget
    private void onPacket(PacketEvent event) {
        if (mc.world == null) return;

        if (event.getPacket() instanceof WorldTimeUpdateS2CPacket packet) {
            oldTime = packet.timeOfDay();
            event.setCancelled(true);
        }

        if (event.getPacket() instanceof GameStateChangeS2CPacket packet && overriddenProperties == mc.world.getLevelProperties()) {
            GameStateChangeS2CPacket.Reason reason = packet.getReason();
            if (reason == GameStateChangeS2CPacket.RAIN_STARTED ||
                    reason == GameStateChangeS2CPacket.RAIN_STOPPED ||
                    reason == GameStateChangeS2CPacket.RAIN_GRADIENT_CHANGED ||
                    reason == GameStateChangeS2CPacket.THUNDER_GRADIENT_CHANGED) {

                if (reason == GameStateChangeS2CPacket.RAIN_STARTED) {
                    oldRaining = true;
                    oldRainGradient = 1;
                }
                if (reason == GameStateChangeS2CPacket.RAIN_STOPPED) {
                    oldRaining = false;
                    oldRainGradient = 0;
                }
                if (reason == GameStateChangeS2CPacket.RAIN_GRADIENT_CHANGED) {
                    oldRainGradient = packet.getValue();
                }
                event.setCancelled(true);
            }
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent event) {
        if (mc.world == null) return;

        setSuffix(String.format("%.1f", ctimeVal.getValue()));

        mc.world.getLevelProperties().setTimeOfDay(ctimeVal.getValue().longValue());

        musicWeather = TritiumMusic.currentWeather();
        String next = musicWeather != null ? musicWeather : weather.getValue();
        if (next.equals("Normal")) {
            if (overriddenProperties != null) restoreWeather();
            return;
        }

        var properties = mc.world.getLevelProperties();
        if (overriddenProperties != properties) {
            oldRaining = properties.isRaining();
            oldRainGradient = mc.world.getRainGradient(1);
            overriddenProperties = properties;
        }
        boolean precipitation = !next.equals("Clear");
        properties.setRaining(precipitation);
        mc.world.setRainGradient(precipitation ? intensity.getValue() : 0);
    }
}
