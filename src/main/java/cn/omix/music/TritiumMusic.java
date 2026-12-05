package cn.omix.music;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

import java.awt.GraphicsEnvironment;
import java.util.Locale;

/** Fabric entrypoint and the existing Omix module's player service. */
public final class TritiumMusic implements PreLaunchEntrypoint {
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
}
