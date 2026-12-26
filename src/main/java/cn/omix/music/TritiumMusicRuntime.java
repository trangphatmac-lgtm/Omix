package cn.omix.music;

import cn.omix.Client;
import cn.omix.event.base.annotation.EventTarget;
import cn.omix.event.impl.ChatScreenEvent;
import cn.omix.event.impl.Render3DEvent;
import cn.omix.util.webui.WebPanelLayout;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.util.Identifier;
import tritium.desktop.AppPaths;
import tritium.desktop.DesktopAppState;
import tritium.desktop.DesktopWindow;
import tritium.desktop.TritiumMusicDesktopApp;
import tritium.desktop.input.DesktopKeyboard;
import tritium.desktop.input.DesktopMouse;
import tritium.ncm.music.CloudMusic;
import tritium.ncm.music.dto.Music;
import tritium.ncm.music.lyrics.LyricDocument;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

final class TritiumMusicRuntime {
    static final TritiumMusicRuntime INSTANCE = new TritiumMusicRuntime();
    private static final float HALF_SCREEN_UI_SCALE_MULTIPLIER = 1.25f;
    private final MinecraftClient client = MinecraftClient.getInstance();
    private MusicRenderTarget target;
    private MusicGameHud hud;
    private Music weatherSong;
    private LyricDocument weatherLyrics;
    private String trackWeather;
    private RuntimeException failure;
    private boolean initialized, closeRequested;
    private long renderAt;

    void register() {
        AppPaths.useMinecraftConfigDirectory(client.runDirectory.toPath().resolve("Omix/tritium-music"));
        ClientTickEvents.END_CLIENT_TICK.register(ignored -> tick());
        HudElementRegistry.addLast(Identifier.of("omix", "tritium_music"), (context, counter) -> {
            if (hud != null) hud.render(context, initialized, client.currentScreen instanceof ChatScreen);
        });
        Client.instance.getEventManager().register(this);
    }

    void open(boolean fullscreen) {
        if (client.currentScreen instanceof TritiumMusicScreen) return;
        client.setScreen(new TritiumMusicScreen(this, client.currentScreen, fullscreen));
    }

    void showPanel() {
        DesktopWindow.setVisible(true);
        closeRequested = false;
        renderAt = 0;
    }

    void hidePanel() {
        DesktopWindow.setVisible(false);
        DesktopWindow.setCursorShape(org.lwjgl.glfw.GLFW.GLFW_ARROW_CURSOR);
        if (initialized) {
            // Keep the desktop screen and its navigation state live while the panel is hidden.
            TritiumMusicDesktopApp.clearInput();
            DesktopAppState.background().pause();
        }
    }

    boolean renderPanel(DrawContext context, WebPanelLayout panel, boolean fullscreen) {
        if (failure != null) return false;
        var window = client.getWindow();
        double density = window.getFramebufferWidth() / (double) Math.max(1, window.getWidth());
        DesktopWindow.updatePanel(Math.max(1, (int) Math.round(panel.width() / density)),
                Math.max(1, (int) Math.round(panel.height() / density)),
                panel.width(), panel.height(),
                window.getX() + (int) Math.round(panel.x() / density),
                window.getY() + (int) Math.round(panel.y() / density),
                fullscreen ? 1.0f : HALF_SCREEN_UI_SCALE_MULTIPLIER);
        try {
            long now = System.nanoTime();
            if (target == null || now >= renderAt) {
                if (target == null) {
                    AppPaths.migrateLegacyConfig();
                    target = new MusicRenderTarget(client);
                    DesktopWindow.attach(window.getHandle());
                    DesktopKeyboard.attach(window.getHandle());
                    DesktopMouse.attach(window.getHandle());
                    DesktopKeyboard.enableRepeatEvents(true);
                }
                target.resize(panel.width(), panel.height());
                target.inContext(() -> {
                    if (!initialized) {
                        TritiumMusicDesktopApp.initialize(client.runDirectory.toPath().resolve("Omix/webui/music-storage.json"));
                        initialized = true;
                    }
                    closeRequested |= TritiumMusicDesktopApp.draw();
                    target.capture(panel.cornerRadius());
                });
                target.upload();
                int cap = DesktopAppState.preferences().maxFps().getValue().intValue();
                renderAt = cap >= tritium.desktop.MusicPreferences.UNLIMITED_FPS ? now
                        : now + TimeUnit.SECONDS.toNanos(1) / Math.max(1, cap);
            }
            double scale = window.getScaleFactor();
            int x = (int) Math.round(panel.x() / scale);
            int y = (int) Math.round(panel.y() / scale);
            int right = panel.width() == window.getFramebufferWidth() ? window.getScaledWidth()
                    : (int) Math.round((panel.x() + panel.width()) / scale);
            int bottom = panel.height() == window.getFramebufferHeight() ? window.getScaledHeight()
                    : (int) Math.round((panel.y() + panel.height()) / scale);
            context.drawTexturedQuad(MusicRenderTarget.TEXTURE, x, y, right, bottom, 0, 1, 1, 0);
            return true;
        } catch (IOException | RuntimeException | LinkageError error) {
            failure = new IllegalStateException(error.getMessage(), error);
            Client.logger.error("Tritium Music panel failed", error);
            return false;
        }
    }

    String currentWeather() {
        if (!initialized) return null;
        var player = CloudMusic.player;
        var song = CloudMusic.currentlyPlaying;
        if (song == null || player == null || player.isFinished() || player.isPausing()) return null;

        var lyrics = CloudMusic.lyricsFor(song);
        if (song != weatherSong || lyrics != weatherLyrics) {
            weatherSong = song;
            weatherLyrics = lyrics;
            trackWeather = TritiumMusic.matchWeather(song.getName(), lyrics);
        }
        return trackWeather;
    }

    private void tick() {
        if (initialized) {
            if (DesktopAppState.hasPendingTasks()) target.inContext(DesktopAppState::pumpMainThreadTasks);
            DesktopAppState.pumpHostTasks();
            DesktopAppState.hudManager().pump();
        }
        if (hud == null) hud = new MusicGameHud(client);
        hud.tick(initialized);
    }

    @EventTarget
    public void onChatScreen(ChatScreenEvent event) {
        if (hud != null) hud.onChatScreen(event.getMouseX(), event.getMouseY());
    }

    @EventTarget
    public void renderWorld(Render3DEvent event) {
        if (hud != null) hud.renderWorld(event, initialized, false);
    }

    TritiumMusic.LyricLayer reflectLyrics(Render3DEvent event) {
        return hud == null || !initialized ? null : hud.renderWorld(event, true, true);
    }

    boolean failed() { return failure != null; }
    String failureMessage() { return failure.getMessage() == null ? "Unable to render" : failure.getMessage(); }

    boolean takeCloseRequest() {
        boolean requested = closeRequested;
        closeRequested = false;
        return requested;
    }

    void close() {
        if (hud != null) hud.close();
        if (target != null) {
            try {
                target.inContext(TritiumMusicDesktopApp::shutdown);
            } finally {
                target.close();
                target = null;
                DesktopWindow.detach();
            }
        }
    }
}
