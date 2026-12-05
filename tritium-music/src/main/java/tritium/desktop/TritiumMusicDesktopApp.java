package tritium.desktop;

import org.lwjgl.opengl.GL11;
import tritium.desktop.input.DesktopKeyboard;
import tritium.desktop.input.DesktopMouse;
import tritium.desktop.input.DesktopTextInput;
import tritium.desktop.media.SystemMediaControls;
import tritium.management.FontManager;
import tritium.ncm.music.CloudMusic;
import tritium.rendering.Framebuffer;
import tritium.rendering.Rect;
import tritium.rendering.StencilClipManager;
import tritium.rendering.animation.Interpolations;
import tritium.rendering.material.UiMaterials;
import tritium.rendering.rendersystem.RenderSystem;
import tritium.screens.ncm.NCMScreen;
import tritium.utils.cursor.CursorUtils;
import tritium.utils.other.multithreading.MultiThreadingUtil;

public final class TritiumMusicDesktopApp {
    private static volatile Throwable lastRenderError;
    private static final FrameRateCounter FRAME_RATE = new FrameRateCounter();
    private static final DesktopPlaybackStore PLAYBACK_STORE = new DesktopPlaybackStore(AppPaths.playbackFile());
    private static SystemMediaControls systemMediaControls;
    private static boolean initialized;

    private TritiumMusicDesktopApp() { }

    /** Runs once in the player's compatibility context on Minecraft's render thread. */
    public static void initialize(java.nio.file.Path legacyMusicStorage) {
        DesktopAppState.markMainThread();
        DesktopAppState.loadPreferences();
        DesktopAppState.setRunning(true);
        DesktopCookieStore.importLegacyLogin(legacyMusicStorage, AppPaths.cookieFile());

        initializeOpenGL();
        new FontManager().init();
        DesktopTextInput.install();
        systemMediaControls = SystemMediaControls.start();
        MultiThreadingUtil.runAsync(TritiumMusicDesktopApp::initializeMusicSession);
        DesktopAppState.api().displayScreen(NCMScreen.getInstance());
        DesktopAppState.minecraft().setConnected(true);
        DesktopAppState.mcp().reconcile(DesktopAppState.preferences());
        DesktopAppState.hudManager().start(false);
        initialized = true;
    }

    public static boolean draw() {
        DesktopAppState.pumpMainThreadTasks();
        DesktopKeyboard.finishPoll();
        boolean closeRequested = handleInput();
        renderFrame();
        FRAME_RATE.recordFrame(System.nanoTime());
        return closeRequested;
    }

    public static void clearInput() {
        DesktopTextInput.clearFocus();
        DesktopKeyboard.clearEvents();
        DesktopMouse.clearEvents();
    }

    private static void initializeMusicSession() {
        var savedPlayback = PLAYBACK_STORE.load();
        try {
            CloudMusic.initNCM();
        } finally {
            // Use the restored cookie for fresh song URLs, and serialize startup with UI actions/exit.
            DesktopAppState.runOnMainThread(() -> {
                if (DesktopAppState.isRunning()) CloudMusic.restorePlayback(savedPlayback);
            });
        }
    }

    private static void initializeOpenGL() {
        RenderSystem.updateDisplayMetrics();
        GL11.glViewport(0, 0, RenderSystem.getFramebufferWidth(), RenderSystem.getFramebufferHeight());
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadIdentity();
        GL11.glOrtho(0, RenderSystem.getWidth(), RenderSystem.getHeight(), 0, 1000, 3000);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadIdentity();
        GL11.glTranslated(0, 0, -2000);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glClearColor(0.08F, 0.08F, 0.08F, 1.0F);
    }

    private static boolean handleInput() {
        boolean closeRequested = false;
        DesktopTextInput.pump();
        while (DesktopKeyboard.next()) {
            if (!DesktopTextInput.ownsKeyboard() && DesktopAppState.screenManager().getCurrentScreen() != null) {
                int key = DesktopKeyboard.getEventKey();
                boolean consumed = NCMScreen.getInstance().handleKey(DesktopKeyboard.getEventCharacter(), key);
                if (!consumed && key == DesktopKeyboard.KEY_ESCAPE) closeRequested = true;
            }
        }

        for (DesktopMouse.ButtonEvent event; (event = DesktopMouse.nextButton()) != null;) {
            var screen = DesktopAppState.screenManager().getCurrentScreen();
            if (screen == null) continue;
            int eventX = RenderSystem.toLogicalMouseX(event.x());
            int eventY = RenderSystem.toLogicalMouseY(event.y());
            if (event.pressed()) {
                screen.mouseClicked(eventX, eventY, event.button());
            } else {
                screen.mouseReleased(eventX, eventY, event.button());
            }
        }
        return closeRequested;
    }

    private static void renderFrame() {
        Framebuffer.updateMcFramebuffer();
        Interpolations.calcFrameDelta();
        AppTheme.beginFrame();
        CursorUtils.resetOverride();
        DesktopTextInput.beginFrame();

        prepareFrameState();
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);

        int mouseX = RenderSystem.toLogicalMouseX(DesktopMouse.getX());
        int mouseY = RenderSystem.toLogicalMouseY(DesktopMouse.getY());
        if (DesktopAppState.screenManager().getCurrentScreen() != null) {
            try {
                DesktopAppState.screenManager().getCurrentScreen().drawScreen(mouseX, mouseY);
                lastRenderError = null;
            } catch (Throwable t) {
                if (lastRenderError == null || lastRenderError.getClass() != t.getClass()
                        || !java.util.Objects.equals(lastRenderError.getMessage(), t.getMessage())) {
                    t.printStackTrace();
                    lastRenderError = t;
                }
                renderFatalOverlay(t);
            }
        }

        if (DesktopAppState.preferences().showFps().getValue()) {
            renderFpsOverlay();
        }
        AutoMixDebugOverlay.render();
        AudioEffectDebugOverlay.render();
        CursorUtils.setOverride();
        DesktopTextInput.endFrame();
    }

    private static void renderFpsOverlay() {
        String text = FRAME_RATE.fps() + " FPS";
        double width = FontManager.pf14bold.getStringWidthD(text) + 20;
        double x = RenderSystem.getWidth() - width - 10;
        Rect.draw(x, 10, width, 26, 0xDD181818);
        FontManager.pf14bold.drawString(text, x + 10, 23 - FontManager.pf14bold.getHeight() * .5,
                0xFFFFFFFF);
    }

    private static void renderFatalOverlay(Throwable throwable) {
        double width = RenderSystem.getWidth();
        double height = RenderSystem.getHeight();
        Rect.draw(0, 0, width, height, 0xFF1E1E1E);
        double cardWidth = Math.min(640, width - 80);
        double cardHeight = 160;
        double x = width * 0.5 - cardWidth * 0.5;
        double y = height * 0.5 - cardHeight * 0.5;
        Rect.draw(x, y, cardWidth, cardHeight, 0xFF242424);
        Rect.draw(x, y, 6, cardHeight, 0xFFC30218);
        FontManager.pf25bold.drawString("Tritium Music render error", x + 24, y + 28, 0xFFFFFFFF);
        FontManager.pf18.drawString(throwable.getClass().getSimpleName() + ": " + String.valueOf(throwable.getMessage()), x + 24, y + 72, 0xFFCFCFCF);
        FontManager.pf14.drawString("See terminal output for stack trace.", x + 24, y + 112, 0xFF888888);
    }

    private static void prepareFrameState() {
        RenderSystem.updateDisplayMetrics();

        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        StencilClipManager.clear();
        StencilClipManager.disableStencilTest();
        GL11.glColorMask(true, true, true, true);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glClearColor(0.1176F, 0.1176F, 0.1176F, 1.0F);

        GL11.glViewport(0, 0, RenderSystem.getFramebufferWidth(), RenderSystem.getFramebufferHeight());
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadIdentity();
        GL11.glOrtho(0, RenderSystem.getWidth(), RenderSystem.getHeight(), 0, 1000, 3000);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadIdentity();
        GL11.glTranslated(0, 0, -2000);
    }

    public static void shutdown() {
        if (!initialized) return;
        initialized = false;
        DesktopAppState.mcp().close();
        DesktopAppState.minecraft().close();
        if (systemMediaControls != null) systemMediaControls.close();
        clearInput();
        DesktopTextInput.close();
        DesktopAppState.setRunning(false);
        try {
            PLAYBACK_STORE.save(CloudMusic.capturePlaybackSession());
        } catch (Throwable t) {
            t.printStackTrace();
        }
        try {
            DesktopAppState.savePreferences();
        } catch (Throwable t) {
            t.printStackTrace();
        }
        try {
            CloudMusic.shutdown();
        } catch (Throwable t) {
            t.printStackTrace();
        }
        try {
            DesktopAppState.hudManager().stop();
        } catch (Throwable t) {
            t.printStackTrace();
        }
        try {
            FontManager.deleteLoadedTextures();
        } catch (Throwable t) {
            t.printStackTrace();
        }
        var screen = NCMScreen.getInstance();
        if (screen.musicLyricsPanel != null) screen.musicLyricsPanel.dispose();
        UiMaterials.release();
        DesktopAppState.background().close();
    }
}
