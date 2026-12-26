package cn.omix.music;

import cn.omix.Client;
import cn.omix.event.impl.Render3DEvent;
import cn.omix.module.ModuleManager;
import cn.omix.module.impl.render.MusicInfo;
import cn.omix.module.impl.render.MusicLyrics;
import cn.omix.module.impl.render.MusicSpectrum;
import cn.omix.module.impl.render.MusicToast;
import cn.omix.module.impl.render.WorldLyrics;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.toast.Toast;
import org.lwjgl.glfw.GLFW;
import tritium.desktop.AppTheme;
import tritium.desktop.DesktopAppState;
import tritium.desktop.minecraft.MinecraftConnectionManager;
import tritium.minecraft.protocol.HudConfig;
import tritium.minecraft.protocol.PlaybackState;
import tritium.minecraft.runtime.lyric.HudArtwork;
import tritium.minecraft.runtime.lyric.HudPainter;
import tritium.utils.other.multithreading.MultiThreadingUtil;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

final class MusicGameHud implements AutoCloseable {
    private static final int DEFAULT_ACCENT = 0xFFD60017;

    private final MinecraftClient client;
    private final HudPainter painter = new HudPainter();
    private final Map<String, MusicHudTexture> textures = new HashMap<>();
    private final MusicWorldLyrics worldLyrics;
    private BufferedImage previousCover;
    private volatile CompletableFuture<HudArtwork> pendingArtwork;
    private Object world;
    private String draggingId;
    private boolean resizing;
    private boolean wasLeftPressed;
    private double grabX, grabY;

    MusicGameHud(MinecraftClient client) {
        this.client = client;
        worldLyrics = new MusicWorldLyrics(client);
    }

    void tick(boolean initialized) {
        if (world != client.world) {
            world = client.world;
            worldLyrics.reset();
        }
        if (client.world == null || !(client.currentScreen instanceof ChatScreen)) {
            resetDrag();
        }
        updateToast(initialized);
    }

    private void updateToast(boolean initialized) {
        var manager = client.getToastManager();
        var request = initialized ? DesktopAppState.minecraft().takeToast() : null;
        var toastModule = module(MusicToast.class);
        boolean showTrack = initialized && client.world != null && toastModule != null && toastModule.isEnabled();
        var existing = manager.getToast(TritiumNowPlayingToast.class, Toast.TYPE);
        if (existing != null && (!showTrack && !existing.isPreview() || !initialized)) existing.dismiss();
        if (request != null && (showTrack || initialized && request.preview())) {
            TritiumNowPlayingToast.show(manager, request.text(), request.preview());
        }
    }

    void render(DrawContext context, boolean initialized, boolean preview) {
        if (client.world == null || (client.options.hudHidden && !preview)) return;
        List<HudConfig.Module> hudModules = collectEnabledHudModules();
        if (hudModules.isEmpty()) return;

        MusicSpectrum spectrum = module(MusicSpectrum.class);
        PlaybackState state = initialized
                ? MinecraftConnectionManager.captureState(spectrum == null || spectrum.isAbsoluteVolume())
                : new PlaybackState().normalize();
        PlaybackState.Track track = initialized ? DesktopAppState.minecraft().track() : new PlaybackState.Track();
        int accent = initialized ? AppTheme.accent() : DEFAULT_ACCENT;
        long now = System.currentTimeMillis();

        var window = client.getWindow();
        int width = window.getScaledWidth(), height = window.getScaledHeight();
        int density = window.getScaleFactor();
        for (var module : hudModules) {
            if ("musicInfo".equals(module.id) && initialized) updateArtwork(state.trackId);
            double[] bounds = preview ? module.bounds(width, height) : painter.bounds(module, state, width, height, now, false);
            var image = painter.paint(module, track, state, state.positionMillis,
                    bounds[2], bounds[3], density, now, preview);
            var texture = textures.computeIfAbsent(module.id, id -> new MusicHudTexture(client, id)).update(image);
            double[] area = HudPainter.textureBounds(module, bounds);
            int x = (int) Math.round(area[0]), y = (int) Math.round(area[1]);
            context.drawTexturedQuad(texture, x, y, (int) Math.round(area[0] + area[2]),
                    (int) Math.round(area[1] + area[3]), 0, 1, 0, 1);
            if (preview) {
                int left = (int) Math.round(bounds[0]), top = (int) Math.round(bounds[1]);
                int right = (int) Math.round(bounds[0] + bounds[2]), bottom = (int) Math.round(bounds[1] + bounds[3]);
                context.drawStrokedRectangle(left, top, right - left, bottom - top, 0xFF000000 | accent);
                if (isResizable(module.id)) {
                    context.fill(right - 6, bottom - 6, right, bottom, 0xFF000000 | accent);
                }
            }
        }
    }

    void onChatScreen(double mouseX, double mouseY) {
        if (client.world == null) {
            resetDrag();
            return;
        }
        boolean pressed = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean justPressed = pressed && !wasLeftPressed;
        wasLeftPressed = pressed;
        if (!pressed) {
            draggingId = null;
            resizing = false;
            return;
        }
        var window = client.getWindow();
        int screenWidth = window.getScaledWidth();
        int screenHeight = window.getScaledHeight();
        List<HudConfig.Module> hudModules = collectEnabledHudModules();
        if (justPressed && draggingId == null) {
            for (int i = hudModules.size() - 1; i >= 0; i--) {
                HudConfig.Module module = hudModules.get(i);
                double[] bounds = module.bounds(screenWidth, screenHeight);
                if (mouseX < bounds[0] || mouseY < bounds[1]
                        || mouseX > bounds[0] + bounds[2] || mouseY > bounds[1] + bounds[3]) {
                    continue;
                }
                draggingId = module.id;
                resizing = isResizable(module.id)
                        && mouseX >= bounds[0] + bounds[2] - 10
                        && mouseY >= bounds[1] + bounds[3] - 10;
                grabX = resizing ? bounds[0] : mouseX - bounds[0];
                grabY = resizing ? bounds[1] : mouseY - bounds[1];
                break;
            }
        }
        if (draggingId != null) {
            applyDrag(draggingId, mouseX, mouseY, screenWidth, screenHeight);
        }
    }

    private void applyDrag(String id, double mouseX, double mouseY, int screenWidth, int screenHeight) {
        HudConfig.Module module = hudModuleById(id);
        if (module == null || !module.enabled) {
            draggingId = null;
            resizing = false;
            return;
        }
        if (resizing && isResizable(id)) {
            double nextWidth = HudConfig.clamp((mouseX - grabX) / module.scale, 100.0, Math.min(1920.0, screenWidth / module.scale));
            double nextHeight = HudConfig.clamp((mouseY - grabY) / module.scale, 24.0, Math.min(720.0, screenHeight / module.scale));
            double nextX = HudConfig.clamp(grabX / Math.max(1.0, screenWidth - nextWidth * module.scale), 0.0, 1.0);
            double nextY = HudConfig.clamp(grabY / Math.max(1.0, screenHeight - nextHeight * module.scale), 0.0, 1.0);
            updateModuleLayout(id, nextX, nextY, nextWidth, nextHeight);
        } else {
            double[] bounds = module.bounds(screenWidth, screenHeight);
            double nextX = HudConfig.clamp((mouseX - grabX) / Math.max(1.0, screenWidth - bounds[2]), 0.0, 1.0);
            double nextY = HudConfig.clamp((mouseY - grabY) / Math.max(1.0, screenHeight - bounds[3]), 0.0, 1.0);
            updateModuleLayout(id, nextX, nextY, module.width, module.height);
        }
    }

    private void updateModuleLayout(String id, double x, double y, double width, double height) {
        switch (id) {
            case "musicInfo" -> {
                MusicInfo info = module(MusicInfo.class);
                if (info != null) info.setPosition(x, y);
            }
            case "musicLyrics" -> {
                MusicLyrics lyrics = module(MusicLyrics.class);
                if (lyrics != null) lyrics.setLayout(x, y, width, height);
            }
            case "musicSpectrum" -> {
                MusicSpectrum spectrum = module(MusicSpectrum.class);
                if (spectrum != null) spectrum.setLayout(x, y, width, height);
            }
            default -> { }
        }
    }

    private static boolean isResizable(String id) {
        return "musicLyrics".equals(id) || "musicSpectrum".equals(id);
    }

    private void resetDrag() {
        draggingId = null;
        resizing = false;
        wasLeftPressed = false;
    }

    private List<HudConfig.Module> collectEnabledHudModules() {
        List<HudConfig.Module> result = new ArrayList<>(3);
        MusicInfo info = module(MusicInfo.class);
        if (info != null && info.isEnabled()) result.add(info.toHudModule());
        MusicLyrics lyrics = module(MusicLyrics.class);
        if (lyrics != null && lyrics.isEnabled()) result.add(lyrics.toHudModule());
        MusicSpectrum spectrum = module(MusicSpectrum.class);
        if (spectrum != null && spectrum.isEnabled()) result.add(spectrum.toHudModule());
        return result;
    }

    private HudConfig.Module hudModuleById(String id) {
        return switch (id) {
            case "musicInfo" -> {
                MusicInfo info = module(MusicInfo.class);
                yield info == null ? null : info.toHudModule();
            }
            case "musicLyrics" -> {
                MusicLyrics lyrics = module(MusicLyrics.class);
                yield lyrics == null ? null : lyrics.toHudModule();
            }
            case "musicSpectrum" -> {
                MusicSpectrum spectrum = module(MusicSpectrum.class);
                yield spectrum == null ? null : spectrum.toHudModule();
            }
            default -> null;
        };
    }

    private static <T extends cn.omix.module.Module> T module(Class<T> type) {
        if (Client.instance == null) return null;
        ModuleManager manager = Client.instance.getModuleManager();
        return manager == null ? null : manager.getModule(type);
    }

    private void updateArtwork(long trackId) {
        BufferedImage cover = DesktopAppState.minecraft().artwork(trackId);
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

    TritiumMusic.LyricLayer renderWorld(Render3DEvent event, boolean initialized, boolean reflection) {
        WorldLyrics module = module(WorldLyrics.class);
        if (!initialized || module == null || !module.isEnabled()) {
            if (!reflection) worldLyrics.reset();
            return null;
        }
        if (!reflection && worldLyrics.drawPrepared(event)) return null;
        return worldLyrics.render(event, DesktopAppState.minecraft().track(),
                MinecraftConnectionManager.captureState(false), module.toHudModule(), reflection);
    }

    @Override
    public void close() {
        pendingArtwork = null;
        textures.values().forEach(MusicHudTexture::close);
        textures.clear();
        worldLyrics.close();
    }
}
