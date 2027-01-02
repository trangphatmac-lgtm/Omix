package cn.omix.ui.panel;

import cn.omix.Client;
import cn.omix.config.Config;
import cn.omix.config.ConfigManager;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.render.ClickGui;
import cn.omix.module.value.Value;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ColorValue;
import cn.omix.module.value.impl.KeyValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.MultiBoolValue;
import cn.omix.module.value.impl.RangeValue;
import cn.omix.module.value.impl.SliderValue;
import cn.omix.module.value.impl.TextValue;
import cn.omix.ui.panel.PanelNvg.Icon;
import cn.omix.ui.panel.PanelStateStore.View;
import cn.omix.util.misc.KeyUtil;
import cn.omix.util.opai.layout.HudLayouts;
import cn.omix.util.opai.render.HudBackdrop;
import cn.omix.util.opai.render.NVGRenderer;
import cn.omix.util.opai.render.NanoGui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.awt.Color;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.lwjgl.nanovg.NanoVG.*;

/**
 * Native NanoVG replacement for the legacy Web ClickGUI ("Panel" mode), faithfully replicating
 * the visual design, layout, animations, light/dark themes, module browser, all 7 setting types,
 * keybinding, and configuration manager of {@code ClickGuiScreen.svelte}.
 */
public final class PanelClickGuiScreen extends Screen implements NanoGui {
    // Exact logical shell geometry matching ClickGuiScreen.svelte (.window-shell)
    private static final float W = 1160f;
    private static final float H = 735f;
    private static final float SHELL_RADIUS = 28f;
    private static final float PANEL_RADIUS = 18f;
    private static final float SIDEBAR_W = 74f;
    private static final float TITLEBAR_H = 58f;
    private static final float STATUSBAR_H = 27f;
    private static final float WORKSPACE_PAD = 16f;
    private static final float WORKSPACE_GAP = 16f;
    private static final float PANEL_HEAD_H = 71f;
    private static final float MODULE_META_H = 53f;
    private static final int MAX_CONFIG_NAME_LEN = 48;
    private static final int MAX_TEXT_VALUE_LEN = 256;
    private static final int MAX_SEARCH_LEN = 64;
    private static final long TOAST_DURATION_MS = 2600L;

    private enum FocusField {
        NONE,
        SEARCH,
        CONFIG_CREATE,
        TEXT_SETTING,
        COLOR_HEX
    }

    private enum DragKind {
        NONE,
        SLIDER,
        COLOR_SB,
        COLOR_HUE
    }

    private record HitRegion(float x, float y, float w, float h, Runnable onLeft, Runnable onRight) {
        boolean contains(float px, float py) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }
    }

    private record TooltipOverlay(String text, float x, float cy) {
    }

    private final PanelStateStore store;

    // Viewport mapping (Minecraft scaled GUI coords <-> logical 1160x735 coords)
    private float panelGuiX, panelGuiY, panelGuiW, panelGuiH, uiScale = 1f;

    // Lifecycle & animation
    private float openProgress = 0f;
    private boolean closing = false;
    private boolean detached = true;
    private int ignoredOpeningKey = GLFW.GLFW_KEY_UNKNOWN;
    private long lastFrameNs = 0L;
    private float dt = 1f / 60f;
    private int frameCounter = 0;
    private final Map<String, float[]> anims = new HashMap<>();

    // Navigation state (synced with PanelStateStore)
    private View view = View.MODULES;
    private String activeCategory = Category.Combat.name();
    private String selectedModuleName = "";
    private String search = "";
    private String selectedConfig = "";
    private String configNameInput = "";

    // Scroll state (current, target, max, viewport bounds for wheel routing)
    private float moduleScroll = 0f, moduleTargetScroll = 0f, moduleMaxScroll = 0f;
    private float settingsScroll = 0f, settingsTargetScroll = 0f, settingsMaxScroll = 0f;
    private float configScroll = 0f, configTargetScroll = 0f, configMaxScroll = 0f;
    private float modeMenuScroll = 0f, modeMenuTargetScroll = 0f, modeMenuMaxScroll = 0f;
    private float modListX0, modListY0, modListX1, modListY1;
    private float setListX0, setListY0, setListX1, setListY1;
    private float cfgListX0, cfgListY0, cfgListX1, cfgListY1;
    private float modeMenuX0, modeMenuY0, modeMenuX1, modeMenuY1;

    // Active interactions & popovers
    private FocusField focusField = FocusField.NONE;
    private boolean focusAcquiredThisClick = false;
    private TextValue focusedTextValue = null;
    private String textEditBuffer = "";
    private long lastTypedAt = System.currentTimeMillis();

    private Module bindingModule = null;
    private KeyValue bindingKeyValue = null;

    private ModeValue openModeValue = null;
    private float openModeAnchorX, openModeAnchorY, openModeAnchorW, openModeAnchorH;

    private ColorValue openColorValue = null;
    private float openColorAnchorX, openColorAnchorY, openColorAnchorW, openColorAnchorH;
    private String colorHexBuffer = "";
    private float colorSbX, colorSbY, colorSbW, colorSbH;
    private float colorHueX, colorHueY, colorHueW, colorHueH;

    private String pendingDeleteConfig = null;

    private DragKind dragKind = DragKind.NONE;
    private SliderValue draggingSlider = null;
    private SliderValue.Thumb sliderThumb;
    private float draggingSliderX, draggingSliderW;

    // Toast notification
    private String toastText = "";
    private boolean toastError = false;
    private long toastAt = 0L;

    // Per-frame pointer, clip stack, hit regions, tooltip
    private float mouseX = -1000f, mouseY = -1000f;
    private final List<HitRegion> hits = new ArrayList<>();
    private final List<HitRegion> overlayHits = new ArrayList<>();
    private boolean recordingOverlay = false;
    private final Deque<float[]> clipStack = new ArrayDeque<>();
    private float clipX0 = 0f, clipY0 = 0f, clipX1 = W, clipY1 = H;
    private TooltipOverlay hoveredTooltip = null;

    public PanelClickGuiScreen() {
        super(Text.literal("Omix ClickGUI"));
        this.store = PanelStateStore.loadDefault();
        restoreFromStore();
    }

    public void ignoreOpeningKeyUntilRelease(int keyCode) {
        this.ignoredOpeningKey = keyCode;
    }

    private void restoreFromStore() {
        this.view = store.getView();
        this.activeCategory = store.getActiveCategory();
        this.selectedModuleName = store.getSelectedModuleName();
        this.search = store.getSearch();
        this.selectedConfig = store.getSelectedConfig();
        this.moduleScroll = this.moduleTargetScroll = store.getModuleScroll();
        this.settingsScroll = this.settingsTargetScroll = store.getSettingsScroll();
        this.configScroll = this.configTargetScroll = store.getConfigScroll();
    }

    private void persistToStore() {
        store.setView(view);
        store.setActiveCategory(activeCategory);
        store.setSelectedModuleName(selectedModuleName);
        store.setSearch(search);
        store.setSelectedConfig(selectedConfig);
        store.setModuleScroll(moduleTargetScroll);
        store.setSettingsScroll(settingsTargetScroll);
        store.setConfigScroll(configTargetScroll);
        store.save();
    }

    private PanelTheme theme() {
        return PanelTheme.of(store.isDarkTheme());
    }

    @Override
    protected void init() {
        super.init();
        if (detached) {
            openProgress = 0f;
            closing = false;
            detached = false;
            lastFrameNs = 0L;
            clearTransientPopups();
            ensureSelection();
        }
        updateViewportLayout();
    }

    @Override
    public void removed() {
        super.removed();
        detached = true;
        clearTransientPopups();
        persistToStore();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void close() {
        if (!closing) {
            commitTextValueIfEditing();
            clearTransientPopups();
            persistToStore();
            closing = true;
        }
    }

    private void clearTransientPopups() {
        bindingModule = null;
        bindingKeyValue = null;
        openModeValue = null;
        openColorValue = null;
        pendingDeleteConfig = null;
        focusField = FocusField.NONE;
        focusedTextValue = null;
        dragKind = DragKind.NONE;
        draggingSlider = null;
    }

    private boolean hasOverlayOpen() {
        return openModeValue != null || openColorValue != null || pendingDeleteConfig != null;
    }

    // ---- Viewport & Backdrop ------------------------------------------------------------------

    private void updateViewportLayout() {
        if (client == null || client.getWindow() == null) return;
        float guiW = Math.max(1, client.getWindow().getScaledWidth());
        float guiH = Math.max(1, client.getWindow().getScaledHeight());

        float padX = Math.max(14f, Math.min(72f, guiW * 0.04f));
        float padY = Math.max(14f, Math.min(58f, guiH * 0.05f));
        float availW = Math.max(240f, guiW - padX * 2f);
        float availH = Math.max(180f, guiH - padY * 2f);

        uiScale = Math.max(0.35f, Math.min(1.25f, Math.min(availW / W, availH / H)));
        panelGuiW = W * uiScale;
        panelGuiH = H * uiScale;
        panelGuiX = (guiW - panelGuiW) * 0.5f;
        panelGuiY = (guiH - panelGuiH) * 0.5f;
    }

    private float toLogicalX(double guiX) {
        return (float) ((guiX - panelGuiX) / Math.max(1e-4f, uiScale));
    }

    private float toLogicalY(double guiY) {
        return (float) ((guiY - panelGuiY) / Math.max(1e-4f, uiScale));
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        if (client != null && client.world == null) {
            super.renderBackground(context, mouseX, mouseY, delta);
            return;
        }
        // Keep GUI stratum alive for NanoVG without vanilla's dark blur overlay.
        context.fill(0, 0, width, height, 0x00000000);
    }

    @Override
    public void render(DrawContext context, int guiMouseX, int guiMouseY, float delta) {
        updateViewportLayout();
        this.mouseX = toLogicalX(guiMouseX);
        this.mouseY = toLogicalY(guiMouseY);

        // Register real frosted-glass backdrop blur matching the animated shell rect.
        float alpha = easeOutCubic(openProgress);
        float zoom = closing ? (0.975f + 0.025f * alpha) : (0.96f + 0.04f * alpha);
        float offsetY = (1f - alpha) * (closing ? 20f : 28f) * uiScale;
        float bw = panelGuiW * zoom;
        float bh = panelGuiH * zoom;
        float bx = panelGuiX + (panelGuiW - bw) * 0.5f;
        float by = panelGuiY + (panelGuiH - bh) * 0.5f + offsetY;
        if (alpha > 0.02f && client != null && client.world != null) {
            HudBackdrop.widget(new HudLayouts.Box(bx, by, bw, bh),
                    SHELL_RADIUS * uiScale * zoom, alpha, HudBackdrop.Blur.MENU);
        }
    }

    // ---- NanoVG Main Render Frame -------------------------------------------------------------

    @Override
    public void renderNano() {
        if (client == null || !NVGRenderer.isAvailable()) return;
        long now = System.nanoTime();
        dt = lastFrameNs == 0L ? (1f / 60f) : Math.min(0.1f, (now - lastFrameNs) / 1.0e9f);
        lastFrameNs = now;
        frameCounter++;

        openProgress = approach(openProgress, closing ? 0f : 1f, closing ? 20f : 15f);
        if (closing && openProgress < 0.015f) {
            detached = true;
            client.setScreen(null);
            return;
        }

        float alpha = easeOutCubic(openProgress);
        updateViewportLayout();
        ensureSelection();

        hits.clear();
        overlayHits.clear();
        clipStack.clear();
        clipX0 = 0f;
        clipY0 = 0f;
        clipX1 = W;
        clipY1 = H;
        hoveredTooltip = null;

        moduleScroll = approach(moduleScroll, moduleTargetScroll, 18f);
        settingsScroll = approach(settingsScroll, settingsTargetScroll, 18f);
        configScroll = approach(configScroll, configTargetScroll, 18f);
        modeMenuScroll = approach(modeMenuScroll, modeMenuTargetScroll, 20f);

        long vg = PanelNvg.vg();
        int guiW = client.getWindow().getScaledWidth();
        int guiH = client.getWindow().getScaledHeight();

        // Subtle screen dim behind the shell
        PanelNvg.rect(0, 0, guiW, guiH, PanelNvg.fade(theme().backdropDim, alpha));

        nvgSave(vg);
        nvgGlobalAlpha(vg, alpha);
        float zoom = closing ? (0.975f + 0.025f * alpha) : (0.96f + 0.04f * alpha);
        float slideY = (1f - alpha) * (closing ? 20f : 28f) * uiScale;
        float cx = panelGuiX + panelGuiW * 0.5f;
        float cy = panelGuiY + panelGuiH * 0.5f + slideY;
        nvgTranslate(vg, cx, cy);
        nvgScale(vg, uiScale * zoom, uiScale * zoom);
        nvgTranslate(vg, -W * 0.5f, -H * 0.5f);

        drawWindowShell();

        nvgRestore(vg);
    }

    private void drawWindowShell() {
        PanelTheme t = theme();

        // Outer multi-layer shadow matching CSS .window-shell box-shadow
        PanelNvg.dropShadow(0, 0, W, H, SHELL_RADIUS, 44f, 14f, t.shadow);
        PanelNvg.dropShadow(0, 0, W, H, SHELL_RADIUS, 14f, 5f, PanelNvg.fade(t.shadow, 0.55f));

        // Translucent frosted shell body
        PanelNvg.roundedRect(0, 0, W, H, SHELL_RADIUS, t.shell);

        // Clip interior cleanly inside rounded shell
        pushClip(0, 0, W, H);

        // 1. Left Sidebar (74px)
        drawSidebar(0, 0, SIDEBAR_W, H);

        // 2. Right App Column (Titlebar + Workspace + Statusbar)
        float colX = SIDEBAR_W;
        float colW = W - SIDEBAR_W;
        drawTitlebar(colX, 0, colW, TITLEBAR_H);

        float bodyY = TITLEBAR_H;
        float bodyH = H - TITLEBAR_H - STATUSBAR_H;
        if (view == View.CONFIGS) {
            drawConfigWorkspace(colX, bodyY, colW, bodyH);
        } else {
            drawModuleWorkspace(colX, bodyY, colW, bodyH);
        }

        drawStatusbar(colX, H - STATUSBAR_H, colW, STATUSBAR_H);

        // 3. Overlay Layer (Tooltips, Mode Dropdown, Color Picker, Delete Confirm Dialog, Toast)
        recordingOverlay = true;
        if (hoveredTooltip != null && !hasOverlayOpen()) {
            drawTooltip(hoveredTooltip);
        }
        if (openModeValue != null) {
            drawModeMenuOverlay();
        }
        if (openColorValue != null) {
            drawColorPickerOverlay();
        }
        if (pendingDeleteConfig != null) {
            drawDeleteConfirmOverlay();
        }
        recordingOverlay = false;

        drawToast();

        popClip();

        // Shell border + subtle top inner glass highlight
        PanelNvg.topInnerHighlight(0, 0, W, SHELL_RADIUS, t.shellInnerTop);
        PanelNvg.strokeRoundedRect(0, 0, W, H, SHELL_RADIUS, 1f, t.shellBorder);
    }

    // ---- 1. Left Sidebar ----------------------------------------------------------------------

    private void drawSidebar(float x, float y, float w, float h) {
        PanelTheme t = theme();
        PanelNvg.roundedRectVarying(x, y, w, h, SHELL_RADIUS, 0f, 0f, SHELL_RADIUS, t.sidebar);
        PanelNvg.rect(x + w - 1f, y, 1f, h, t.line);

        // Top Brand Button (48x48, radius 15, margin-top 20, margin-bottom 19)
        float bx = x + (w - 48f) * 0.5f;
        float by = y + 20f;
        boolean brandHover = hover(bx, by, 48f, 48f);
        float brandLift = anim("brand", brandHover ? 1f : 0f, 18f);
        float drawBy = by - brandLift;
        PanelNvg.dropShadow(bx, drawBy, 48f, 48f, 15f, 12f, 4f, PanelTheme.accentAlpha(0.15f));
        PanelNvg.roundedRect(bx, drawBy, 48f, 48f, 15f, PanelTheme.accentAlpha(0.11f + 0.04f * brandLift));
        PanelNvg.topInnerHighlight(bx, drawBy, 48f, 15f, t.dark ? 0x22FFFFFF : 0xB8FFFFFF);
        PanelNvg.strokeRoundedRect(bx, drawBy, 48f, 48f, 15f, 1f, PanelTheme.accentAlpha(0.28f));
        PanelNvg.drawBrandLogo(bx + 8f, drawBy + 8f, 32f, 1f);
        hit(bx, by, 48f, 48f, () -> {
            view = View.MODULES;
            closePopovers();
            persistToStore();
        }, null);

        // Category Navigation Buttons (43x43, gap 7)
        float navY = by + 48f + 19f;
        for (Category category : Category.values()) {
            float nx = x + (w - 43f) * 0.5f;
            boolean active = view == View.MODULES && category.name().equals(activeCategory);
            drawNavButton(nx, navY, 43f, 43f, categoryIcon(category), category.getName(), active,
                    "cat:" + category.name(), () -> selectCategory(category));
            navY += 43f + 7f;
        }

        // Bottom Configs Button
        float cfgX = x + (w - 43f) * 0.5f;
        float cfgY = y + h - 16f - 43f;
        drawNavButton(cfgX, cfgY, 43f, 43f, Icon.CONFIGS, "Configs", view == View.CONFIGS,
                "cat:configs", () -> {
                    view = View.CONFIGS;
                    closePopovers();
                    ensureSelection();
                    persistToStore();
                });
    }

    private void drawNavButton(float x, float y, float w, float h, Icon icon, String label,
                               boolean active, String animKey, Runnable onClick) {
        PanelTheme t = theme();
        boolean hov = hover(x, y, w, h);
        float hv = anim(animKey + ":h", hov ? 1f : 0f, 20f);
        float av = anim(animKey + ":a", active ? 1f : 0f, 18f);

        float drawY = y - hv * 1f;
        int bg = active
                ? PanelTheme.accentAlpha(0.13f)
                : PanelTheme.accentAlpha(0.08f * hv);
        if (PanelNvg.alpha(bg) > 0) {
            PanelNvg.roundedRect(x, drawY, w, h, 13f, bg);
        }

        // Inset 3px left accent indicator matching `box-shadow: inset 3px 0 var(--accent)`
        if (av > 0.02f) {
            pushClip(x, drawY, w, h);
            PanelNvg.roundedRect(x, drawY, 3f, h, 1.5f, PanelTheme.accentAlpha(av));
            popClip();
        }

        int iconColor = active
                ? PanelTheme.ACCENT
                : PanelNvg.mix(t.muted, t.text, hv);
        PanelNvg.drawIcon(icon, x + w * 0.5f, drawY + h * 0.5f, 21f, iconColor);

        if (hov) {
            hoveredTooltip = new TooltipOverlay(label, x + w + 12f, drawY + h * 0.5f);
        }
        hit(x, y, w, h, onClick, null);
    }

    private void drawTooltip(TooltipOverlay tip) {
        PanelTheme t = theme();
        float fontSize = 11.5f;
        float tw = PanelNvg.textWidth(PanelNvg.medium(), tip.text(), fontSize);
        float padX = 9f;
        float boxW = tw + padX * 2f;
        float boxH = 24f;
        float bx = tip.x();
        float by = tip.cy() - boxH * 0.5f;

        PanelNvg.dropShadow(bx, by, boxW, boxH, 8f, 14f, 4f, t.shadow);
        PanelNvg.roundedRect(bx, by, boxW, boxH, 8f, t.surfaceSolid);
        PanelNvg.strokeRoundedRect(bx, by, boxW, boxH, 8f, 1f, t.line);
        PanelNvg.text(PanelNvg.medium(), tip.text(), bx + padX, tip.cy(), fontSize, t.text);
    }

    // ---- 2. Top Titlebar ----------------------------------------------------------------------

    private void drawTitlebar(float x, float y, float w, float h) {
        PanelTheme t = theme();
        PanelNvg.roundedRectVarying(x, y, w, h, 0f, SHELL_RADIUS, 0f, 0f, t.titlebarBg);
        PanelNvg.rect(x, y + h - 1f, w, 1f, t.line);

        float cy = y + h * 0.5f;
        float leftX = x + 21f;

        // Breadcrumb: <strong>Category/Configs</strong> <dot> <version> — Native
        String title = view == View.CONFIGS ? "Configs" : activeCategoryDisplayName();
        PanelNvg.text(PanelNvg.bold(), title, leftX, cy, 14.5f, t.text);
        float cursor = leftX + PanelNvg.textWidth(PanelNvg.bold(), title, 14.5f) + 10f;

        // Status dot with soft halo
        PanelNvg.circle(cursor + 2.5f, cy, 5.5f, PanelTheme.accentAlpha(0.12f));
        PanelNvg.circle(cursor + 2.5f, cy, 2.6f, PanelTheme.ACCENT);
        cursor += 13f;

        String ver = (Client.version == null || Client.version.isBlank()) ? "Panel" : Client.version;
        String meta = ver + "  —  Connected";
        PanelNvg.text(PanelNvg.regular(), meta, cursor, cy, 12f, t.muted);

        // Right window actions: Theme button + Red/Amber/Green traffic dots
        float rightX = x + w - 21f;
        float dotR = 5.5f;
        float dotGap = 21f;

        // Green dot (decorative)
        float greenCx = rightX - dotR;
        PanelNvg.circle(greenCx, cy, dotR, PanelTheme.TRAFFIC_GREEN);

        // Amber dot (Refresh)
        float amberCx = greenCx - dotGap;
        boolean amberHov = hover(amberCx - 8f, cy - 8f, 16f, 16f);
        float amberScale = anim("dot:amber", amberHov ? 1.14f : 1f, 22f);
        PanelNvg.circle(amberCx, cy, dotR * amberScale, PanelTheme.TRAFFIC_AMBER);
        hit(amberCx - 8f, cy - 8f, 16f, 16f, () -> {
            ensureSelection();
            showToast("已刷新状态", false);
        }, null);

        // Red dot (Close)
        float redCx = amberCx - dotGap;
        boolean redHov = hover(redCx - 8f, cy - 8f, 16f, 16f);
        float redScale = anim("dot:red", redHov ? 1.14f : 1f, 22f);
        PanelNvg.circle(redCx, cy, dotR * redScale, PanelTheme.TRAFFIC_RED);
        hit(redCx - 8f, cy - 8f, 16f, 16f, this::close, null);

        // Theme toggle button (30x30)
        float themeBtnX = redCx - dotR - 13f - 30f;
        float themeBtnY = cy - 15f;
        boolean themeHov = hover(themeBtnX, themeBtnY, 30f, 30f);
        float thv = anim("btn:theme", themeHov ? 1f : 0f, 20f);
        if (thv > 0.01f) {
            PanelNvg.roundedRect(themeBtnX, themeBtnY, 30f, 30f, 9f, PanelTheme.accentAlpha(0.10f * thv));
        }
        int themeIconColor = PanelNvg.mix(t.muted, PanelTheme.ACCENT, thv);
        PanelNvg.drawIcon(t.dark ? Icon.MOON : Icon.SUN, themeBtnX + 15f, themeBtnY + 15f, 17f, themeIconColor);
        hit(themeBtnX, themeBtnY, 30f, 30f, () -> {
            store.setDarkTheme(!store.isDarkTheme());
            store.save();
        }, null);
    }

    // ---- 3. Bottom Statusbar ------------------------------------------------------------------

    private void drawStatusbar(float x, float y, float w, float h) {
        PanelTheme t = theme();
        PanelNvg.roundedRectVarying(x, y, w, h, 0f, 0f, SHELL_RADIUS, 0f, t.statusbarBg);
        PanelNvg.rect(x, y, w, 1f, t.line);

        float cy = y + h * 0.5f;
        float lx = x + 18f;
        float fs = 9.5f;

        PanelNvg.text(PanelNvg.medium(), "STATUS: ", lx, cy, fs, t.muted);
        lx += PanelNvg.textWidth(PanelNvg.medium(), "STATUS: ", fs);
        PanelNvg.text(PanelNvg.bold(), "ACTIVE", lx, cy, fs, PanelTheme.ACCENT);
        lx += PanelNvg.textWidth(PanelNvg.bold(), "ACTIVE", fs) + 21f;

        int fps = client != null ? client.getCurrentFps() : 0;
        String fpsStr = "FPS: " + (fps > 0 ? fps : "—");
        PanelNvg.text(PanelNvg.medium(), fpsStr, lx, cy, fs, t.muted);
        lx += PanelNvg.textWidth(PanelNvg.medium(), fpsStr, fs) + 21f;

        int ping = currentPing();
        String pingStr = "PING: " + (ping >= 0 ? ping + "ms" : "—");
        PanelNvg.text(PanelNvg.medium(), pingStr, lx, cy, fs, t.muted);

        // Right: dot + CONFIG SYNCED
        float rx = x + w - 18f;
        String synced = "CONFIG SYNCED";
        PanelNvg.textRight(PanelNvg.bold(), synced, rx, cy, fs, PanelTheme.PROTECTED_TEXT);
        float dotCx = rx - PanelNvg.textWidth(PanelNvg.bold(), synced, fs) - 10f;
        PanelNvg.circle(dotCx, cy, 6f, PanelTheme.PROTECTED_HALO);
        PanelNvg.circle(dotCx, cy, 3f, PanelTheme.PROTECTED_DOT);
    }

    // ---- 4. Module Workspace (1.16fr settings panel : 0.84fr module browser) ------------------

    private void drawModuleWorkspace(float x, float y, float w, float h) {
        float innerX = x + WORKSPACE_PAD;
        float innerY = y + WORKSPACE_PAD;
        float innerW = w - WORKSPACE_PAD * 2f;
        float innerH = h - WORKSPACE_PAD * 2f;

        float usableW = innerW - WORKSPACE_GAP;
        float rightW = Math.max(300f, Math.round(usableW * (0.84f / 2.0f)));
        float leftW = Math.max(300f, usableW - rightW);

        Module selected = getSelectedModule();
        drawSettingsPanel(innerX, innerY, leftW, innerH, selected);
        drawModulesPanel(innerX + leftW + WORKSPACE_GAP, innerY, rightW, innerH, selected);
    }

    private void drawPanelCard(float x, float y, float w, float h) {
        PanelTheme t = theme();
        PanelNvg.dropShadow(x, y, w, h, PANEL_RADIUS, 22f, 8f, t.panelShadow);
        PanelNvg.roundedRect(x, y, w, h, PANEL_RADIUS, t.surface);
        PanelNvg.topInnerHighlight(x, y, w, PANEL_RADIUS, t.panelInnerTop);
        PanelNvg.strokeRoundedRect(x, y, w, h, PANEL_RADIUS, 1f, t.panelBorder);
    }

    private void drawSettingsPanel(float x, float y, float w, float h, Module module) {
        PanelTheme t = theme();
        drawPanelCard(x, y, w, h);
        if (module == null) return;

        // Module heading (71px)
        float headH = PANEL_HEAD_H;
        PanelNvg.rect(x + 1f, y + headH - 1f, w - 2f, 1f, t.line);

        // 3px accent vertical bar (31px tall)
        float barX = x + 18f;
        float barY = y + (headH - 31f) * 0.5f;
        PanelNvg.dropShadow(barX, barY, 3f, 31f, 2f, 10f, 0f, PanelTheme.accentAlpha(0.28f));
        PanelNvg.roundedRect(barX, barY, 3f, 31f, 2f, PanelTheme.ACCENT);

        String eyebrow = (activeCategoryDisplayName() + " MODULE").toUpperCase(Locale.ROOT);
        PanelNvg.textTracked(PanelNvg.bold(), eyebrow, barX + 15f, y + 23f, 9f, 1.1f, t.muted);
        String modTitle = PanelNvg.ellipsize(PanelNvg.bold(), module.getName(), 18.5f, w - 96f);
        PanelNvg.text(PanelNvg.bold(), modTitle, barX + 15f, y + 44f, 18.5f, t.text);

        // Power button (36x36)
        float pbx = x + w - 18f - 36f;
        float pby = y + (headH - 36f) * 0.5f;
        boolean pwrHov = hover(pbx, pby, 36f, 36f);
        boolean enabled = module.isEnabled();
        float pwrOn = anim("pwr:" + module.getName(), enabled ? 1f : 0f, 18f);
        if (pwrOn > 0.05f) {
            PanelNvg.dropShadow(pbx, pby, 36f, 36f, 11f, 14f, 5f, PanelTheme.accentAlpha(0.15f * pwrOn));
        }
        int pwrBg = PanelNvg.mix(t.soft, PanelTheme.accentAlpha(0.12f), pwrOn);
        if (pwrHov && !enabled) pwrBg = PanelNvg.mix(pwrBg, PanelTheme.accentAlpha(0.08f), 0.6f);
        int pwrBorder = PanelNvg.mix(t.line, PanelTheme.accentAlpha(0.28f), pwrOn);
        int pwrIconColor = PanelNvg.mix(t.muted, PanelTheme.ACCENT, Math.max(pwrOn, pwrHov ? 0.5f : 0f));
        PanelNvg.roundedRect(pbx, pby, 36f, 36f, 11f, pwrBg);
        PanelNvg.strokeRoundedRect(pbx, pby, 36f, 36f, 11f, 1f, pwrBorder);
        PanelNvg.drawIcon(Icon.POWER, pbx + 18f, pby + 18f, 18f, pwrIconColor);
        hit(pbx, pby, 36f, 36f, () -> toggleModule(module), null);

        // Module meta row (53px): Enabled checkbox + Keybind button
        float metaY = y + headH;
        PanelNvg.rect(x + 1f, metaY + MODULE_META_H - 1f, w - 2f, 1f, t.line);
        float metaCy = metaY + MODULE_META_H * 0.5f;

        float chkX = x + 18f;
        float chkY = metaCy - 8.5f;
        drawCheckbox(chkX, chkY, 17f, 5f, enabled, "meta:en:" + module.getName());
        PanelNvg.text(PanelNvg.bold(), "Enabled", chkX + 26f, metaCy, 13f, t.text);
        hit(chkX - 4f, metaY + 8f, 96f, MODULE_META_H - 16f, () -> toggleModule(module), null);

        // Keybind button
        boolean isBindingMod = bindingModule == module && bindingKeyValue == null;
        String bindLabel = isBindingMod ? "PRESS A KEY…" : KeyUtil.getKeyName(module.getKey()).toUpperCase(Locale.ROOT);
        float bindTextW = PanelNvg.textWidth(PanelNvg.bold(), bindLabel, 10f);
        float bindW = Math.max(78f, bindTextW + 42f);
        float bindH = 29f;
        float bindX = x + w - 18f - bindW;
        float bindY = metaCy - bindH * 0.5f;
        boolean bindHov = hover(bindX, bindY, bindW, bindH);
        boolean bindLit = isBindingMod || bindHov;
        PanelNvg.roundedRect(bindX, bindY, bindW, bindH, 8f,
                bindLit ? PanelTheme.accentAlpha(0.10f) : t.soft);
        PanelNvg.strokeRoundedRect(bindX, bindY, bindW, bindH, 8f, 1f,
                bindLit ? PanelTheme.accentAlpha(0.35f) : t.line);
        int bindColor = bindLit ? PanelTheme.ACCENT : t.muted;
        float contentW = 15f + 7f + bindTextW;
        float contentStartX = bindX + (bindW - contentW) * 0.5f;
        PanelNvg.drawIcon(Icon.KEYBOARD, contentStartX + 7.5f, metaCy, 15f, bindColor);
        PanelNvg.text(PanelNvg.bold(), bindLabel, contentStartX + 22f, metaCy, 10f, bindColor);
        hit(bindX, bindY, bindW, bindH, () -> {
            closePopovers();
            bindingModule = module;
            bindingKeyValue = null;
        }, null);

        // Settings scrollable list
        float listX = x + 1f;
        float listY = metaY + MODULE_META_H;
        float listW = w - 2f;
        float listH = Math.max(40f, h - headH - MODULE_META_H - 1f);
        setListX0 = listX;
        setListY0 = listY;
        setListX1 = listX + listW;
        setListY1 = listY + listH;

        List<Value> visible = getVisibleSettings(module);
        pushClip(listX, listY, listW, listH);

        if (visible.isEmpty()) {
            settingsMaxScroll = 0f;
            settingsScroll = settingsTargetScroll = 0f;
            float ecx = listX + listW * 0.5f;
            float ecy = listY + listH * 0.5f;
            PanelNvg.drawIcon(Icon.GEAR, ecx, ecy - 26f, 35f, t.faint);
            PanelNvg.textCentered(PanelNvg.bold(), "No settings", ecx, ecy + 8f, 13.5f, t.text);
            PanelNvg.textCentered(PanelNvg.regular(), "这个模块没有可配置参数。", ecx, ecy + 27f, 10.5f, t.muted);
        } else {
            float rowX = listX + 23f;
            float rowW = listW - 46f;
            float curY = listY + 10f - settingsScroll;
            float startY = curY;

            for (Value value : visible) {
                float rh = drawSettingRow(rowX, curY, rowW, module, value);
                curY += rh + 8f;
            }

            float contentH = (curY - startY) + 18f;
            settingsMaxScroll = Math.max(0f, contentH - listH);
            settingsTargetScroll = clamp(settingsTargetScroll, 0f, settingsMaxScroll);
            if (settingsScroll > settingsMaxScroll) settingsScroll = settingsMaxScroll;

            drawScrollbar(listX + listW - 7f, listY + 6f, 3.5f, listH - 12f, settingsScroll, settingsMaxScroll, listH, contentH);
        }

        popClip();
    }

    private float drawSettingRow(float x, float y, float w, Module module, Value value) {
        return switch (value) {
            case BoolValue bool -> drawBoolSetting(x, y, w, bool);
            case SliderValue num -> drawNumberSetting(x, y, w, num);
            case ModeValue mode -> drawModeSetting(x, y, w, mode);
            case MultiBoolValue multi -> drawMultiSetting(x, y, w, multi);
            case ColorValue color -> drawColorSetting(x, y, w, color);
            case TextValue text -> drawTextSetting(x, y, w, text);
            case KeyValue key -> drawKeySetting(x, y, w, module, key);
            default -> 0f;
        };
    }

    private void drawSettingBox(float x, float y, float w, float h, boolean highlight) {
        PanelTheme t = theme();
        PanelNvg.roundedRect(x, y, w, h, 12f, t.settingRowBg);
        PanelNvg.strokeRoundedRect(x, y, w, h, 12f, 1f,
                highlight ? PanelTheme.accentAlpha(0.35f) : t.line);
    }

    private float drawBoolSetting(float x, float y, float w, BoolValue bool) {
        PanelTheme t = theme();
        float h = 58f;
        boolean hov = hover(x, y, w, h);
        drawSettingBox(x, y, w, h, hov);

        float copyMaxW = w - 82f;
        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), bool.getName(), 12.5f, copyMaxW),
                x + 14f, y + 22f, 12.5f, t.text);
        PanelNvg.text(PanelNvg.regular(), "Toggle this option", x + 14f, y + 39f, 9.5f, t.muted);

        // Toggle switch (36x21)
        float swW = 36f, swH = 21f;
        float swX = x + w - 14f - swW;
        float swY = y + (h - swH) * 0.5f;
        float animPos = anim("bool:" + System.identityHashCode(bool), bool.getValue() ? 1f : 0f, 20f);
        int trackColor = PanelNvg.mix(t.lineStrong, PanelTheme.ACCENT, animPos);
        PanelNvg.roundedRect(swX, swY, swW, swH, swH * 0.5f, trackColor);
        float thumbCx = swX + 10.5f + animPos * 15f;
        float thumbCy = swY + swH * 0.5f;
        PanelNvg.circle(thumbCx, thumbCy + 1f, 7.8f, 0x26000000);
        PanelNvg.circle(thumbCx, thumbCy, 7.5f, 0xFFFFFFFF);

        hit(x, y, w, h, () -> {
            closePopovers();
            bool.setValue(!bool.getValue());
        }, null);
        return h;
    }

    private float drawNumberSetting(float x, float y, float w, SliderValue num) {
        PanelTheme t = theme();
        float h = 76f;
        boolean hov = hover(x, y, w, h);
        boolean dragging = dragKind == DragKind.SLIDER && draggingSlider == num;
        drawSettingBox(x, y, w, h, hov || dragging);

        String valStr = num.display(() -> formatNumber(num.getUpper(), num.getInc()));
        float badgeW = Math.max(40f, PanelNvg.textWidth(PanelNvg.bold(), valStr, 10f) + 14f);
        float badgeH = 20f;
        float badgeX = x + w - 14f - badgeW;
        float badgeY = y + 12f;

        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), num.getName(), 12.5f, w - badgeW - 38f),
                x + 14f, y + 22f, 12.5f, t.text);

        PanelNvg.roundedRect(badgeX, badgeY, badgeW, badgeH, 6f, t.soft);
        PanelNvg.strokeRoundedRect(badgeX, badgeY, badgeW, badgeH, 6f, 1f, t.line);
        PanelNvg.textCentered(PanelNvg.bold(), valStr, badgeX + badgeW * 0.5f, badgeY + badgeH * 0.5f, 10f, PanelTheme.ACCENT);

        // Slider track
        float trackX = x + 14f;
        float trackW = w - 28f;
        float trackCy = y + 46f;
        float min = num.getMin();
        float max = num.getMax();
        float targetRatio = num.upperFraction();
        float ratio = dragging || num instanceof RangeValue ? targetRatio : anim("num:" + System.identityHashCode(num), targetRatio, 24f);

        PanelNvg.roundedRect(trackX, trackCy - 1.5f, trackW, 3f, 1.5f, t.lineStrong);
        float startX = trackX + trackW * num.lowerFraction();
        float fillW = trackW * (ratio - num.lowerFraction());
        if (fillW > 0.5f) {
            PanelNvg.roundedRect(startX, trackCy - 1.5f, fillW, 3f, 1.5f, PanelTheme.ACCENT);
        }

        // Thumb (13px diameter with solid border + glow)
        if (num instanceof RangeValue) drawSliderThumb(startX, trackCy, dragging);
        drawSliderThumb(startX + fillW, trackCy, dragging);

        // Bounds labels
        PanelNvg.text(PanelNvg.regular(), formatNumber(min, num.getInc()), trackX, y + 63f, 9.5f, t.muted);
        PanelNvg.textRight(PanelNvg.regular(), num.displayMax(formatNumber(max, num.getInc())), trackX + trackW, y + 63f, 9.5f, t.muted);

        hit(trackX - 6f, y + 32f, trackW + 12f, 28f, () -> {
            closePopovers();
            dragKind = DragKind.SLIDER;
            draggingSlider = num;
            sliderThumb = num.pickThumb((mouseX - trackX) / Math.max(1f, trackW));
            draggingSliderX = trackX;
            draggingSliderW = trackW;
            applySliderPosition(num, mouseX, trackX, trackW);
        }, null);
        return h;
    }

    private void drawSliderThumb(float thumbX, float trackCy, boolean dragging) {
        PanelTheme t = theme();
        PanelNvg.circle(thumbX, trackCy, 9f, PanelTheme.accentAlpha(dragging ? 0.28f : 0.16f));
        PanelNvg.circle(thumbX, trackCy, 6.5f, t.surfaceSolid);
        PanelNvg.circle(thumbX, trackCy, 4.8f, PanelTheme.ACCENT);
    }

    private float drawModeSetting(float x, float y, float w, ModeValue mode) {
        PanelTheme t = theme();
        float h = 58f;
        boolean open = openModeValue == mode;
        boolean hov = hover(x, y, w, h);
        drawSettingBox(x, y, w, h, hov || open);

        float trigW = Math.min(210f, (w - 44f) * 0.52f);
        float trigH = 32f;
        float trigX = x + w - 14f - trigW;
        float trigY = y + (h - trigH) * 0.5f;

        float copyMaxW = trigX - (x + 14f) - 12f;
        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), mode.getName(), 12.5f, copyMaxW),
                x + 14f, y + 22f, 12.5f, t.text);
        if (mode.hasEditor()) {
            boolean editHover = hover(x + 11f, y + 29f, 94f, 26f);
            int color = PanelNvg.mix(PanelTheme.ACCENT, t.text, editHover ? 0.8f : 0.45f);
            PanelNvg.roundedRect(x + 12f, y + 31f, 89f, 21f, 6f, PanelTheme.accentAlpha(editHover ? 0.24f : 0.13f));
            PanelNvg.text(PanelNvg.bold(), "Open editor", x + 20f, y + 41.5f, 11f, color);
            PanelNvg.drawIcon(Icon.CHEVRON_DOWN, x + 89f, y + 41.5f, 12f, color, 1.8f, (float) -Math.PI / 2);
            hit(x + 11f, y + 29f, 94f, 26f, mode::openEditor, null);
        } else {
            PanelNvg.text(PanelNvg.regular(), "Select behavior", x + 14f, y + 39f, 9.5f, t.muted);
        }

        // Focus ring when open
        if (open) {
            PanelNvg.strokeRoundedRect(trigX - 2f, trigY - 2f, trigW + 4f, trigH + 4f, 10f, 2f, PanelTheme.accentAlpha(0.14f));
            openModeAnchorX = trigX;
            openModeAnchorY = trigY;
            openModeAnchorW = trigW;
            openModeAnchorH = trigH;
        }
        PanelNvg.roundedRect(trigX, trigY, trigW, trigH, 8f, t.soft);
        PanelNvg.strokeRoundedRect(trigX, trigY, trigW, trigH, 8f, 1f,
                open ? PanelTheme.accentAlpha(0.52f) : t.line);

        String currentVal = mode.getValue() == null ? "" : mode.getValue();
        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), currentVal, 11f, trigW - 34f),
                trigX + 10f, trigY + trigH * 0.5f, 11f, t.text);

        float rot = anim("mode:rot:" + System.identityHashCode(mode), open ? (float) Math.PI : 0f, 20f);
        PanelNvg.drawIcon(Icon.CHEVRON_DOWN, trigX + trigW - 14f, trigY + trigH * 0.5f, 16f,
                open ? PanelTheme.ACCENT : t.muted, 1.7f, rot);

        hit(trigX, trigY, trigW, trigH, () -> {
            if (openModeValue == mode) {
                openModeValue = null;
            } else {
                closePopovers();
                openModeValue = mode;
                openModeAnchorX = trigX;
                openModeAnchorY = trigY;
                openModeAnchorW = trigW;
                openModeAnchorH = trigH;
                modeMenuScroll = modeMenuTargetScroll = 0f;
            }
        }, null);
        return h;
    }

    private float drawMultiSetting(float x, float y, float w, MultiBoolValue multi) {
        PanelTheme t = theme();
        List<BoolValue> children = multi.getValues();
        float chipStartX = x + 14f;
        float maxRowRight = x + w - 14f;
        float chipH = 26f;
        float chipGap = 7f;

        // Pre-layout wrapped chips to know exact card height
        List<float[]> chipRects = new ArrayList<>(children.size());
        float cx = chipStartX;
        float cy = y + 36f;
        for (BoolValue child : children) {
            float tw = PanelNvg.textWidth(PanelNvg.medium(), child.getName(), 10f);
            float cw = Math.min(w - 28f, 9f + 14f + 6f + tw + 9f);
            if (cx > chipStartX && cx + cw > maxRowRight) {
                cx = chipStartX;
                cy += chipH + chipGap;
            }
            chipRects.add(new float[]{cx, cy, cw, chipH});
            cx += cw + chipGap;
        }
        float totalH = children.isEmpty() ? 58f : (cy + chipH + 13f - y);
        drawSettingBox(x, y, w, totalH, hover(x, y, w, totalH));

        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), multi.getName(), 12.5f, w - 120f),
                x + 14f, y + 20f, 12.5f, t.text);
        PanelNvg.textRight(PanelNvg.regular(), "Multiple selection", x + w - 14f, y + 20f, 9.5f, t.muted);

        for (int i = 0; i < children.size(); i++) {
            BoolValue child = children.get(i);
            float[] r = chipRects.get(i);
            boolean chHov = hover(r[0], r[1], r[2], r[3]);
            PanelNvg.roundedRect(r[0], r[1], r[2], r[3], 8f,
                    chHov ? PanelNvg.mix(t.soft, PanelTheme.accentAlpha(0.10f), 0.5f) : t.soft);
            PanelNvg.strokeRoundedRect(r[0], r[1], r[2], r[3], 8f, 1f,
                    child.getValue() ? PanelTheme.accentAlpha(0.32f) : t.line);

            drawCheckbox(r[0] + 9f, r[1] + (r[3] - 14f) * 0.5f, 14f, 4f, child.getValue(),
                    "multi:" + System.identityHashCode(child));
            String label = PanelNvg.ellipsize(PanelNvg.medium(), child.getName(), 10f, r[2] - 36f);
            PanelNvg.text(PanelNvg.medium(), label, r[0] + 29f, r[1] + r[3] * 0.5f, 10f,
                    child.getValue() ? t.text : t.muted);

            hit(r[0], r[1], r[2], r[3], () -> {
                closePopovers();
                child.setValue(!child.getValue());
            }, null);
        }
        return totalH;
    }

    private float drawColorSetting(float x, float y, float w, ColorValue colorValue) {
        PanelTheme t = theme();
        float h = 58f;
        boolean open = openColorValue == colorValue;
        drawSettingBox(x, y, w, h, hover(x, y, w, h) || open);

        Color current = colorValue.getValue();
        String hex = formatColorHex(current);

        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), colorValue.getName(), 12.5f, w - 96f),
                x + 14f, y + 22f, 12.5f, t.text);
        PanelNvg.text(PanelNvg.regular(), hex, x + 14f, y + 39f, 9.5f, t.muted);

        // Color control swatch (54x31)
        float swW = 54f, swH = 31f;
        float swX = x + w - 14f - swW;
        float swY = y + (h - swH) * 0.5f;
        if (open) {
            openColorAnchorX = swX;
            openColorAnchorY = swY;
            openColorAnchorW = swW;
            openColorAnchorH = swH;
        }
        PanelNvg.roundedRect(swX, swY, swW, swH, 8f, t.soft);
        PanelNvg.strokeRoundedRect(swX, swY, swW, swH, 8f, 1f,
                open ? PanelTheme.accentAlpha(0.52f) : t.line);
        PanelNvg.roundedRect(swX + 3f, swY + 3f, swW - 6f, swH - 6f, 5f, 0xFF000000 | (current.getRGB() & 0x00FFFFFF));

        hit(x, y, w, h, () -> {
            if (openColorValue == colorValue) {
                openColorValue = null;
                if (focusField == FocusField.COLOR_HEX) focusField = FocusField.NONE;
            } else {
                closePopovers();
                openColorValue = colorValue;
                openColorAnchorX = swX;
                openColorAnchorY = swY;
                openColorAnchorW = swW;
                openColorAnchorH = swH;
                colorHexBuffer = formatColorHex(colorValue.getValue());
            }
        }, null);
        return h;
    }

    private float drawTextSetting(float x, float y, float w, TextValue textValue) {
        PanelTheme t = theme();
        float h = 58f;
        boolean focused = focusField == FocusField.TEXT_SETTING && focusedTextValue == textValue;
        drawSettingBox(x, y, w, h, hover(x, y, w, h) || focused);

        float inpW = Math.min(210f, (w - 44f) * 0.52f);
        float inpH = 32f;
        float inpX = x + w - 14f - inpW;
        float inpY = y + (h - inpH) * 0.5f;

        float copyMaxW = inpX - (x + 14f) - 12f;
        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), textValue.getName(), 12.5f, copyMaxW),
                x + 14f, y + 22f, 12.5f, t.text);
        PanelNvg.text(PanelNvg.regular(), "Text value", x + 14f, y + 39f, 9.5f, t.muted);

        if (focused) {
            PanelNvg.strokeRoundedRect(inpX - 2f, inpY - 2f, inpW + 4f, inpH + 4f, 10f, 2f, PanelTheme.accentAlpha(0.14f));
        }
        PanelNvg.roundedRect(inpX, inpY, inpW, inpH, 8f, t.soft);
        PanelNvg.strokeRoundedRect(inpX, inpY, inpW, inpH, 8f, 1f,
                focused ? PanelTheme.accentAlpha(0.52f) : t.line);

        String raw = focused ? textEditBuffer : (textValue.getValue() == null ? "" : textValue.getValue());
        String display = textValue.isSensitive() ? "•".repeat(raw.length()) : raw;
        drawSingleLineFieldText(inpX + 10f, inpY, inpW - 20f, inpH, display, "", 11f, focused);

        hit(inpX, inpY, inpW, inpH, () -> {
            focusAcquiredThisClick = true;
            if (focused) {
                lastTypedAt = System.currentTimeMillis();
                return;
            }
            commitTextValueIfEditing();
            closePopovers();
            focusField = FocusField.TEXT_SETTING;
            focusedTextValue = textValue;
            textEditBuffer = textValue.getValue() == null ? "" : textValue.getValue();
            lastTypedAt = System.currentTimeMillis();
        }, null);
        return h;
    }

    private float drawKeySetting(float x, float y, float w, Module module, KeyValue keyValue) {
        PanelTheme t = theme();
        float h = 58f;
        boolean isBinding = bindingKeyValue == keyValue;
        drawSettingBox(x, y, w, h, hover(x, y, w, h) || isBinding);

        String label = isBinding
                ? (keyValue.isMouseAllowed() ? "按键 / 中键 / 侧键…" : "PRESS A KEY…")
                : KeyUtil.getKeyName(keyValue.getValue()).toUpperCase(Locale.ROOT);
        float btnW = Math.max(78f, PanelNvg.textWidth(PanelNvg.bold(), label, 10f) + 22f);
        float btnH = 29f;
        float btnX = x + w - 14f - btnW;
        float btnY = y + (h - btnH) * 0.5f;

        float copyMaxW = btnX - (x + 14f) - 12f;
        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), keyValue.getName(), 12.5f, copyMaxW),
                x + 14f, y + 22f, 12.5f, t.text);
        PanelNvg.text(PanelNvg.regular(), "Keyboard shortcut", x + 14f, y + 39f, 9.5f, t.muted);

        boolean btnHov = hover(btnX, btnY, btnW, btnH);
        boolean lit = isBinding || btnHov;
        PanelNvg.roundedRect(btnX, btnY, btnW, btnH, 8f, lit ? PanelTheme.accentAlpha(0.10f) : t.soft);
        PanelNvg.strokeRoundedRect(btnX, btnY, btnW, btnH, 8f, 1f,
                lit ? PanelTheme.accentAlpha(0.35f) : t.line);
        PanelNvg.textCentered(PanelNvg.bold(), label, btnX + btnW * 0.5f, btnY + btnH * 0.5f, 10f,
                lit ? PanelTheme.ACCENT : t.muted);

        hit(btnX, btnY, btnW, btnH, () -> {
            closePopovers();
            bindingModule = module;
            bindingKeyValue = keyValue;
        }, null);
        return h;
    }

    // ---- Right Panel: Module Browser ----------------------------------------------------------

    private void drawModulesPanel(float x, float y, float w, float h, Module selected) {
        PanelTheme t = theme();
        drawPanelCard(x, y, w, h);

        List<Module> modules = getFilteredModules();
        boolean searching = !search.trim().isEmpty();

        // Heading (71px)
        PanelNvg.rect(x + 1f, y + PANEL_HEAD_H - 1f, w - 2f, 1f, t.line);
        PanelNvg.textTracked(PanelNvg.bold(), "MODULE BROWSER", x + 18f, y + 23f, 9f, 1.1f, t.muted);
        PanelNvg.text(PanelNvg.bold(), searching ? "All modules" : activeCategoryDisplayName(),
                x + 18f, y + 44f, 17f, t.text);

        // Count badge
        String countStr = String.valueOf(modules.size());
        float badgeW = Math.max(28f, PanelNvg.textWidth(PanelNvg.bold(), countStr, 10f) + 16f);
        float badgeX = x + w - 18f - badgeW;
        float badgeY = y + (PANEL_HEAD_H - 25f) * 0.5f;
        PanelNvg.roundedRect(badgeX, badgeY, badgeW, 25f, 8f, PanelTheme.accentAlpha(0.09f));
        PanelNvg.strokeRoundedRect(badgeX, badgeY, badgeW, 25f, 8f, 1f, PanelTheme.accentAlpha(0.20f));
        PanelNvg.textCentered(PanelNvg.bold(), countStr, badgeX + badgeW * 0.5f, badgeY + 12.5f, 10f, PanelTheme.ACCENT);

        // Search box (height 38, margin 11 13 7)
        float sbX = x + 13f;
        float sbY = y + PANEL_HEAD_H + 11f;
        float sbW = w - 26f;
        float sbH = 38f;
        boolean sbFocused = focusField == FocusField.SEARCH;
        if (sbFocused) {
            PanelNvg.strokeRoundedRect(sbX - 2f, sbY - 2f, sbW + 4f, sbH + 4f, 12f, 2f, PanelTheme.accentAlpha(0.14f));
        }
        PanelNvg.roundedRect(sbX, sbY, sbW, sbH, 10f, t.soft);
        PanelNvg.strokeRoundedRect(sbX, sbY, sbW, sbH, 10f, 1f,
                sbFocused ? PanelTheme.accentAlpha(0.52f) : t.line);
        PanelNvg.drawIcon(Icon.SEARCH, sbX + 18f, sbY + sbH * 0.5f, 15f, t.muted);

        float clearReserve = search.isEmpty() ? 10f : 28f;
        drawSingleLineFieldText(sbX + 33f, sbY, sbW - 33f - clearReserve, sbH,
                search, "Search all modules", 11f, sbFocused);

        hit(sbX, sbY, sbW - (search.isEmpty() ? 0f : 26f), sbH, () -> {
            focusAcquiredThisClick = true;
            commitTextValueIfEditing();
            closePopovers();
            focusField = FocusField.SEARCH;
            lastTypedAt = System.currentTimeMillis();
        }, null);

        if (!search.isEmpty()) {
            float clX = sbX + sbW - 24f;
            float clY = sbY + 6f;
            boolean clHov = hover(clX, clY, 20f, 26f);
            PanelNvg.textCentered(PanelNvg.medium(), "×", clX + 10f, sbY + sbH * 0.5f - 0.5f, 16f,
                    clHov ? t.text : t.muted);
            hit(clX, clY, 20f, 26f, () -> {
                search = "";
                moduleScroll = moduleTargetScroll = 0f;
                ensureSelection();
                persistToStore();
            }, null);
        }

        // Scrollable Module List
        float listX = x + 1f;
        float listY = sbY + sbH + 7f;
        float listW = w - 2f;
        float listH = Math.max(40f, (y + h - 1f) - listY);
        modListX0 = listX;
        modListY0 = listY;
        modListX1 = listX + listW;
        modListY1 = listY + listH;

        pushClip(listX, listY, listW, listH);

        if (modules.isEmpty()) {
            moduleMaxScroll = 0f;
            moduleScroll = moduleTargetScroll = 0f;
            PanelNvg.textCentered(PanelNvg.regular(), "No modules match “" + search + "”.",
                    listX + listW * 0.5f, listY + 46f, 11f, t.muted);
        } else {
            float itemX = listX + 12f;
            float itemW = listW - 24f;
            float itemH = 48f;
            float curY = listY + 3f - moduleScroll;
            float startY = curY;

            for (Module mod : modules) {
                if (curY + itemH >= listY - 8f && curY <= listY + listH + 8f) {
                    drawModuleItem(itemX, curY, itemW, itemH, mod, selected == mod, searching);
                }
                curY += itemH;
            }

            float contentH = (curY - startY) + 16f;
            moduleMaxScroll = Math.max(0f, contentH - listH);
            moduleTargetScroll = clamp(moduleTargetScroll, 0f, moduleMaxScroll);
            if (moduleScroll > moduleMaxScroll) moduleScroll = moduleMaxScroll;

            drawScrollbar(listX + listW - 7f, listY + 4f, 3.5f, listH - 10f, moduleScroll, moduleMaxScroll, listH, contentH);
        }

        popClip();
    }

    private void drawModuleItem(float x, float y, float w, float h, Module mod, boolean active, boolean showCategory) {
        PanelTheme t = theme();
        boolean hov = hover(x, y, w, h);
        float hv = anim("mod:" + mod.getName(), (active || hov) ? 1f : 0f, 20f);

        if (hv > 0.01f) {
            PanelNvg.roundedRect(x, y + 1f, w, h - 2f, 10f, PanelTheme.accentAlpha(0.08f * hv));
        } else {
            PanelNvg.rect(x + 6f, y + h - 1f, w - 12f, 1f, t.line);
        }

        // Active 2px vertical bar on left edge
        if (active) {
            PanelNvg.roundedRect(x, y + 12f, 2f, h - 24f, 1f, PanelTheme.ACCENT);
        }

        // Module checkbox (18x18)
        float chkX = x + 10f;
        float chkY = y + (h - 18f) * 0.5f;
        drawCheckbox(chkX, chkY, 18f, 5f, mod.isEnabled(), "mchk:" + mod.getName());

        // Copy: Name + Subtitle
        float copyX = chkX + 18f + 11f;
        float copyMaxW = w - 68f;
        int nameColor = mod.isEnabled() || active ? t.text : PanelNvg.mix(t.text, t.muted, 0.25f);
        PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), mod.getName(), 12.5f, copyMaxW),
                copyX, y + 17f, 12.5f, nameColor);

        int visibleCount = countVisibleSettings(mod);
        String sub = (showCategory ? mod.getCategory().getName() + " · " : "") + visibleCount + " settings";
        PanelNvg.text(PanelNvg.regular(), sub, copyX, y + 33f, 9f, t.muted);

        // Right gear icon
        int gearColor = (active || hov) ? PanelTheme.ACCENT : t.faint;
        PanelNvg.drawIcon(Icon.GEAR, x + w - 19f, y + h * 0.5f, 15f, gearColor);

        // Row click selects module; checkbox click toggles module without changing selection
        hit(x, y, w, h, () -> selectModule(mod), () -> toggleModule(mod));
        hit(chkX - 4f, chkY - 4f, 26f, 26f, () -> toggleModule(mod), null);
    }

    // ---- 5. Config Workspace (0.72fr list : 1.28fr actions) -----------------------------------

    private void drawConfigWorkspace(float x, float y, float w, float h) {
        float innerX = x + WORKSPACE_PAD;
        float innerY = y + WORKSPACE_PAD;
        float innerW = w - WORKSPACE_PAD * 2f;
        float innerH = h - WORKSPACE_PAD * 2f;

        float usableW = innerW - WORKSPACE_GAP;
        float leftW = Math.max(260f, Math.round(usableW * (0.72f / 2.0f)));
        float rightW = Math.max(300f, usableW - leftW);

        drawConfigListPanel(innerX, innerY, leftW, innerH);
        drawConfigActionsPanel(innerX + leftW + WORKSPACE_GAP, innerY, rightW, innerH);
    }

    private void drawConfigListPanel(float x, float y, float w, float h) {
        PanelTheme t = theme();
        drawPanelCard(x, y, w, h);

        List<String> configs = getSortedConfigs();
        String currentConfig = getCurrentConfigName();

        // Heading (71px)
        PanelNvg.rect(x + 1f, y + PANEL_HEAD_H - 1f, w - 2f, 1f, t.line);
        PanelNvg.textTracked(PanelNvg.bold(), "PROFILES", x + 18f, y + 23f, 9f, 1.1f, t.muted);
        PanelNvg.text(PanelNvg.bold(), "Configurations", x + 18f, y + 44f, 17f, t.text);

        String countStr = String.valueOf(configs.size());
        float badgeW = Math.max(28f, PanelNvg.textWidth(PanelNvg.bold(), countStr, 10f) + 16f);
        float badgeX = x + w - 18f - badgeW;
        float badgeY = y + (PANEL_HEAD_H - 25f) * 0.5f;
        PanelNvg.roundedRect(badgeX, badgeY, badgeW, 25f, 8f, PanelTheme.accentAlpha(0.09f));
        PanelNvg.strokeRoundedRect(badgeX, badgeY, badgeW, 25f, 8f, 1f, PanelTheme.accentAlpha(0.20f));
        PanelNvg.textCentered(PanelNvg.bold(), countStr, badgeX + badgeW * 0.5f, badgeY + 12.5f, 10f, PanelTheme.ACCENT);

        // Scrollable config list
        float listX = x + 1f;
        float listY = y + PANEL_HEAD_H;
        float listW = w - 2f;
        float listH = Math.max(40f, h - PANEL_HEAD_H - 1f);
        cfgListX0 = listX;
        cfgListY0 = listY;
        cfgListX1 = listX + listW;
        cfgListY1 = listY + listH;

        pushClip(listX, listY, listW, listH);

        float itemX = listX + 11f;
        float itemW = listW - 22f;
        float itemH = 60f;
        float curY = listY + 12f - configScroll;
        float startY = curY;

        for (String cfg : configs) {
            boolean active = cfg.equals(selectedConfig);
            boolean isCurrent = cfg.equalsIgnoreCase(currentConfig);
            boolean hov = hover(itemX, curY, itemW, itemH);

            if (active || hov) {
                PanelNvg.roundedRect(itemX, curY, itemW, itemH, 12f, t.soft);
                PanelNvg.strokeRoundedRect(itemX, curY, itemW, itemH, 12f, 1f,
                        active ? PanelTheme.accentAlpha(0.24f) : t.line);
            }
            if (active) {
                pushClip(itemX, curY, itemW, itemH);
                PanelNvg.roundedRect(itemX, curY, 3f, itemH, 1.5f, PanelTheme.ACCENT);
                popClip();
            }

            // 35x35 icon box
            float ix = itemX + 10f;
            float iy = curY + (itemH - 35f) * 0.5f;
            PanelNvg.roundedRect(ix, iy, 35f, 35f, 10f, PanelTheme.accentAlpha(0.10f));
            PanelNvg.drawIcon(Icon.CONFIGS, ix + 17.5f, iy + 17.5f, 18f, PanelTheme.ACCENT);

            // ACTIVE pill if current
            float pillReserve = 10f;
            if (isCurrent) {
                float pw = 46f, ph = 18f;
                float px = itemX + itemW - 10f - pw;
                float py = curY + (itemH - ph) * 0.5f;
                PanelNvg.roundedRect(px, py, pw, ph, 5f, PanelTheme.ACTIVE_PILL_BG);
                PanelNvg.textCentered(PanelNvg.bold(), "ACTIVE", px + pw * 0.5f, py + ph * 0.5f, 8f, PanelTheme.ACTIVE_PILL_TEXT);
                pillReserve = pw + 16f;
            }

            float tx = ix + 35f + 10f;
            float maxTextW = (itemX + itemW - pillReserve) - tx;
            PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), cfg, 12.5f, maxTextW),
                    tx, curY + 22f, 12.5f, t.text);
            PanelNvg.text(PanelNvg.regular(), isCurrent ? "Active profile" : "Saved profile",
                    tx, curY + 40f, 9f, t.muted);

            hit(itemX, curY, itemW, itemH, () -> {
                selectedConfig = cfg;
                persistToStore();
            }, null);

            curY += itemH + 4f;
        }

        float contentH = (curY - startY) + 20f;
        configMaxScroll = Math.max(0f, contentH - listH);
        configTargetScroll = clamp(configTargetScroll, 0f, configMaxScroll);
        if (configScroll > configMaxScroll) configScroll = configMaxScroll;

        drawScrollbar(listX + listW - 7f, listY + 6f, 3.5f, listH - 12f, configScroll, configMaxScroll, listH, contentH);
        popClip();
    }

    private void drawConfigActionsPanel(float x, float y, float w, float h) {
        PanelTheme t = theme();
        drawPanelCard(x, y, w, h);

        float pad = 26f;
        float cx = x + pad;
        float cw = w - pad * 2f;
        float curY = y + pad + 4f;

        // Hero section
        PanelNvg.dropShadow(cx, curY, 55f, 55f, 16f, 18f, 6f, PanelTheme.accentAlpha(0.13f));
        PanelNvg.roundedRect(cx, curY, 55f, 55f, 16f, PanelTheme.accentAlpha(0.10f));
        PanelNvg.strokeRoundedRect(cx, curY, 55f, 55f, 16f, 1f, PanelTheme.accentAlpha(0.20f));
        PanelNvg.drawIcon(Icon.CONFIG_HERO, cx + 27.5f, curY + 27.5f, 27f, PanelTheme.ACCENT);

        float heroTx = cx + 55f + 16f;
        float heroMaxW = cw - 71f;
        PanelNvg.textTracked(PanelNvg.bold(), "SELECTED CONFIG", heroTx, curY + 8f, 9f, 1.1f, t.muted);
        String heroName = selectedConfig.isBlank() ? "No configuration" : selectedConfig;
        PanelNvg.text(PanelNvg.bold(), PanelNvg.ellipsize(PanelNvg.bold(), heroName, 20f, heroMaxW),
                heroTx, curY + 28f, 20f, t.text);
        PanelNvg.text(PanelNvg.regular(), PanelNvg.ellipsize(PanelNvg.regular(),
                "保存当前模块、键位和全部设置，或恢复已有配置。", 10.5f, heroMaxW),
                heroTx, curY + 49f, 10.5f, t.muted);

        curY += 55f + 25f;
        PanelNvg.rect(cx, curY, cw, 1f, t.line);

        // Create new profile section
        curY += 24f;
        PanelNvg.text(PanelNvg.bold(), "Create a new profile", cx, curY + 6f, 11.5f, t.text);
        curY += 20f;

        float btnW = 88f;
        float inpW = cw - btnW - 9f;
        float inpH = 39f;
        boolean inpFocused = focusField == FocusField.CONFIG_CREATE;
        if (inpFocused) {
            PanelNvg.strokeRoundedRect(cx - 2f, curY - 2f, inpW + 4f, inpH + 4f, 12f, 2f, PanelTheme.accentAlpha(0.14f));
        }
        PanelNvg.roundedRect(cx, curY, inpW, inpH, 10f, t.soft);
        PanelNvg.strokeRoundedRect(cx, curY, inpW, inpH, 10f, 1f,
                inpFocused ? PanelTheme.accentAlpha(0.52f) : t.line);
        drawSingleLineFieldText(cx + 12f, curY, inpW - 24f, inpH,
                configNameInput, "Config name", 11.5f, inpFocused);
        hit(cx, curY, inpW, inpH, () -> {
            focusAcquiredThisClick = true;
            commitTextValueIfEditing();
            closePopovers();
            focusField = FocusField.CONFIG_CREATE;
            lastTypedAt = System.currentTimeMillis();
        }, null);

        boolean canCreate = !configNameInput.trim().isEmpty();
        float createX = cx + inpW + 9f;
        boolean createHov = canCreate && hover(createX, curY, btnW, inpH);
        if (canCreate) {
            PanelNvg.dropShadow(createX, curY, btnW, inpH, 10f, 14f, 5f, PanelTheme.accentAlpha(0.22f));
        }
        PanelNvg.roundedRect(createX, curY, btnW, inpH, 10f,
                canCreate ? (createHov ? 0xFF7480F2 : PanelTheme.ACCENT) : PanelTheme.accentAlpha(0.45f));
        PanelNvg.textCentered(PanelNvg.bold(), "Create", createX + btnW * 0.5f, curY + inpH * 0.5f, 11.5f,
                canCreate ? 0xFFFFFFFF : 0xAAFFFFFF);
        if (canCreate) {
            hit(createX, curY, btnW, inpH, () -> runConfigAction("create"), null);
        }

        curY += inpH + 24f;
        PanelNvg.rect(cx, curY, cw, 1f, t.line);

        // Action Grid: Load / Save / Delete
        curY += 23f;
        float cardGap = 10f;
        float cardW = (cw - cardGap * 2f) / 3f;
        float cardH = 77f;
        boolean hasSelected = !selectedConfig.isBlank();
        boolean canDelete = hasSelected && !selectedConfig.equalsIgnoreCase("default");

        drawConfigActionCard(cx, curY, cardW, cardH, Icon.LOAD, "Load", "Apply selected profile",
                hasSelected, false, "cfg:load", () -> runConfigAction("load"));
        drawConfigActionCard(cx + cardW + cardGap, curY, cardW, cardH, Icon.SAVE, "Save", "Overwrite with current state",
                hasSelected, false, "cfg:save", () -> runConfigAction("save"));
        drawConfigActionCard(cx + (cardW + cardGap) * 2f, curY, cardW, cardH, Icon.DELETE, "Delete", "Remove selected profile",
                canDelete, true, "cfg:delete", () -> pendingDeleteConfig = selectedConfig);
    }

    private void drawConfigActionCard(float x, float y, float w, float h, Icon icon, String title, String desc,
                                      boolean enabled, boolean danger, String animKey, Runnable onClick) {
        PanelTheme t = theme();
        boolean hov = enabled && hover(x, y, w, h);
        float hv = anim(animKey, hov ? 1f : 0f, 18f);
        float drawY = y - hv * 2f;

        int bg = !enabled ? PanelNvg.fade(t.soft, 0.55f)
                : danger ? PanelNvg.mix(t.soft, PanelTheme.DANGER_BG, hv)
                : PanelNvg.mix(t.soft, PanelTheme.accentAlpha(0.08f), hv);
        int border = !enabled ? PanelNvg.fade(t.line, 0.55f)
                : danger ? PanelNvg.mix(t.line, PanelTheme.DANGER_BORDER, hv)
                : PanelNvg.mix(t.line, PanelTheme.accentAlpha(0.30f), hv);
        int iconColor = danger ? PanelTheme.DANGER : PanelTheme.ACCENT;
        int titleColor = danger && hv > 0.2f ? PanelNvg.mix(t.text, PanelTheme.DANGER, hv) : t.text;
        float opacity = enabled ? 1f : 0.48f;

        PanelNvg.roundedRect(x, drawY, w, h, 12f, bg);
        PanelNvg.strokeRoundedRect(x, drawY, w, h, 12f, 1f, border);

        PanelNvg.drawIcon(icon, x + 23.5f, drawY + h * 0.5f, 21f, PanelNvg.fade(iconColor, opacity));
        float tx = x + 44f;
        float maxW = w - 54f;
        PanelNvg.text(PanelNvg.bold(), title, tx, drawY + h * 0.5f - 8f, 11.5f, PanelNvg.fade(titleColor, opacity));
        PanelNvg.text(PanelNvg.regular(), PanelNvg.ellipsize(PanelNvg.regular(), desc, 8.8f, maxW),
                tx, drawY + h * 0.5f + 9f, 8.8f, PanelNvg.fade(t.muted, opacity));

        if (enabled) {
            hit(x, y, w, h, onClick, null);
        }
    }

    // ---- 6. Overlay Popovers (Mode Menu, HSB Color Picker, Delete Confirm, Toast) -------------

    private void drawModeMenuOverlay() {
        PanelTheme t = theme();
        ModeValue mode = openModeValue;
        String[] options = mode.getModes();
        float itemH = 31f;
        float pad = 5f;
        float contentH = options.length * itemH + pad * 2f;
        float menuH = Math.min(190f, contentH);
        float menuW = Math.max(140f, openModeAnchorW);
        float menuX = clamp(openModeAnchorX, SIDEBAR_W + 12f, W - menuW - 12f);

        // Place below trigger if room, else flip above trigger
        float belowY = openModeAnchorY + openModeAnchorH + 6f;
        float menuY = (belowY + menuH <= H - STATUSBAR_H - 10f)
                ? belowY
                : Math.max(TITLEBAR_H + 10f, openModeAnchorY - menuH - 6f);

        modeMenuX0 = menuX;
        modeMenuY0 = menuY;
        modeMenuX1 = menuX + menuW;
        modeMenuY1 = menuY + menuH;

        PanelNvg.dropShadow(menuX, menuY, menuW, menuH, 10f, 24f, 10f, t.menuShadow);
        PanelNvg.roundedRect(menuX, menuY, menuW, menuH, 10f, t.surfaceSolid);
        PanelNvg.strokeRoundedRect(menuX, menuY, menuW, menuH, 10f, 1f, t.lineStrong);

        pushClip(menuX + 1f, menuY + 1f, menuW - 2f, menuH - 2f);
        float curY = menuY + pad - modeMenuScroll;
        String current = mode.getValue() == null ? "" : mode.getValue();

        for (String opt : options) {
            boolean selected = opt.equals(current);
            boolean hov = hover(menuX + pad, curY, menuW - pad * 2f, itemH);
            if (selected || hov) {
                PanelNvg.roundedRect(menuX + pad, curY, menuW - pad * 2f, itemH, 7f, PanelTheme.accentAlpha(0.10f));
            }
            int txtColor = selected ? PanelTheme.ACCENT : (hov ? t.text : t.muted);
            int font = selected ? PanelNvg.bold() : PanelNvg.regular();
            PanelNvg.text(font, PanelNvg.ellipsize(font, opt, 10.8f, menuW - pad * 2f - 28f),
                    menuX + pad + 8f, curY + itemH * 0.5f, 10.8f, txtColor);
            if (selected) {
                PanelNvg.drawIcon(Icon.CHECK, menuX + menuW - pad - 14f, curY + itemH * 0.5f, 13f, PanelTheme.ACCENT, 2.0f, 0f);
            }
            hit(menuX + pad, curY, menuW - pad * 2f, itemH, () -> {
                openModeValue = null;
                mode.selectFromGui(opt);
            }, null);
            curY += itemH;
        }

        modeMenuMaxScroll = Math.max(0f, contentH - menuH);
        modeMenuTargetScroll = clamp(modeMenuTargetScroll, 0f, modeMenuMaxScroll);
        if (modeMenuScroll > modeMenuMaxScroll) modeMenuScroll = modeMenuMaxScroll;

        drawScrollbar(menuX + menuW - 6f, menuY + 5f, 3f, menuH - 10f, modeMenuScroll, modeMenuMaxScroll, menuH, contentH);
        popClip();
    }

    private void drawColorPickerOverlay() {
        PanelTheme t = theme();
        ColorValue cv = openColorValue;
        float popW = 228f;
        float popH = 226f;
        float popX = clamp(openColorAnchorX + openColorAnchorW - popW, SIDEBAR_W + 16f, W - popW - 16f);
        float belowY = openColorAnchorY + openColorAnchorH + 8f;
        float popY = (belowY + popH <= H - STATUSBAR_H - 10f)
                ? belowY
                : Math.max(TITLEBAR_H + 10f, openColorAnchorY - popH - 8f);

        PanelNvg.dropShadow(popX, popY, popW, popH, 14f, 26f, 10f, t.menuShadow);
        PanelNvg.roundedRect(popX, popY, popW, popH, 14f, t.surfaceSolid);
        PanelNvg.strokeRoundedRect(popX, popY, popW, popH, 14f, 1f, t.lineStrong);

        // Catch clicks inside popover so outside click closes it
        hit(popX, popY, popW, popH, () -> {
            if (focusField == FocusField.COLOR_HEX) focusField = FocusField.NONE;
        }, null);

        // 2D Saturation / Brightness canvas
        colorSbX = popX + 12f;
        colorSbY = popY + 12f;
        colorSbW = popW - 24f;
        colorSbH = 132f;
        PanelNvg.drawSbSquare(colorSbX, colorSbY, colorSbW, colorSbH, cv.getHue(), 8f);
        PanelNvg.strokeRoundedRect(colorSbX, colorSbY, colorSbW, colorSbH, 8f, 1f, t.line);

        float sbThumbX = colorSbX + clamp(cv.getSaturation(), 0f, 1f) * colorSbW;
        float sbThumbY = colorSbY + (1f - clamp(cv.getBrightness(), 0f, 1f)) * colorSbH;
        PanelNvg.circle(sbThumbX, sbThumbY, 6.5f, 0x55000000);
        PanelNvg.strokeCircle(sbThumbX, sbThumbY, 5.5f, 2f, 0xFFFFFFFF);

        hit(colorSbX, colorSbY, colorSbW, colorSbH, () -> {
            focusField = FocusField.NONE;
            dragKind = DragKind.COLOR_SB;
            applyColorSb(cv, mouseX, mouseY);
        }, null);

        // Rainbow Hue bar
        colorHueX = colorSbX;
        colorHueY = colorSbY + colorSbH + 12f;
        colorHueW = colorSbW;
        colorHueH = 14f;
        PanelNvg.drawHueBar(colorHueX, colorHueY, colorHueW, colorHueH, 7f);

        float hueThumbX = colorHueX + clamp(cv.getHue(), 0f, 1f) * colorHueW;
        float hueThumbCy = colorHueY + colorHueH * 0.5f;
        PanelNvg.circle(hueThumbX, hueThumbCy, 8f, 0x33000000);
        PanelNvg.circle(hueThumbX, hueThumbCy, 7f, 0xFFFFFFFF);
        PanelNvg.circle(hueThumbX, hueThumbCy, 4.8f, Color.HSBtoRGB(cv.getHue(), 1f, 1f));

        hit(colorHueX - 4f, colorHueY - 4f, colorHueW + 8f, colorHueH + 8f, () -> {
            focusField = FocusField.NONE;
            dragKind = DragKind.COLOR_HUE;
            applyColorHue(cv, mouseX);
        }, null);

        // Bottom preview swatch + editable Hex field
        float botY = colorHueY + colorHueH + 14f;
        float botH = 30f;
        Color current = cv.getValue();
        PanelNvg.roundedRect(colorSbX, botY, 34f, botH, 8f, 0xFF000000 | (current.getRGB() & 0x00FFFFFF));
        PanelNvg.strokeRoundedRect(colorSbX, botY, 34f, botH, 8f, 1f, t.lineStrong);

        float hexX = colorSbX + 42f;
        float hexW = colorSbW - 42f;
        boolean hexFocused = focusField == FocusField.COLOR_HEX;
        PanelNvg.roundedRect(hexX, botY, hexW, botH, 8f, t.soft);
        PanelNvg.strokeRoundedRect(hexX, botY, hexW, botH, 8f, 1f,
                hexFocused ? PanelTheme.accentAlpha(0.52f) : t.line);
        String hexShown = hexFocused ? colorHexBuffer : formatColorHex(current);
        drawSingleLineFieldText(hexX + 10f, botY, hexW - 20f, botH, hexShown, "#6874ec", 11f, hexFocused);
        hit(hexX, botY, hexW, botH, () -> {
            focusAcquiredThisClick = true;
            focusField = FocusField.COLOR_HEX;
            colorHexBuffer = formatColorHex(cv.getValue());
            lastTypedAt = System.currentTimeMillis();
        }, null);
    }

    private void drawDeleteConfirmOverlay() {
        PanelTheme t = theme();
        PanelNvg.rect(0, 0, W, H, t.dark ? 0x66000000 : 0x3D141824);

        float dw = 340f;
        float dh = 152f;
        float dx = (W - dw) * 0.5f;
        float dy = (H - dh) * 0.5f;

        PanelNvg.dropShadow(dx, dy, dw, dh, 18f, 34f, 12f, t.shadow);
        PanelNvg.roundedRect(dx, dy, dw, dh, 18f, t.surfaceSolid);
        PanelNvg.strokeRoundedRect(dx, dy, dw, dh, 18f, 1f, t.lineStrong);

        // Consume backdrop clicks to cancel
        hit(0, 0, W, H, () -> pendingDeleteConfig = null, null);
        hit(dx, dy, dw, dh, () -> {}, null);

        PanelNvg.text(PanelNvg.bold(), "删除配置", dx + 22f, dy + 32f, 15.5f, t.text);
        String msg = PanelNvg.ellipsize(PanelNvg.regular(),
                "确定要删除配置 “" + pendingDeleteConfig + "” 吗？此操作无法撤销。", 11.5f, dw - 44f);
        PanelNvg.text(PanelNvg.regular(), msg, dx + 22f, dy + 64f, 11.5f, t.muted);

        float btnH = 34f;
        float btnW = 92f;
        float btnY = dy + dh - 20f - btnH;

        // Cancel button
        float cancelX = dx + dw - 22f - btnW * 2f - 10f;
        boolean cancelHov = hover(cancelX, btnY, btnW, btnH);
        PanelNvg.roundedRect(cancelX, btnY, btnW, btnH, 9f, cancelHov ? t.surfaceHover : t.soft);
        PanelNvg.strokeRoundedRect(cancelX, btnY, btnW, btnH, 9f, 1f, t.lineStrong);
        PanelNvg.textCentered(PanelNvg.medium(), "取消", cancelX + btnW * 0.5f, btnY + btnH * 0.5f, 11.5f, t.text);
        hit(cancelX, btnY, btnW, btnH, () -> pendingDeleteConfig = null, null);

        // Confirm Delete button
        float delX = dx + dw - 22f - btnW;
        boolean delHov = hover(delX, btnY, btnW, btnH);
        PanelNvg.roundedRect(delX, btnY, btnW, btnH, 9f, delHov ? 0xFFE35C68 : PanelTheme.DANGER);
        PanelNvg.textCentered(PanelNvg.bold(), "删除", delX + btnW * 0.5f, btnY + btnH * 0.5f, 11.5f, 0xFFFFFFFF);
        hit(delX, btnY, btnW, btnH, () -> {
            String target = pendingDeleteConfig;
            pendingDeleteConfig = null;
            if (target != null) {
                selectedConfig = target;
                runConfigAction("delete");
            }
        }, null);
    }

    private void drawToast() {
        if (toastText == null || toastText.isEmpty()) return;
        long elapsed = System.currentTimeMillis() - toastAt;
        if (elapsed >= TOAST_DURATION_MS) {
            toastText = "";
            return;
        }
        float in = clamp(elapsed / 200f, 0f, 1f);
        float out = elapsed > TOAST_DURATION_MS - 260L
                ? clamp((TOAST_DURATION_MS - elapsed) / 260f, 0f, 1f) : 1f;
        float vis = easeOutCubic(in) * out;

        PanelTheme t = theme();
        float fs = 10.5f;
        float tw = PanelNvg.textWidth(PanelNvg.bold(), toastText, fs);
        float bw = tw + 26f;
        float bh = 30f;
        float bx = W - 18f - bw;
        float by = H - STATUSBAR_H - 12f - bh + (1f - easeOutCubic(in)) * 8f;

        PanelNvg.dropShadow(bx, by, bw, bh, 9f, 20f, 6f, PanelNvg.fade(t.shadow, vis));
        PanelNvg.roundedRect(bx, by, bw, bh, 9f, PanelNvg.fade(t.surfaceSolid, vis));
        PanelNvg.strokeRoundedRect(bx, by, bw, bh, 9f, 1f,
                PanelNvg.fade(toastError ? PanelTheme.TOAST_ERR_BORDER : PanelTheme.TOAST_OK_BORDER, vis));
        PanelNvg.textCentered(PanelNvg.bold(), toastText, bx + bw * 0.5f, by + bh * 0.5f, fs,
                PanelNvg.fade(toastError ? PanelTheme.TOAST_ERR_TEXT : PanelTheme.TOAST_OK_TEXT, vis));
    }

    // ---- Shared Drawing Helpers ---------------------------------------------------------------

    private void drawCheckbox(float x, float y, float size, float radius, boolean checked, String animKey) {
        PanelTheme t = theme();
        float av = anim(animKey, checked ? 1f : 0f, 22f);
        if (av > 0.05f) {
            PanelNvg.dropShadow(x, y, size, size, radius, 8f, 3f, PanelTheme.accentAlpha(0.25f * av));
        }
        int bg = PanelNvg.mix(t.surfaceSolid, PanelTheme.ACCENT, av);
        int border = PanelNvg.mix(t.lineStrong, PanelTheme.ACCENT, av);
        PanelNvg.roundedRect(x, y, size, size, radius, bg);
        PanelNvg.strokeRoundedRect(x, y, size, size, radius, 1f, border);
        if (av > 0.05f) {
            float checkSize = size * (0.45f + 0.28f * av);
            PanelNvg.drawIcon(Icon.CHECK, x + size * 0.5f, y + size * 0.5f, checkSize,
                    PanelNvg.fade(0xFFFFFFFF, av), 2.1f, 0f);
        }
    }

    private void drawSingleLineFieldText(float x, float y, float w, float h, String value,
                                         String placeholder, float fontSize, boolean focused) {
        PanelTheme t = theme();
        float cy = y + h * 0.5f;
        pushClip(x, y, w, h);
        if ((value == null || value.isEmpty()) && !focused) {
            PanelNvg.text(PanelNvg.regular(), placeholder, x, cy, fontSize, t.faint);
        } else {
            String text = value == null ? "" : value;
            float tw = PanelNvg.textWidth(PanelNvg.regular(), text, fontSize);
            float offsetX = tw > w - 4f ? (w - 4f - tw) : 0f;
            if (!text.isEmpty()) {
                PanelNvg.text(PanelNvg.regular(), text, x + offsetX, cy, fontSize, t.text);
            } else if (!placeholder.isEmpty()) {
                PanelNvg.text(PanelNvg.regular(), placeholder, x, cy, fontSize, t.faint);
            }
            if (focused) {
                long blink = (System.currentTimeMillis() - lastTypedAt) % 1000L;
                if (blink < 560L) {
                    float caretX = x + offsetX + tw + 1f;
                    PanelNvg.rect(caretX, cy - fontSize * 0.58f, 1.3f, fontSize * 1.16f, PanelTheme.ACCENT);
                }
            }
        }
        popClip();
    }

    private void drawScrollbar(float x, float y, float w, float trackH,
                               float scroll, float maxScroll, float viewH, float contentH) {
        if (maxScroll <= 0.5f || contentH <= viewH) return;
        float thumbH = Math.max(24f, trackH * (viewH / contentH));
        float ratio = clamp(scroll / maxScroll, 0f, 1f);
        float thumbY = y + (trackH - thumbH) * ratio;
        PanelNvg.roundedRect(x, thumbY, w, thumbH, w * 0.5f, PanelTheme.accentAlpha(0.36f));
    }

    // ---- Input Handling -----------------------------------------------------------------------

    @Override
    public boolean mouseClicked(Click event, boolean doubleClick) {
        if (closing) return true;
        updateViewportLayout();
        mouseX = toLogicalX(event.x());
        mouseY = toLogicalY(event.y());
        int button = event.button();

        // Active KeyValue mouse binding (middle & side buttons 2..7 -> button - 100)
        if (bindingKeyValue != null) {
            if (bindingKeyValue.isMouseAllowed() && button >= 2 && button <= 7) {
                bindingKeyValue.setValue(KeyUtil.mouseKeyCode(button));
                bindingKeyValue = null;
                bindingModule = null;
                return true;
            }
            bindingKeyValue = null;
            bindingModule = null;
            return true;
        }
        if (bindingModule != null) {
            bindingModule = null;
            return true;
        }

        boolean right = button == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
        boolean left = button == GLFW.GLFW_MOUSE_BUTTON_LEFT;
        if (!left && !right) return true;

        // 1. Check overlay hit regions first (mode dropdown, color picker, delete modal)
        if (hasOverlayOpen()) {
            for (int i = overlayHits.size() - 1; i >= 0; i--) {
                HitRegion region = overlayHits.get(i);
                if (!region.contains(mouseX, mouseY)) continue;
                Runnable action = right ? region.onRight : region.onLeft;
                if (action != null) {
                    action.run();
                    return true;
                }
            }
            // Clicked outside active popover -> dismiss it
            closePopovers();
            return true;
        }

        // 2. Check main UI hit regions
        focusAcquiredThisClick = false;
        for (int i = hits.size() - 1; i >= 0; i--) {
            HitRegion region = hits.get(i);
            if (!region.contains(mouseX, mouseY)) continue;
            Runnable action = right ? region.onRight : region.onLeft;
            if (action != null) {
                action.run();
                if (!focusAcquiredThisClick && focusField != FocusField.NONE) {
                    commitTextValueIfEditing();
                    focusField = FocusField.NONE;
                    focusedTextValue = null;
                }
                return true;
            }
        }

        // Click inside shell on empty space unfocuses text inputs
        commitTextValueIfEditing();
        focusField = FocusField.NONE;
        focusedTextValue = null;

        // Click outside shell closes ClickGUI
        if (mouseX < 0f || mouseX > W || mouseY < 0f || mouseY > H) {
            close();
        }
        return true;
    }

    @Override
    public boolean mouseDragged(Click event, double deltaX, double deltaY) {
        if (closing || dragKind == DragKind.NONE) return super.mouseDragged(event, deltaX, deltaY);
        updateViewportLayout();
        mouseX = toLogicalX(event.x());
        mouseY = toLogicalY(event.y());

        switch (dragKind) {
            case SLIDER -> {
                if (draggingSlider != null) {
                    applySliderPosition(draggingSlider, mouseX, draggingSliderX, draggingSliderW);
                }
            }
            case COLOR_SB -> {
                if (openColorValue != null) {
                    applyColorSb(openColorValue, mouseX, mouseY);
                }
            }
            case COLOR_HUE -> {
                if (openColorValue != null) {
                    applyColorHue(openColorValue, mouseX);
                }
            }
            default -> {
            }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(Click event) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            dragKind = DragKind.NONE;
            draggingSlider = null;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (closing) return true;
        updateViewportLayout();
        float lx = toLogicalX(x);
        float ly = toLogicalY(y);
        float delta = (float) vertical * 42f;

        if (openModeValue != null && lx >= modeMenuX0 && lx <= modeMenuX1 && ly >= modeMenuY0 && ly <= modeMenuY1) {
            modeMenuTargetScroll = clamp(modeMenuTargetScroll - delta, 0f, modeMenuMaxScroll);
            return true;
        }
        if (pendingDeleteConfig != null) {
            return true;
        }
        if (view == View.CONFIGS) {
            if (lx >= cfgListX0 && lx <= cfgListX1 && ly >= cfgListY0 && ly <= cfgListY1) {
                configTargetScroll = clamp(configTargetScroll - delta, 0f, configMaxScroll);
                return true;
            }
            return true;
        }
        if (lx >= modListX0 && lx <= modListX1 && ly >= modListY0 && ly <= modListY1) {
            moduleTargetScroll = clamp(moduleTargetScroll - delta, 0f, moduleMaxScroll);
            return true;
        }
        if (lx >= setListX0 && lx <= setListX1 && ly >= setListY0 && ly <= setListY1) {
            settingsTargetScroll = clamp(settingsTargetScroll - delta, 0f, settingsMaxScroll);
            return true;
        }
        return true;
    }

    @Override
    public boolean keyReleased(KeyInput event) {
        if (event.key() == ignoredOpeningKey) {
            ignoredOpeningKey = GLFW.GLFW_KEY_UNKNOWN;
        }
        return super.keyReleased(event);
    }

    @Override
    public boolean keyPressed(KeyInput event) {
        int key = event.key();
        if (key == ignoredOpeningKey) return true;
        boolean ctrl = (event.modifiers() & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0;

        // 1. Active keybinding capture
        if (bindingModule != null || bindingKeyValue != null) {
            boolean clearing = key == GLFW.GLFW_KEY_ESCAPE
                    || key == GLFW.GLFW_KEY_DELETE
                    || key == GLFW.GLFW_KEY_BACKSPACE;
            if (bindingKeyValue != null) {
                bindingKeyValue.setValue(clearing ? 0 : key);
            } else if (bindingModule != null) {
                bindingModule.setKey(clearing ? -1 : key);
            }
            bindingModule = null;
            bindingKeyValue = null;
            return true;
        }

        // 2. Delete confirmation dialog
        if (pendingDeleteConfig != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                pendingDeleteConfig = null;
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                String target = pendingDeleteConfig;
                pendingDeleteConfig = null;
                selectedConfig = target;
                runConfigAction("delete");
                return true;
            }
            return true;
        }

        // 3. Focused text inputs
        if (focusField != FocusField.NONE) {
            return handleFocusedKey(key, ctrl);
        }

        // 4. Global Escape / ClickGui toggle key
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (openModeValue != null || openColorValue != null) {
                closePopovers();
                return true;
            }
            close();
            return true;
        }
        ClickGui clickGui = Client.instance != null && Client.instance.getModuleManager() != null
                ? Client.instance.getModuleManager().getModule(ClickGui.class) : null;
        if (clickGui != null && key != GLFW.GLFW_KEY_UNKNOWN && key == clickGui.getKey()) {
            close();
            return true;
        }
        return super.keyPressed(event);
    }

    private boolean handleFocusedKey(int key, boolean ctrl) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            commitTextValueIfEditing();
            focusField = FocusField.NONE;
            focusedTextValue = null;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            switch (focusField) {
                case CONFIG_CREATE -> runConfigAction("create");
                case TEXT_SETTING -> {
                    commitTextValueIfEditing();
                    focusField = FocusField.NONE;
                    focusedTextValue = null;
                }
                case COLOR_HEX -> {
                    applyHexInput();
                    focusField = FocusField.NONE;
                }
                case SEARCH -> focusField = FocusField.NONE;
                default -> {
                }
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            switch (focusField) {
                case SEARCH -> {
                    if (!search.isEmpty()) {
                        search = dropLastCodePoint(search, ctrl);
                        moduleScroll = moduleTargetScroll = 0f;
                        lastTypedAt = System.currentTimeMillis();
                    }
                }
                case CONFIG_CREATE -> {
                    if (!configNameInput.isEmpty()) {
                        configNameInput = dropLastCodePoint(configNameInput, ctrl);
                        lastTypedAt = System.currentTimeMillis();
                    }
                }
                case TEXT_SETTING -> {
                    if (!textEditBuffer.isEmpty()) {
                        textEditBuffer = dropLastCodePoint(textEditBuffer, ctrl);
                        if (focusedTextValue != null) focusedTextValue.setValue(textEditBuffer);
                        lastTypedAt = System.currentTimeMillis();
                    }
                }
                case COLOR_HEX -> {
                    if (!colorHexBuffer.isEmpty()) {
                        colorHexBuffer = dropLastCodePoint(colorHexBuffer, false);
                        tryApplyLiveHex();
                        lastTypedAt = System.currentTimeMillis();
                    }
                }
                default -> {
                }
            }
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_V) {
            String clip = readClipboard();
            if (!clip.isEmpty()) {
                appendTypedText(clip.replaceAll("[\\r\\n]+", " "));
            }
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_C) {
            String current = switch (focusField) {
                case SEARCH -> search;
                case CONFIG_CREATE -> configNameInput;
                case TEXT_SETTING -> textEditBuffer;
                case COLOR_HEX -> colorHexBuffer;
                default -> "";
            };
            if (!current.isEmpty() && client != null && client.keyboard != null) {
                client.keyboard.setClipboard(current);
            }
            return true;
        }
        return true;
    }

    @Override
    public boolean charTyped(CharInput event) {
        if (closing || !event.isValidChar()) return false;
        if (bindingModule != null || bindingKeyValue != null || pendingDeleteConfig != null) return true;
        if (focusField == FocusField.NONE) return false;
        appendTypedText(event.asString());
        return true;
    }

    private void appendTypedText(String ch) {
        if (ch == null || ch.isEmpty()) return;
        lastTypedAt = System.currentTimeMillis();
        switch (focusField) {
            case SEARCH -> {
                search = appendCapped(search, ch, MAX_SEARCH_LEN);
                moduleScroll = moduleTargetScroll = 0f;
            }
            case CONFIG_CREATE -> configNameInput = appendCapped(configNameInput, ch, MAX_CONFIG_NAME_LEN);
            case TEXT_SETTING -> {
                textEditBuffer = appendCapped(textEditBuffer, ch, MAX_TEXT_VALUE_LEN);
                if (focusedTextValue != null) focusedTextValue.setValue(textEditBuffer);
            }
            case COLOR_HEX -> {
                String filtered = ch.replaceAll("[^#0-9a-fA-F]", "");
                if (!filtered.isEmpty()) {
                    colorHexBuffer = appendCapped(colorHexBuffer, filtered, 7);
                    tryApplyLiveHex();
                }
            }
            default -> {
            }
        }
    }

    // ---- Domain Actions & Data Access ---------------------------------------------------------

    private void ensureSelection() {
        List<Module> allModules = getAllModules();
        boolean validCat = false;
        for (Category c : Category.values()) {
            if (c.name().equals(activeCategory)) {
                validCat = true;
                break;
            }
        }
        if (!validCat) {
            activeCategory = Category.Combat.name();
        }

        boolean selectedExists = allModules.stream().anyMatch(m ->
                m.getCategory().name().equals(activeCategory) && m.getName().equals(selectedModuleName));
        if (!selectedExists) {
            settingsScroll = settingsTargetScroll = 0f;
            List<Module> candidates = allModules.stream()
                    .filter(m -> m.getCategory().name().equals(activeCategory))
                    .toList();
            selectedModuleName = candidates.stream()
                    .filter(Module::isEnabled)
                    .map(Module::getName)
                    .findFirst()
                    .orElse(candidates.isEmpty() ? "" : candidates.getFirst().getName());
        }

        List<String> configs = getSortedConfigs();
        String current = getCurrentConfigName();
        if (selectedConfig.isEmpty() || !configs.contains(selectedConfig)) {
            selectedConfig = configs.contains(current) ? current : (configs.isEmpty() ? "" : configs.getFirst());
        }
    }

    private void selectCategory(Category category) {
        commitTextValueIfEditing();
        closePopovers();
        activeCategory = category.name();
        selectedModuleName = "";
        search = "";
        view = View.MODULES;
        moduleScroll = moduleTargetScroll = 0f;
        settingsScroll = settingsTargetScroll = 0f;
        ensureSelection();
        persistToStore();
    }

    private void selectModule(Module module) {
        commitTextValueIfEditing();
        closePopovers();
        activeCategory = module.getCategory().name();
        selectedModuleName = module.getName();
        settingsScroll = settingsTargetScroll = 0f;
        persistToStore();
    }

    private void toggleModule(Module module) {
        if (module == null) return;
        module.setEnabled(!module.isEnabled());
    }

    private void runConfigAction(String action) {
        ConfigManager manager = Client.instance != null ? Client.instance.getConfigManager() : null;
        if (manager == null) {
            showToast("配置管理器未就绪", true);
            return;
        }
        String name = "create".equals(action) ? configNameInput.trim() : selectedConfig.trim();
        if (!isValidConfigName(name)) {
            showToast("配置名称无效", true);
            return;
        }

        switch (action) {
            case "create" -> {
                if (manager.createConfig(name) == null) {
                    showToast("配置已存在", true);
                    return;
                }
                configNameInput = "";
                selectedConfig = name;
                focusField = FocusField.NONE;
                showToast("已创建 " + name, false);
            }
            case "load" -> {
                if (manager.loadConfig(name) == null) {
                    showToast("未找到配置 " + name, true);
                    return;
                }
                showToast("已加载 " + name, false);
            }
            case "save" -> {
                manager.saveConfig(name);
                showToast("已保存 " + name, false);
            }
            case "delete" -> {
                if (name.equalsIgnoreCase("Default")) {
                    showToast("Default 配置不能删除。", true);
                    return;
                }
                if (!manager.deleteConfig(name)) {
                    showToast("无法删除配置 " + name, true);
                    return;
                }
                showToast("已删除 " + name, false);
            }
            default -> {
                return;
            }
        }
        ensureSelection();
        persistToStore();
    }

    private void applySliderPosition(SliderValue num, float pointerX, float trackX, float trackW) {
        float ratio = clamp((pointerX - trackX) / Math.max(1f, trackW), 0f, 1f);
        float raw = num.getMin() + ratio * (num.getMax() - num.getMin());
        float quantized = quantizeNumber(raw, num.getMin(), num.getMax(), num.getInc());
        sliderThumb.move(quantized);
    }

    private void applyColorSb(ColorValue cv, float pointerX, float pointerY) {
        float sat = clamp((pointerX - colorSbX) / Math.max(1f, colorSbW), 0f, 1f);
        float bri = clamp(1f - (pointerY - colorSbY) / Math.max(1f, colorSbH), 0f, 1f);
        cv.setHSB(cv.getHue(), sat, bri);
        colorHexBuffer = formatColorHex(cv.getValue());
    }

    private void applyColorHue(ColorValue cv, float pointerX) {
        float hue = clamp((pointerX - colorHueX) / Math.max(1f, colorHueW), 0f, 1f);
        cv.setHSB(hue, cv.getSaturation(), cv.getBrightness());
        colorHexBuffer = formatColorHex(cv.getValue());
    }

    private void tryApplyLiveHex() {
        if (openColorValue == null) return;
        Color parsed = parseHexColor(colorHexBuffer);
        if (parsed != null) {
            openColorValue.setValue(parsed);
        }
    }

    private void applyHexInput() {
        if (openColorValue == null) return;
        Color parsed = parseHexColor(colorHexBuffer);
        if (parsed != null) {
            openColorValue.setValue(parsed);
            colorHexBuffer = formatColorHex(parsed);
        } else {
            colorHexBuffer = formatColorHex(openColorValue.getValue());
            showToast("颜色格式需为 #RRGGBB", true);
        }
    }

    private void commitTextValueIfEditing() {
        if (focusField == FocusField.TEXT_SETTING && focusedTextValue != null) {
            focusedTextValue.setValue(textEditBuffer);
        } else if (focusField == FocusField.COLOR_HEX && openColorValue != null) {
            Color parsed = parseHexColor(colorHexBuffer);
            if (parsed != null) openColorValue.setValue(parsed);
        }
    }

    private void closePopovers() {
        openModeValue = null;
        openColorValue = null;
        pendingDeleteConfig = null;
        if (focusField == FocusField.COLOR_HEX) {
            focusField = FocusField.NONE;
        }
    }

    private void showToast(String message, boolean error) {
        toastText = (error ? "! " : "✓ ") + message;
        toastError = error;
        toastAt = System.currentTimeMillis();
    }

    private List<Module> getAllModules() {
        if (Client.instance == null || Client.instance.getModuleManager() == null) return List.of();
        return Client.instance.getModuleManager().getModuleMap().values().stream()
                .sorted(Comparator.comparing(Module::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private List<Module> getFilteredModules() {
        String q = search.trim().toLowerCase(Locale.ROOT);
        List<Module> all = getAllModules();
        if (q.isEmpty()) {
            return all.stream()
                    .filter(m -> m.getCategory().name().equals(activeCategory))
                    .toList();
        }
        return all.stream()
                .filter(m -> m.getName().toLowerCase(Locale.ROOT).contains(q))
                .toList();
    }

    private Module getSelectedModule() {
        List<Module> all = getAllModules();
        for (Module m : all) {
            if (m.getCategory().name().equals(activeCategory) && m.getName().equals(selectedModuleName)) {
                return m;
            }
        }
        for (Module m : all) {
            if (m.getCategory().name().equals(activeCategory)) {
                return m;
            }
        }
        return null;
    }

    private static List<Value> getVisibleSettings(Module module) {
        if (module == null) return List.of();
        List<Value> result = new ArrayList<>();
        for (Value v : module.getValues()) {
            if (!v.isVisible()) continue;
            if (v instanceof BoolValue || v instanceof SliderValue || v instanceof ModeValue
                    || v instanceof MultiBoolValue || v instanceof ColorValue
                    || v instanceof TextValue || v instanceof KeyValue) {
                result.add(v);
            }
        }
        return result;
    }

    private static int countVisibleSettings(Module module) {
        int count = 0;
        for (Value v : module.getValues()) {
            if (v.isVisible()) count++;
        }
        return count;
    }

    private List<String> getSortedConfigs() {
        if (Client.instance == null || Client.instance.getConfigManager() == null) return List.of();
        return Client.instance.getConfigManager().getAvailableConfigs().stream()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private String getCurrentConfigName() {
        if (Client.instance == null || Client.instance.getConfigManager() == null) return "";
        Config current = Client.instance.getConfigManager().getCurrentConfig();
        return current == null ? "" : current.getName();
    }

    private String activeCategoryDisplayName() {
        for (Category c : Category.values()) {
            if (c.name().equals(activeCategory)) return c.getName();
        }
        return activeCategory;
    }

    private int currentPing() {
        try {
            if (client == null || client.player == null || client.getNetworkHandler() == null) return -1;
            PlayerListEntry entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
            return entry == null ? -1 : entry.getLatency();
        } catch (Exception ignored) {
            return -1;
        }
    }

    private String readClipboard() {
        try {
            if (client != null && client.keyboard != null) {
                String s = client.keyboard.getClipboard();
                return s == null ? "" : s;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    // ---- Clip, Hit Testing & Animation Primitives ---------------------------------------------

    private boolean hover(float x, float y, float w, float h) {
        if (!recordingOverlay && hasOverlayOpen()) return false;
        return mouseX >= Math.max(x, clipX0) && mouseY >= Math.max(y, clipY0)
                && mouseX < Math.min(x + w, clipX1) && mouseY < Math.min(y + h, clipY1);
    }

    private void hit(float x, float y, float w, float h, Runnable onLeft, Runnable onRight) {
        float x0 = Math.max(x, clipX0);
        float y0 = Math.max(y, clipY0);
        float x1 = Math.min(x + w, clipX1);
        float y1 = Math.min(y + h, clipY1);
        if (x1 > x0 && y1 > y0) {
            HitRegion region = new HitRegion(x0, y0, x1 - x0, y1 - y0, onLeft, onRight);
            if (recordingOverlay) overlayHits.add(region);
            else hits.add(region);
        }
    }

    private void pushClip(float x, float y, float w, float h) {
        long vg = PanelNvg.vg();
        clipStack.push(new float[]{clipX0, clipY0, clipX1, clipY1});
        clipX0 = Math.max(clipX0, x);
        clipY0 = Math.max(clipY0, y);
        clipX1 = Math.min(clipX1, x + w);
        clipY1 = Math.min(clipY1, y + h);
        nvgSave(vg);
        nvgIntersectScissor(vg, x, y, Math.max(0f, w), Math.max(0f, h));
    }

    private void popClip() {
        long vg = PanelNvg.vg();
        nvgRestore(vg);
        if (!clipStack.isEmpty()) {
            float[] prev = clipStack.pop();
            clipX0 = prev[0];
            clipY0 = prev[1];
            clipX1 = prev[2];
            clipY1 = prev[3];
        }
    }

    private float anim(String key, float target, float speed) {
        float[] st = anims.computeIfAbsent(key, k -> new float[]{target, -1f});
        if (st[1] != frameCounter) {
            st[1] = frameCounter;
            st[0] = approach(st[0], target, speed);
        }
        return st[0];
    }

    private float approach(float cur, float target, float speed) {
        float next = cur + (target - cur) * (1f - (float) Math.exp(-speed * dt));
        return Math.abs(next - target) < 0.001f ? target : next;
    }

    // ---- Pure Static Utilities (Unit-Tested) --------------------------------------------------

    public static Icon categoryIcon(Category category) {
        return switch (category) {
            case Combat -> Icon.COMBAT;
            case Exploits -> Icon.EXPLOITS;
            case Move -> Icon.MOVE;
            case Player -> Icon.PLAYER;
            case World -> Icon.WORLD;
            case Render -> Icon.RENDER;
        };
    }

    public static boolean isValidConfigName(String name) {
        return name != null
                && !name.isBlank()
                && name.length() <= MAX_CONFIG_NAME_LEN
                && !name.equals(".")
                && !name.equals("..")
                && name.matches("[\\p{L}\\p{N} _.-]+");
    }

    public static String formatNumber(float value, float step) {
        if (!Float.isFinite(value)) return "0";
        int decimals = stepDecimals(step);
        return new BigDecimal(Float.toString(value))
                .setScale(decimals, RoundingMode.HALF_UP)
                .toPlainString();
    }

    public static float quantizeNumber(float raw, float min, float max, float step) {
        float clamped = clamp(raw, min, max);
        if (step <= 0f || !Float.isFinite(step)) return clamped;
        float snapped = min + Math.round((clamped - min) / step) * step;
        int decimals = stepDecimals(step);
        float rounded = new BigDecimal(Float.toString(snapped))
                .setScale(decimals, RoundingMode.HALF_UP)
                .floatValue();
        return clamp(rounded, min, max);
    }

    private static int stepDecimals(float step) {
        if (!Float.isFinite(step) || step <= 0f) return 0;
        String s = new BigDecimal(Float.toString(step)).stripTrailingZeros().toPlainString();
        int dot = s.indexOf('.');
        return dot < 0 ? 0 : Math.min(3, s.length() - dot - 1);
    }

    public static String formatColorHex(Color color) {
        if (color == null) return "#6874ec";
        return String.format(Locale.ROOT, "#%02x%02x%02x",
                color.getRed(), color.getGreen(), color.getBlue());
    }

    public static Color parseHexColor(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (!trimmed.matches("#[0-9a-fA-F]{6}")) return null;
        return new Color(Integer.parseInt(trimmed.substring(1), 16));
    }

    private static String appendCapped(String current, String add, int maxLen) {
        int room = maxLen - current.length();
        if (room <= 0) return current;
        return add.length() <= room ? current + add : current + add.substring(0, room);
    }

    private static String dropLastCodePoint(String s, boolean wholeWord) {
        if (s == null || s.isEmpty()) return "";
        if (wholeWord) {
            String trimmed = s.stripTrailing();
            int sp = Math.max(trimmed.lastIndexOf(' '), trimmed.lastIndexOf('\n'));
            return sp < 0 ? "" : trimmed.substring(0, sp + 1);
        }
        return s.substring(0, s.offsetByCodePoints(s.length(), -1));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float easeOutCubic(float t) {
        float inv = 1f - clamp(t, 0f, 1f);
        return 1f - inv * inv * inv;
    }
}
