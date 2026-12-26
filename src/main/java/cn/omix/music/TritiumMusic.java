package cn.omix.music;

import cn.omix.event.impl.Render3DEvent;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import tritium.minecraft.runtime.lyric.WorldLyricScene;
import tritium.ncm.music.lyrics.LyricDocument;

import java.awt.GraphicsEnvironment;
import java.util.Locale;
import java.util.regex.Pattern;

/** Fabric entrypoint and the existing Omix module's player service. */
public final class TritiumMusic implements PreLaunchEntrypoint {
    private static final Pattern WEATHER = Pattern.compile("rain|snow", Pattern.CASE_INSENSITIVE);

    @Override
    public void onPreLaunch() {
        // Cache the desktop capability before Minecraft's Main forces AWT headless.
        // Tritium uses Swing for system HUD windows and file pickers; this creates no windows.
        if (Boolean.getBoolean("java.awt.headless")) return;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("mac")) return;
        if (os.contains("linux") && System.getenv("DISPLAY") == null) return;
        GraphicsEnvironment.isHeadless();
    }

    public static void register() { TritiumMusicRuntime.INSTANCE.register(); }
    public static void open(boolean fullscreen) { TritiumMusicRuntime.INSTANCE.open(fullscreen); }
    public static void close() { TritiumMusicRuntime.INSTANCE.close(); }
    public static String currentWeather() { return TritiumMusicRuntime.INSTANCE.currentWeather(); }

    /** Borrowed textures, valid only for the current world render. */
    public record LyricLayer(int color, int depth, WorldLyricScene.Frame frame, boolean occluded) {}

    public static LyricLayer reflectLyrics(Render3DEvent event) {
        return TritiumMusicRuntime.INSTANCE.reflectLyrics(event);
    }

    static String matchWeather(String title, LyricDocument lyrics) {
        String weather = matchWeather(title);
        if (weather != null) return weather;
        for (var line : lyrics.lines()) {
            weather = matchWeather(line.text());
            if (weather == null) weather = matchWeather(line.translation());
            if (weather != null) return weather;
        }
        return null;
    }

    private static String matchWeather(String text) {
        if (text == null) return null;
        var match = WEATHER.matcher(text);
        if (!match.find()) return null;
        return match.group().equalsIgnoreCase("rain") ? "Rain" : "Snow";
    }
}
