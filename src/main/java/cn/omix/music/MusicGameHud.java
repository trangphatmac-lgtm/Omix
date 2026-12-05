package cn.omix.music;

import cn.omix.event.impl.Render3DEvent;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import tritium.desktop.DesktopAppState;
import tritium.desktop.input.DesktopKeyboard;
import tritium.desktop.minecraft.MinecraftConnectionManager;
import tritium.minecraft.runtime.lyric.HudArtwork;
import tritium.minecraft.runtime.lyric.HudInput;
import tritium.minecraft.runtime.lyric.HudPainter;
import tritium.utils.other.multithreading.MultiThreadingUtil;

import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

final class MusicGameHud implements AutoCloseable {
    private final MinecraftClient client;
    private final MinecraftConnectionManager connection = DesktopAppState.minecraft();
    private final HudPainter painter = new HudPainter();
    private final HudInput input = new HudInput(event -> {
        if ("edit".equals(event.action)) connection.setEditing(event.enabled);
        else DesktopAppState.preferences().minecraft().apply(event);
    });
    private final boolean[] keys = new boolean[256];
    private final Map<String, MusicHudTexture> textures = new HashMap<>();
    private final MusicWorldLyrics worldLyrics;
    private BufferedImage previousCover;
    private volatile CompletableFuture<HudArtwork> pendingArtwork;
    private Object world;

    MusicGameHud(MinecraftClient client) {
        this.client = client;
        worldLyrics = new MusicWorldLyrics(client);
    }

    void tick() {
        if (world != client.world) {
            world = client.world;
            worldLyrics.reset();
        }
        if (!connection.connected() || client.world == null) {
            if (client.currentScreen instanceof MusicHudEditor editor) editor.close();
            return;
        }

        var config = connection.config();
        var window = client.getWindow();
        boolean inEditor = client.currentScreen instanceof MusicHudEditor;
        boolean gameKeys = client.currentScreen == null || inEditor;
        for (int i = 1; i < keys.length; i++) {
            int key = DesktopKeyboard.glfwKey(i);
            keys[i] = key != 0 && org.lwjgl.glfw.GLFW.glfwGetKey(window.getHandle(), key) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
        }
        if (input.keys(config, gameKeys, keys)) connection.setConnected(false);

        if (connection.editing() && !inEditor && (client.currentScreen == null || client.currentScreen instanceof TritiumMusicScreen)) {
            Screen parent = client.currentScreen;
            input.edit(true);
            client.setScreen(new MusicHudEditor(this, parent));
        } else if (!connection.editing() && client.currentScreen instanceof MusicHudEditor editor) {
            editor.close();
        }
    }

    void render(DrawContext context, boolean preview) {
        if (!connection.connected() || client.world == null) return;
        var config = connection.config();
        var state = MinecraftConnectionManager.captureState(config.find("musicSpectrum").absoluteVolume);
        var track = connection.track();
        long now = System.currentTimeMillis();
        String toast = connection.takeToast();
        if (toast != null) painter.toast(toast, now);

        var window = client.getWindow();
        int width = window.getScaledWidth(), height = window.getScaledHeight();
        int density = window.getScaleFactor();
        for (var module : config.modules) {
            if (!module.isHud() || !preview && !module.enabled) continue;
            if ("musicInfo".equals(module.id)) updateArtwork(state.trackId);
            if (!preview && "musicToast".equals(module.id) && !painter.toastVisible(now, module.holdSeconds)) continue;
            double[] bounds = preview ? module.bounds(width, height) : painter.bounds(module, state, width, height, now, false);
            var image = painter.paint(module, track, state, state.positionMillis,
                    bounds[2], bounds[3], density, now, preview, config.accent);
            var texture = textures.computeIfAbsent(module.id, id -> new MusicHudTexture(client, id)).update(image);
            double[] area = HudPainter.textureBounds(module, bounds);
            int x = (int) Math.round(area[0]), y = (int) Math.round(area[1]);
            context.drawTexturedQuad(texture, x, y, (int) Math.round(area[0] + area[2]),
                    (int) Math.round(area[1] + area[3]), 0, 1, 0, 1);
            if (preview) {
                int left = (int) Math.round(bounds[0]), top = (int) Math.round(bounds[1]);
                int right = (int) Math.round(bounds[0] + bounds[2]), bottom = (int) Math.round(bounds[1] + bounds[3]);
                context.drawStrokedRectangle(left, top, right - left, bottom - top, 0xFF000000 | config.accent);
                context.fill(right - 6, bottom - 6, right, bottom, config.accent);
            }
        }
    }

    private void updateArtwork(long trackId) {
        BufferedImage cover = connection.artwork(trackId);
        if (cover != previousCover) {
            previousCover = cover;
            var next = new CompletableFuture<HudArtwork>();
            pendingArtwork = next;
            MultiThreadingUtil.runAsync(() -> {
                if (pendingArtwork == next) {
                    try {
                        next.complete(new HudArtwork(cover));
                    } catch (RuntimeException failure) {
                        next.completeExceptionally(failure);
                    }
                }
            });
        }
        CompletableFuture<HudArtwork> job = pendingArtwork;
        if (job != null && job.isDone()) {
            pendingArtwork = null;
            if (!job.isCompletedExceptionally()) painter.artwork(job.join());
        }
    }

    void renderWorld(Render3DEvent event) {
        if (!connection.connected()) {
            worldLyrics.reset();
            return;
        }
        var module = connection.config().find("worldLyrics");
        if (!module.enabled) {
            worldLyrics.reset();
            return;
        }
        worldLyrics.render(event, connection.track(), MinecraftConnectionManager.captureState(false), module);
    }

    String editorHint() { return connection.config().editorHint; }

    boolean mouse(double x, double y, int button, boolean pressed, int wheel, int width, int height) {
        if (!connection.connected()) return false;
        return input.mouse(connection.config(), true, x, y, button, pressed, wheel, width, height);
    }

    void move(double x, double y, int width, int height) {
        if (connection.connected()) input.tick(connection.config(), true, x, y, width, height);
    }

    void closeEditor() {
        input.close(connection.config());
        connection.setEditing(false);
    }

    @Override
    public void close() {
        pendingArtwork = null;
        textures.values().forEach(MusicHudTexture::close);
        textures.clear();
        worldLyrics.close();
    }
}
