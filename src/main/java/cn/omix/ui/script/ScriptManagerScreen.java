package cn.omix.ui.script;

import cn.omix.Client;
import cn.omix.script.ScriptManager;
import cn.omix.ui.panel.PanelNvg;
import cn.omix.ui.panel.PanelNvg.Icon;
import cn.omix.ui.script.ScriptCodeHighlighter.Token;
import cn.omix.util.opai.layout.HudLayouts;
import cn.omix.util.opai.render.HudBackdrop;
import cn.omix.util.opai.render.NVGRenderer;
import cn.omix.util.opai.render.NanoGui;
import cn.omix.util.script.ScriptCompiler;
import cn.omix.util.script.ScriptFiles;
import cn.omix.util.script.ScriptReference;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import im.webui.WebUiRuntime;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.lwjgl.nanovg.NanoVG.*;

/**
 * Native NanoVG Script Studio replacing the legacy CEF {@code ScriptScreen.svelte}.
 * Connects directly to {@link ScriptManager}, {@link ScriptFiles}, and {@link ScriptReference}
 * with zero browser overhead.
 */
public final class ScriptManagerScreen extends Screen implements NanoGui {
    private static final float W = 1240f;
    private static final float H = 760f;
    private static final float SHELL_RADIUS = 24f;
    private static final float HEADER_H = 56f;
    private static final float SIDEBAR_W = 266f;
    private static final float TOOLBAR_H = 56f;
    private static final float CONSOLE_H = 244f;
    private static final float CODE_FONT_SIZE = 12f;
    private static final float CODE_LINE_H = 19f;
    private static final float GUTTER_W = 48f;
    private static final long POLL_INTERVAL_MS = 550L;
    private static final long TOAST_DURATION_MS = 2800L;

    private static final Map<String, String> PHASE_LABELS = Map.of(
            "queued", "等待编译",
            "dependencies", "收集依赖",
            "source", "解析源码",
            "classpath", "准备类路径缓存（首次较慢）",
            "java", "编译 Java",
            "remap", "映射游戏名称",
            "cache", "复用编译缓存",
            "waiting_client", "等待客户端应用",
            "applying", "应用脚本"
    );

    private enum ConsoleTab {
        LOGS,
        DIAGNOSTICS,
        API
    }

    private enum FocusField {
        NONE,
        SCRIPT_FILTER,
        CREATE_NAME,
        CODE_EDITOR,
        API_QUERY
    }

    private enum ModalKind {
        NONE,
        CONFIRM_DISCARD,
        CONFIRM_DELETE
    }

    private record ScriptEntry(
            String id,
            boolean loaded,
            boolean changed,
            String sourceHash,
            String runningHash,
            long generation,
            String latestJobState
    ) {
    }

    private record LogItem(long sequence, String level, int line, String message) {
    }

    private record ApiEntry(String owner, String signature) {
    }

    private record HitRegion(float x, float y, float w, float h, Runnable onLeft, Runnable onRight) {
        boolean contains(float px, float py) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }
    }

    private static boolean darkModePref = true;

    // Viewport mapping
    private float panelGuiX, panelGuiY, panelGuiW, panelGuiH, uiScale = 1f;

    // Lifecycle & animation
    private float openProgress = 0f;
    private boolean closing = false;
    private boolean detached = true;
    private long lastFrameNs = 0L;
    private float dt = 1f / 60f;
    private int frameCounter = 0;
    private long lastPollMs = 0L;
    private final Map<String, float[]> anims = new HashMap<>();

    // Data state
    private List<ScriptEntry> scripts = List.of();
    private List<String> templates = List.of("Sprint");
    private String directoryPath = "";
    private String selectedId = "";
    private String diskHash = "";
    private String savedSource = "";

    // Multi-line code editor model
    private final List<String> editorLines = new ArrayList<>(List.of(""));
    private List<List<Token>> highlightedLines = List.of(List.of());
    private int caretLine = 0;
    private int caretCol = 0;
    private boolean allSelected = false;
    private float editorScrollY = 0f, editorTargetScrollY = 0f, editorMaxScrollY = 0f;
    private float editorScrollX = 0f, editorTargetScrollX = 0f, editorMaxScrollX = 0f;
    private float editorViewX0, editorViewY0, editorViewX1, editorViewY1;

    // Sidebar & creation state
    private String scriptFilter = "";
    private String createIdInput = "";
    private String selectedTemplate = "Sprint";
    private boolean templateMenuOpen = false;
    private float templateAnchorX, templateAnchorY, templateAnchorW, templateAnchorH;
    private float listScroll = 0f, listTargetScroll = 0f, listMaxScroll = 0f;
    private float listX0, listY0, listX1, listY1;

    // Console state
    private ConsoleTab consoleTab = ConsoleTab.LOGS;
    private ScriptManager.Job activeJob = null;
    private final List<LogItem> logs = new ArrayList<>();
    private long logCursor = 0L;
    private String apiQuery = "";
    private List<ApiEntry> apiResults = List.of();
    private float consoleScroll = 0f, consoleTargetScroll = 0f, consoleMaxScroll = 0f;
    private float consoleX0, consoleY0, consoleX1, consoleY1;

    // Focus, modal & toast
    private FocusField focusField = FocusField.NONE;
    private boolean focusAcquiredThisClick = false;
    private long lastTypedAt = System.currentTimeMillis();
    private ModalKind modalKind = ModalKind.NONE;
    private String pendingSwitchScriptId = null;

    private String toastText = "";
    private boolean toastError = false;
    private long toastAt = 0L;

    // Per-frame pointer, clip stack, hit regions
    private float mouseX = -1000f, mouseY = -1000f;
    private final List<HitRegion> hits = new ArrayList<>();
    private final List<HitRegion> overlayHits = new ArrayList<>();
    private boolean recordingOverlay = false;
    private final Deque<float[]> clipStack = new ArrayDeque<>();
    private float clipX0 = 0f, clipY0 = 0f, clipX1 = W, clipY1 = H;

    public ScriptManagerScreen() {
        super(Text.literal("Omix Script Studio"));
    }

    private ScriptStudioTheme theme() {
        return ScriptStudioTheme.of(darkModePref);
    }

    private ScriptManager manager() {
        return Client.instance != null ? Client.instance.getScriptManager() : null;
    }

    private boolean isDirty() {
        return !selectedId.isEmpty() && !currentSource().equals(savedSource);
    }

    private String currentSource() {
        return String.join("\n", editorLines);
    }

    private ScriptEntry currentEntry() {
        for (ScriptEntry entry : scripts) {
            if (entry.id().equals(selectedId)) return entry;
        }
        return null;
    }

    @Override
    protected void init() {
        super.init();
        if (detached) {
            openProgress = 0f;
            closing = false;
            detached = false;
            lastFrameNs = 0L;
            templateMenuOpen = false;
            modalKind = ModalKind.NONE;
            loadTemplates();
            refreshStatus();
            if (selectedId.isEmpty() && !scripts.isEmpty()) {
                loadScriptIntoEditor(scripts.getFirst().id());
            } else if (!selectedId.isEmpty()) {
                pollLogs();
            }
            if (apiResults.isEmpty()) {
                runApiSearch("");
            }
        }
        updateViewportLayout();
    }

    @Override
    public void removed() {
        super.removed();
        detached = true;
        templateMenuOpen = false;
        modalKind = ModalKind.NONE;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void close() {
        if (!closing) {
            templateMenuOpen = false;
            modalKind = ModalKind.NONE;
            closing = true;
        }
    }

    // ---- Viewport & Backdrop ------------------------------------------------------------------

    private void updateViewportLayout() {
        if (client == null || client.getWindow() == null) return;
        float guiW = Math.max(1, client.getWindow().getScaledWidth());
        float guiH = Math.max(1, client.getWindow().getScaledHeight());

        float padX = Math.max(12f, Math.min(56f, guiW * 0.035f));
        float padY = Math.max(12f, Math.min(46f, guiH * 0.04f));
        float availW = Math.max(260f, guiW - padX * 2f);
        float availH = Math.max(200f, guiH - padY * 2f);

        uiScale = Math.max(0.35f, Math.min(1.2f, Math.min(availW / W, availH / H)));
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
        context.fill(0, 0, width, height, 0x00000000);
    }

    @Override
    public void render(DrawContext context, int guiMouseX, int guiMouseY, float delta) {
        updateViewportLayout();
        this.mouseX = toLogicalX(guiMouseX);
        this.mouseY = toLogicalY(guiMouseY);

        float alpha = easeOutCubic(openProgress);
        float zoom = closing ? (0.975f + 0.025f * alpha) : (0.965f + 0.035f * alpha);
        float offsetY = (1f - alpha) * (closing ? 18f : 24f) * uiScale;
        float bw = panelGuiW * zoom;
        float bh = panelGuiH * zoom;
        float bx = panelGuiX + (panelGuiW - bw) * 0.5f;
        float by = panelGuiY + (panelGuiH - bh) * 0.5f + offsetY;
        if (alpha > 0.02f && client != null && client.world != null) {
            HudBackdrop.widget(new HudLayouts.Box(bx, by, bw, bh),
                    SHELL_RADIUS * uiScale * zoom, alpha, HudBackdrop.Blur.MENU);
        }
    }

    // ---- Main NanoVG Frame --------------------------------------------------------------------

    @Override
    public void renderNano() {
        if (client == null || !NVGRenderer.isAvailable()) return;
        long nowNs = System.nanoTime();
        dt = lastFrameNs == 0L ? (1f / 60f) : Math.min(0.1f, (nowNs - lastFrameNs) / 1.0e9f);
        lastFrameNs = nowNs;
        frameCounter++;

        openProgress = approach(openProgress, closing ? 0f : 1f, closing ? 20f : 15f);
        if (closing && openProgress < 0.015f) {
            detached = true;
            client.setScreen(null);
            return;
        }

        long nowMs = System.currentTimeMillis();
        if (nowMs - lastPollMs >= POLL_INTERVAL_MS) {
            lastPollMs = nowMs;
            refreshStatus();
            pollLogs();
        }

        float alpha = easeOutCubic(openProgress);
        updateViewportLayout();

        hits.clear();
        overlayHits.clear();
        clipStack.clear();
        clipX0 = 0f;
        clipY0 = 0f;
        clipX1 = W;
        clipY1 = H;

        listScroll = approach(listScroll, listTargetScroll, 18f);
        editorScrollY = approach(editorScrollY, editorTargetScrollY, 22f);
        editorScrollX = approach(editorScrollX, editorTargetScrollX, 22f);
        consoleScroll = approach(consoleScroll, consoleTargetScroll, 18f);

        long vg = PanelNvg.vg();
        int guiW = client.getWindow().getScaledWidth();
        int guiH = client.getWindow().getScaledHeight();

        PanelNvg.rect(0, 0, guiW, guiH, PanelNvg.fade(theme().backdropDim, alpha));

        nvgSave(vg);
        nvgGlobalAlpha(vg, alpha);
        float zoom = closing ? (0.975f + 0.025f * alpha) : (0.965f + 0.035f * alpha);
        float slideY = (1f - alpha) * (closing ? 18f : 24f) * uiScale;
        float cx = panelGuiX + panelGuiW * 0.5f;
        float cy = panelGuiY + panelGuiH * 0.5f + slideY;
        nvgTranslate(vg, cx, cy);
        nvgScale(vg, uiScale * zoom, uiScale * zoom);
        nvgTranslate(vg, -W * 0.5f, -H * 0.5f);

        drawShell();

        nvgRestore(vg);
    }

    private void drawShell() {
        ScriptStudioTheme t = theme();

        PanelNvg.dropShadow(0, 0, W, H, SHELL_RADIUS, 44f, 14f, t.shadow);
        PanelNvg.roundedRect(0, 0, W, H, SHELL_RADIUS, t.shell);

        pushClip(0, 0, W, H);

        drawHeader(0, 0, W, HEADER_H);
        drawSidebar(0, HEADER_H, SIDEBAR_W, H - HEADER_H);
        drawMainWorkspace(SIDEBAR_W, HEADER_H, W - SIDEBAR_W, H - HEADER_H);

        recordingOverlay = true;
        if (templateMenuOpen) {
            drawTemplateMenuOverlay();
        }
        if (modalKind != ModalKind.NONE) {
            drawModalOverlay();
        }
        recordingOverlay = false;

        drawToast();

        popClip();

        PanelNvg.topInnerHighlight(0, 0, W, SHELL_RADIUS, t.shellInnerTop);
        PanelNvg.strokeRoundedRect(0, 0, W, H, SHELL_RADIUS, 1f, t.shellBorder);
    }

    // ---- 1. Top Studio Header -----------------------------------------------------------------

    private void drawHeader(float x, float y, float w, float h) {
        ScriptStudioTheme t = theme();
        PanelNvg.roundedRectVarying(x, y, w, h, SHELL_RADIUS, SHELL_RADIUS, 0f, 0f, t.sidebar);
        PanelNvg.rect(x, y + h - 1f, w, 1f, t.line);

        float cy = y + h * 0.5f;
        float lx = x + 18f;

        // Brand emblem
        PanelNvg.roundedRect(lx, cy - 16f, 32f, 32f, 10f, ScriptStudioTheme.accentAlpha(0.16f));
        PanelNvg.strokeRoundedRect(lx, cy - 16f, 32f, 32f, 10f, 1f, ScriptStudioTheme.accentAlpha(0.32f));
        PanelNvg.drawBrandLogo(lx + 5f, cy - 11f, 22f, 1f);
        lx += 42f;

        PanelNvg.textTracked(PanelNvg.bold(), "OMIX", lx, cy, 12f, 2.0f, ScriptStudioTheme.ACCENT);
        lx += PanelNvg.textWidth(PanelNvg.bold(), "OMIX", 12f) + 14f;

        PanelNvg.text(PanelNvg.bold(), "Script Studio", lx, cy, 14.5f, t.text);
        lx += PanelNvg.textWidth(PanelNvg.bold(), "Script Studio", 14.5f) + 12f;

        // JAVA 21 pill
        drawPill(lx, cy - 10f, "JAVA 21", 9.5f, t.muted, t.soft, t.line);
        lx += PanelNvg.textWidth(PanelNvg.bold(), "JAVA 21", 9.5f) + 22f;

        // Live running summary pill
        long liveCount = scripts.stream().filter(ScriptEntry::loaded).count();
        String summary = liveCount + " 运行中 · " + scripts.size() + " 脚本";
        int sumColor = liveCount > 0 ? ScriptStudioTheme.LIVE_GREEN : t.muted;
        int sumBg = liveCount > 0 ? ScriptStudioTheme.colorAlpha(ScriptStudioTheme.LIVE_GREEN, 0.12f) : t.soft;
        int sumBorder = liveCount > 0 ? ScriptStudioTheme.colorAlpha(ScriptStudioTheme.LIVE_GREEN, 0.28f) : t.line;
        drawPill(lx, cy - 10f, summary, 9.5f, sumColor, sumBg, sumBorder);

        // Right controls: Open Folder, Docs, AI Agent, Theme Toggle, Close Dot
        float rx = x + w - 18f;

        // Close traffic dot
        float redCx = rx - 6f;
        boolean redHov = hover(redCx - 8f, cy - 8f, 16f, 16f);
        PanelNvg.circle(redCx, cy, 6f * anim("hdr:close", redHov ? 1.15f : 1f, 22f), ScriptStudioTheme.TRAFFIC_RED);
        hit(redCx - 9f, cy - 9f, 18f, 18f, this::close, null);
        rx = redCx - 20f;

        // Theme toggle (30x30)
        float thX = rx - 30f;
        boolean thHov = hover(thX, cy - 15f, 30f, 30f);
        if (thHov) PanelNvg.roundedRect(thX, cy - 15f, 30f, 30f, 9f, ScriptStudioTheme.accentAlpha(0.12f));
        PanelNvg.drawIcon(t.dark ? Icon.MOON : Icon.SUN, thX + 15f, cy, 16f, thHov ? ScriptStudioTheme.ACCENT : t.muted);
        hit(thX, cy - 15f, 30f, 30f, () -> darkModePref = !darkModePref, null);
        rx = thX - 10f;

        // AI Agent button
        rx -= drawHeaderButton(rx, cy, "AI Agent", true, () -> {
            var hub = Client.instance != null ? Client.instance.getAgentHub() : null;
            if (hub != null) hub.openActiveFrontend();
            else showToast("AI Agent 尚未初始化", true);
        }) + 8f;

        // Script Docs (external browser)
        rx -= drawHeaderButton(rx, cy, "脚本文档", false, this::openDocsInBrowser) + 8f;

        // Open Directory
        drawHeaderButton(rx, cy, "打开目录", false, this::openScriptsFolder);
    }

    private float drawHeaderButton(float rightEdge, float cy, String label, boolean accent, Runnable onClick) {
        ScriptStudioTheme t = theme();
        float bw = PanelNvg.textWidth(PanelNvg.medium(), label, 11f) + 22f;
        float bh = 28f;
        float bx = rightEdge - bw;
        float by = cy - bh * 0.5f;
        boolean hov = hover(bx, by, bw, bh);

        int bg = accent
                ? ScriptStudioTheme.accentAlpha(hov ? 0.22f : 0.14f)
                : (hov ? t.surfaceHover : t.soft);
        int border = accent
                ? ScriptStudioTheme.accentAlpha(0.36f)
                : (hov ? t.lineStrong : t.line);
        int fg = accent ? ScriptStudioTheme.ACCENT : (hov ? t.text : t.muted);

        PanelNvg.roundedRect(bx, by, bw, bh, 8f, bg);
        PanelNvg.strokeRoundedRect(bx, by, bw, bh, 8f, 1f, border);
        PanelNvg.textCentered(PanelNvg.medium(), label, bx + bw * 0.5f, cy, 11f, fg);
        hit(bx, by, bw, bh, onClick, null);
        return bw;
    }

    // ---- 2. Left Sidebar (Script List + Template Creator) -------------------------------------

    private void drawSidebar(float x, float y, float w, float h) {
        ScriptStudioTheme t = theme();
        PanelNvg.roundedRectVarying(x, y, w, h, 0f, 0f, 0f, SHELL_RADIUS, t.sidebar);
        PanelNvg.rect(x + w - 1f, y, 1f, h, t.line);

        float pad = 12f;
        float innerX = x + pad;
        float innerW = w - pad * 2f;

        // Filter search input
        float sbY = y + 12f;
        float sbH = 34f;
        boolean sbFocused = focusField == FocusField.SCRIPT_FILTER;
        PanelNvg.roundedRect(innerX, sbY, innerW, sbH, 9f, t.soft);
        PanelNvg.strokeRoundedRect(innerX, sbY, innerW, sbH, 9f, 1f,
                sbFocused ? ScriptStudioTheme.accentAlpha(0.55f) : t.line);
        PanelNvg.drawIcon(Icon.SEARCH, innerX + 15f, sbY + sbH * 0.5f, 13.5f, t.muted);
        float clearReserve = scriptFilter.isEmpty() ? 10f : 24f;
        drawSingleLineInput(innerX + 29f, sbY, innerW - 29f - clearReserve, sbH,
                scriptFilter, "搜索脚本…", 11f, sbFocused);
        hit(innerX, sbY, innerW - (scriptFilter.isEmpty() ? 0f : 22f), sbH, () -> {
            focusAcquiredThisClick = true;
            templateMenuOpen = false;
            focusField = FocusField.SCRIPT_FILTER;
            lastTypedAt = System.currentTimeMillis();
        }, null);
        if (!scriptFilter.isEmpty()) {
            float clX = innerX + innerW - 22f;
            PanelNvg.textCentered(PanelNvg.medium(), "×", clX + 9f, sbY + sbH * 0.5f, 15f, t.muted);
            hit(clX, sbY + 4f, 18f, sbH - 8f, () -> scriptFilter = "", null);
        }

        // Bottom Create-from-Template card (height 152 + footer 22)
        float createH = 152f;
        float footerH = 22f;
        float createY = y + h - footerH - createH - 10f;

        // Script list viewport
        float listY = sbY + sbH + 10f;
        float listH = Math.max(60f, createY - listY - 10f);
        listX0 = x;
        listY0 = listY;
        listX1 = x + w;
        listY1 = listY + listH;

        List<ScriptEntry> filtered = getFilteredScripts();
        pushClip(x + 1f, listY, w - 2f, listH);

        if (filtered.isEmpty()) {
            listMaxScroll = 0f;
            listScroll = listTargetScroll = 0f;
            String msg = scripts.isEmpty() ? "从下方模板创建第一个脚本" : "没有匹配的脚本";
            PanelNvg.textCentered(PanelNvg.regular(), msg, x + w * 0.5f, listY + 42f, 11f, t.muted);
            if (scripts.isEmpty()) {
                PanelNvg.textCentered(PanelNvg.regular(), "保存后点击加载即可热生效", x + w * 0.5f, listY + 60f, 10f, t.faint);
            }
        } else {
            float itemH = 48f;
            float curY = listY + 2f - listScroll;
            float startY = curY;

            for (ScriptEntry item : filtered) {
                boolean active = item.id().equals(selectedId);
                boolean hov = hover(innerX, curY, innerW, itemH);
                int bg = active ? ScriptStudioTheme.accentAlpha(0.15f)
                        : (hov ? ScriptStudioTheme.accentAlpha(0.08f) : 0);
                if (PanelNvg.alpha(bg) > 0) {
                    PanelNvg.roundedRect(innerX, curY, innerW, itemH, 10f, bg);
                }
                if (active) {
                    PanelNvg.roundedRect(innerX, curY + 10f, 3f, itemH - 20f, 1.5f, ScriptStudioTheme.ACCENT);
                }

                // Live status dot
                float dotCx = innerX + 15f;
                float dotCy = curY + 18f;
                if (item.loaded()) {
                    PanelNvg.circle(dotCx, dotCy, 6f, ScriptStudioTheme.colorAlpha(ScriptStudioTheme.LIVE_GREEN, 0.18f));
                    PanelNvg.circle(dotCx, dotCy, 3.2f, ScriptStudioTheme.LIVE_GREEN);
                } else {
                    PanelNvg.circle(dotCx, dotCy, 3f, t.faint);
                }

                // Status tag on right
                float tagReserve = 12f;
                if (item.changed()) {
                    String tag = "待应用";
                    float tw = PanelNvg.textWidth(PanelNvg.bold(), tag, 8.8f) + 10f;
                    float tx = innerX + innerW - 8f - tw;
                    PanelNvg.roundedRect(tx, curY + 10f, tw, 17f, 5f, ScriptStudioTheme.colorAlpha(ScriptStudioTheme.WARN_AMBER, 0.16f));
                    PanelNvg.textCentered(PanelNvg.bold(), tag, tx + tw * 0.5f, curY + 18.5f, 8.8f, ScriptStudioTheme.WARN_AMBER);
                    tagReserve = tw + 14f;
                } else if (item.loaded()) {
                    String tag = "LIVE";
                    float tw = 34f;
                    float tx = innerX + innerW - 8f - tw;
                    PanelNvg.roundedRect(tx, curY + 10f, tw, 17f, 5f, ScriptStudioTheme.colorAlpha(ScriptStudioTheme.LIVE_GREEN, 0.14f));
                    PanelNvg.textCentered(PanelNvg.bold(), tag, tx + tw * 0.5f, curY + 18.5f, 8.2f, ScriptStudioTheme.LIVE_GREEN);
                    tagReserve = tw + 14f;
                }

                float nameMaxW = innerW - 26f - tagReserve;
                String title = PanelNvg.ellipsize(PanelNvg.medium(), item.id() + ".java", 12f, nameMaxW);
                PanelNvg.text(active ? PanelNvg.bold() : PanelNvg.medium(), title, innerX + 26f, curY + 18f, 12f,
                        active ? t.text : PanelNvg.mix(t.text, t.muted, 0.18f));

                String sub = item.loaded()
                        ? "代次 #" + (item.generation() % 10000)
                        : (item.sourceHash().isEmpty() ? "仅运行态" : "未加载");
                PanelNvg.text(PanelNvg.regular(), sub, innerX + 26f, curY + 34f, 9.2f, t.muted);

                hit(innerX, curY, innerW, itemH, () -> requestSelectScript(item.id()), null);
                curY += itemH + 4f;
            }

            float contentH = (curY - startY) + 8f;
            listMaxScroll = Math.max(0f, contentH - listH);
            listTargetScroll = clamp(listTargetScroll, 0f, listMaxScroll);
            if (listScroll > listMaxScroll) listScroll = listMaxScroll;
            drawScrollbar(x + w - 6f, listY + 4f, 3f, listH - 8f, listScroll, listMaxScroll, listH, contentH);
        }
        popClip();

        // Create from template card
        PanelNvg.roundedRect(innerX, createY, innerW, createH, 12f, t.surface);
        PanelNvg.strokeRoundedRect(innerX, createY, innerW, createH, 12f, 1f, t.line);

        float cx = innerX + 10f;
        float cw = innerW - 20f;
        PanelNvg.text(PanelNvg.bold(), "新建脚本", cx, createY + 18f, 11.5f, t.text);

        // Name field
        float nameY = createY + 30f;
        float fieldH = 30f;
        boolean nameFocused = focusField == FocusField.CREATE_NAME;
        PanelNvg.roundedRect(cx, nameY, cw, fieldH, 8f, t.soft);
        PanelNvg.strokeRoundedRect(cx, nameY, cw, fieldH, 8f, 1f,
                nameFocused ? ScriptStudioTheme.accentAlpha(0.55f) : t.line);
        drawSingleLineInput(cx + 9f, nameY, cw - 18f, fieldH, createIdInput, "MyScript", 11f, nameFocused);
        hit(cx, nameY, cw, fieldH, () -> {
            focusAcquiredThisClick = true;
            templateMenuOpen = false;
            focusField = FocusField.CREATE_NAME;
            lastTypedAt = System.currentTimeMillis();
        }, null);

        // Template dropdown trigger
        float tplY = nameY + fieldH + 8f;
        templateAnchorX = cx;
        templateAnchorY = tplY;
        templateAnchorW = cw;
        templateAnchorH = fieldH;
        PanelNvg.roundedRect(cx, tplY, cw, fieldH, 8f, t.soft);
        PanelNvg.strokeRoundedRect(cx, tplY, cw, fieldH, 8f, 1f,
                templateMenuOpen ? ScriptStudioTheme.accentAlpha(0.55f) : t.line);
        PanelNvg.text(PanelNvg.regular(), "模板: " + selectedTemplate, cx + 9f, tplY + fieldH * 0.5f, 10.5f, t.text);
        PanelNvg.drawIcon(Icon.CHEVRON_DOWN, cx + cw - 13f, tplY + fieldH * 0.5f, 14f,
                templateMenuOpen ? ScriptStudioTheme.ACCENT : t.muted, 1.7f, templateMenuOpen ? (float) Math.PI : 0f);
        hit(cx, tplY, cw, fieldH, () -> templateMenuOpen = !templateMenuOpen, null);

        // Create button
        float btnY = tplY + fieldH + 10f;
        float btnH = 32f;
        boolean canCreate = !createIdInput.trim().isEmpty();
        boolean btnHov = canCreate && hover(cx, btnY, cw, btnH);
        PanelNvg.roundedRect(cx, btnY, cw, btnH, 9f,
                canCreate ? (btnHov ? ScriptStudioTheme.ACCENT_HOVER : ScriptStudioTheme.ACCENT)
                        : ScriptStudioTheme.accentAlpha(0.38f));
        PanelNvg.textCentered(PanelNvg.bold(), "+ 从模板创建", cx + cw * 0.5f, btnY + btnH * 0.5f, 11f,
                canCreate ? 0xFFFFFFFF : 0xAAFFFFFF);
        if (canCreate) {
            hit(cx, btnY, cw, btnH, this::createFromTemplate, null);
        }

        // Directory footer
        String dirLabel = PanelNvg.ellipsize(PanelNvg.regular(), directoryPath, 9.2f, innerW);
        PanelNvg.text(PanelNvg.regular(), dirLabel, innerX + 2f, y + h - 13f, 9.2f, t.faint);
    }

    // ---- 3. Right Main Studio Workspace (Toolbar + Code Editor + Console Dock) ----------------

    private void drawMainWorkspace(float x, float y, float w, float h) {
        drawToolbar(x, y, w, TOOLBAR_H);

        float editorY = y + TOOLBAR_H;
        float editorH = Math.max(160f, h - TOOLBAR_H - CONSOLE_H);
        drawCodeEditor(x, editorY, w, editorH);

        float consoleY = editorY + editorH;
        drawConsoleDock(x, consoleY, w, H - consoleY);
    }

    private void drawToolbar(float x, float y, float w, float h) {
        ScriptStudioTheme t = theme();
        PanelNvg.rect(x, y, w, h, t.surface);
        PanelNvg.rect(x, y + h - 1f, w, 1f, t.line);

        ScriptEntry entry = currentEntry();
        boolean hasSelection = !selectedId.isEmpty();
        boolean dirty = isDirty();
        boolean loaded = entry != null && entry.loaded();

        // Left: file title + dirty badge + version subtitle
        float lx = x + 18f;
        String title = hasSelection ? selectedId + ".java" : "选择或创建一个脚本";
        PanelNvg.text(PanelNvg.bold(), title, lx, y + 20f, 14f, t.text);
        if (dirty) {
            float tx = lx + PanelNvg.textWidth(PanelNvg.bold(), title, 14f) + 10f;
            drawPill(tx, y + 11f, "未保存", 9f, ScriptStudioTheme.WARN_AMBER,
                    ScriptStudioTheme.colorAlpha(ScriptStudioTheme.WARN_AMBER, 0.16f),
                    ScriptStudioTheme.colorAlpha(ScriptStudioTheme.WARN_AMBER, 0.32f));
        }

        String meta;
        if (!hasSelection) {
            meta = "支持热编译、热重载与事务回滚 · 保存不会自动重载";
        } else {
            String runPart = loaded
                    ? "运行代次 #" + entry.generation() + " (" + shortHash(entry.runningHash()) + ")"
                    : "尚未加载";
            String diskPart = diskHash.isEmpty() ? "" : "  ·  磁盘 " + shortHash(diskHash);
            meta = runPart + diskPart + "  ·  保存不会自动重载";
        }
        PanelNvg.text(PanelNvg.regular(), meta, lx, y + 39f, 10f, t.muted);

        // Right action buttons: Save, Check, Load/Reload, Unload, Delete
        float rx = x + w - 16f;
        float cy = y + h * 0.5f;

        // Delete button (danger)
        boolean canDelete = hasSelection && !diskHash.isEmpty();
        rx -= drawActionButton(rx, cy, "删除", canDelete, false, true,
                () -> modalKind = ModalKind.CONFIRM_DELETE) + 7f;

        // Unload button
        rx -= drawActionButton(rx, cy, "卸载", loaded, false, false, this::unloadSelected) + 7f;

        // Load / Reload primary CTA
        String loadLabel = loaded ? "重载" : "加载";
        rx -= drawActionButton(rx, cy, loadLabel, hasSelection, true, false,
                () -> runCompileAction(loaded ? "reload" : "load")) + 7f;

        // Check button
        rx -= drawActionButton(rx, cy, "编译检查", hasSelection, false, false,
                () -> runCompileAction("check")) + 7f;

        // Save button
        drawActionButton(rx, cy, dirty ? "保存 *" : "保存", hasSelection, false, false, this::saveCurrent);
    }

    private float drawActionButton(float rightEdge, float cy, String label, boolean enabled,
                                   boolean primary, boolean danger, Runnable onClick) {
        ScriptStudioTheme t = theme();
        float bw = PanelNvg.textWidth(PanelNvg.bold(), label, 11f) + 22f;
        float bh = 30f;
        float bx = rightEdge - bw;
        float by = cy - bh * 0.5f;
        boolean hov = enabled && hover(bx, by, bw, bh);

        int bg;
        int border;
        int fg;
        if (!enabled) {
            bg = PanelNvg.fade(t.soft, 0.5f);
            border = PanelNvg.fade(t.line, 0.5f);
            fg = PanelNvg.fade(t.muted, 0.45f);
        } else if (primary) {
            bg = hov ? ScriptStudioTheme.ACCENT_HOVER : ScriptStudioTheme.ACCENT;
            border = ScriptStudioTheme.accentAlpha(0.75f);
            fg = 0xFFFFFFFF;
        } else if (danger) {
            bg = hov ? ScriptStudioTheme.colorAlpha(ScriptStudioTheme.ERROR_RED, 0.18f) : t.soft;
            border = hov ? ScriptStudioTheme.colorAlpha(ScriptStudioTheme.ERROR_RED, 0.45f) : t.line;
            fg = hov ? ScriptStudioTheme.ERROR_RED : t.muted;
        } else {
            bg = hov ? t.surfaceHover : t.soft;
            border = hov ? t.lineStrong : t.line;
            fg = hov ? t.text : t.muted;
        }

        PanelNvg.roundedRect(bx, by, bw, bh, 8f, bg);
        PanelNvg.strokeRoundedRect(bx, by, bw, bh, 8f, 1f, border);
        PanelNvg.textCentered(PanelNvg.bold(), label, bx + bw * 0.5f, cy, 11f, fg);
        if (enabled) {
            hit(bx, by, bw, bh, onClick, null);
        }
        return bw;
    }

    // ---- 4. Native Multi-line Java Code Editor ------------------------------------------------

    private void drawCodeEditor(float x, float y, float w, float h) {
        ScriptStudioTheme t = theme();
        PanelNvg.rect(x, y, w, h, t.editorBg);
        PanelNvg.rect(x, y + h - 1f, w, 1f, t.line);

        editorViewX0 = x;
        editorViewY0 = y;
        editorViewX1 = x + w;
        editorViewY1 = y + h;

        if (selectedId.isEmpty()) {
            PanelNvg.drawIcon(Icon.EXPLOITS, x + w * 0.5f, y + h * 0.5f - 24f, 36f, t.faint);
            PanelNvg.textCentered(PanelNvg.bold(), "Omix Java 21 Script Studio", x + w * 0.5f, y + h * 0.5f + 10f, 14.5f, t.text);
            PanelNvg.textCentered(PanelNvg.regular(), "在左侧选择已有脚本，或基于模板新建脚本开始编写", x + w * 0.5f, y + h * 0.5f + 30f, 11f, t.muted);
            return;
        }

        // Map diagnostics per line (1-based)
        Map<Integer, String> lineSeverity = new HashMap<>();
        if (activeJob != null && activeJob.script.equals(selectedId) && activeJob.diagnostics != null) {
            for (ScriptCompiler.Problem p : activeJob.diagnostics) {
                if (p.line() > 0) {
                    String prev = lineSeverity.get(p.line());
                    if (!"ERROR".equals(prev)) {
                        lineSeverity.put(p.line(), p.severity());
                    }
                }
            }
        }

        // Gutter background
        PanelNvg.rect(x, y, GUTTER_W, h - 1f, t.gutterBg);
        PanelNvg.rect(x + GUTTER_W - 1f, y, 1f, h - 1f, t.line);

        float codeAreaX = x + GUTTER_W + 12f;
        float codeAreaW = Math.max(80f, w - GUTTER_W - 22f);
        float topPad = 10f;

        float contentH = editorLines.size() * CODE_LINE_H + topPad * 2f + 24f;
        editorMaxScrollY = Math.max(0f, contentH - h);
        editorTargetScrollY = clamp(editorTargetScrollY, 0f, editorMaxScrollY);
        if (editorScrollY > editorMaxScrollY) editorScrollY = editorMaxScrollY;

        // Click anywhere in code area to focus & place caret
        hit(x, y, w, h, () -> {
            focusAcquiredThisClick = true;
            templateMenuOpen = false;
            focusField = FocusField.CODE_EDITOR;
            allSelected = false;
            lastTypedAt = System.currentTimeMillis();
            placeCaretAtPointer(mouseX, mouseY, codeAreaX, y + topPad);
        }, null);

        pushClip(x, y, w, h - 1f);

        int firstVisible = Math.max(0, (int) ((editorScrollY - topPad) / CODE_LINE_H) - 1);
        int lastVisible = Math.min(editorLines.size() - 1, (int) ((editorScrollY + h) / CODE_LINE_H) + 1);
        float maxLineW = 0f;

        // Pass 1: Line backgrounds, gutter numbers, diagnostic markers
        for (int idx = firstVisible; idx <= lastVisible; idx++) {
            float ly = y + topPad + idx * CODE_LINE_H - editorScrollY;
            float cy = ly + CODE_LINE_H * 0.5f;
            boolean isCaretLine = idx == caretLine && focusField == FocusField.CODE_EDITOR;
            String sev = lineSeverity.get(idx + 1);

            if (allSelected) {
                PanelNvg.rect(x + GUTTER_W, ly, w - GUTTER_W, CODE_LINE_H, t.selectionBg);
            } else if ("ERROR".equals(sev)) {
                PanelNvg.rect(x + GUTTER_W, ly, w - GUTTER_W, CODE_LINE_H, ScriptStudioTheme.colorAlpha(ScriptStudioTheme.ERROR_RED, 0.10f));
            } else if (isCaretLine) {
                PanelNvg.rect(x + GUTTER_W, ly, w - GUTTER_W, CODE_LINE_H, t.activeLineBg);
            }

            if (sev != null) {
                int dotColor = "ERROR".equals(sev) ? ScriptStudioTheme.ERROR_RED : ScriptStudioTheme.WARN_AMBER;
                PanelNvg.circle(x + 9f, cy, 3f, dotColor);
            }
            PanelNvg.textRight(PanelNvg.regular(), String.valueOf(idx + 1), x + GUTTER_W - 9f, cy, 10.5f,
                    isCaretLine ? t.text : t.faint);
        }

        // Pass 2: Syntax-highlighted text clipped to code area
        pushClip(x + GUTTER_W, y, w - GUTTER_W, h - 1f);
        for (int idx = firstVisible; idx <= lastVisible; idx++) {
            float ly = y + topPad + idx * CODE_LINE_H - editorScrollY;
            float cy = ly + CODE_LINE_H * 0.5f;
            float tx = codeAreaX - editorScrollX;
            List<Token> tokens = idx < highlightedLines.size() ? highlightedLines.get(idx) : List.of();
            for (Token tok : tokens) {
                int color = ScriptCodeHighlighter.colorFor(tok.kind(), t);
                PanelNvg.text(PanelNvg.regular(), tok.text(), tx, cy, CODE_FONT_SIZE, color);
                tx += PanelNvg.textWidth(PanelNvg.regular(), tok.text(), CODE_FONT_SIZE);
            }
            maxLineW = Math.max(maxLineW, (tx + editorScrollX) - codeAreaX);

            // Blinking caret
            if (idx == caretLine && focusField == FocusField.CODE_EDITOR) {
                long blink = (System.currentTimeMillis() - lastTypedAt) % 1000L;
                if (blink < 560L) {
                    String line = editorLines.get(idx);
                    int col = Math.min(caretCol, line.length());
                    float cx = codeAreaX - editorScrollX + PanelNvg.textWidth(PanelNvg.regular(), line.substring(0, col), CODE_FONT_SIZE);
                    PanelNvg.rect(cx, ly + 2f, 1.5f, CODE_LINE_H - 4f, ScriptStudioTheme.ACCENT);
                }
            }
        }
        popClip();

        editorMaxScrollX = Math.max(0f, maxLineW - codeAreaW + 48f);
        editorTargetScrollX = clamp(editorTargetScrollX, 0f, editorMaxScrollX);
        if (editorScrollX > editorMaxScrollX) editorScrollX = editorMaxScrollX;

        drawScrollbar(x + w - 7f, y + 6f, 3.5f, h - 14f, editorScrollY, editorMaxScrollY, h, contentH);
        popClip();
    }

    // ---- 5. Bottom Console Dock (Logs / Diagnostics / API) ------------------------------------

    private void drawConsoleDock(float x, float y, float w, float h) {
        ScriptStudioTheme t = theme();
        PanelNvg.roundedRectVarying(x, y, w, h, 0f, 0f, SHELL_RADIUS, 0f, t.surface);

        // Tab strip (36px)
        float tabH = 36f;
        PanelNvg.rect(x, y + tabH - 1f, w, 1f, t.line);

        float tx = x + 14f;
        tx += drawConsoleTab(tx, y, tabH, "运行日志", logs.isEmpty() ? "" : String.valueOf(logs.size()),
                consoleTab == ConsoleTab.LOGS, () -> switchConsoleTab(ConsoleTab.LOGS)) + 6f;

        String diagBadge = activeJob != null ? jobStateLabel(activeJob.state) : "";
        tx += drawConsoleTab(tx, y, tabH, "编译诊断", diagBadge,
                consoleTab == ConsoleTab.DIAGNOSTICS, () -> switchConsoleTab(ConsoleTab.DIAGNOSTICS)) + 6f;

        drawConsoleTab(tx, y, tabH, "API 查询", "",
                consoleTab == ConsoleTab.API, () -> switchConsoleTab(ConsoleTab.API));

        // Right utility buttons in tab strip
        float rx = x + w - 14f;
        float tabCy = y + tabH * 0.5f;
        if (consoleTab == ConsoleTab.LOGS && !logs.isEmpty()) {
            drawTinyButton(rx, tabCy, "清空视图", false, logs::clear);
        } else if (consoleTab == ConsoleTab.DIAGNOSTICS && activeJob != null
                && ("queued".equals(activeJob.state) || "compiling".equals(activeJob.state))) {
            drawTinyButton(rx, tabCy, "取消任务", true, this::cancelActiveJob);
        }

        // Console body
        float bodyX = x;
        float bodyY = y + tabH;
        float bodyW = w;
        float bodyH = Math.max(40f, h - tabH);
        consoleX0 = bodyX;
        consoleY0 = bodyY;
        consoleX1 = bodyX + bodyW;
        consoleY1 = bodyY + bodyH;

        switch (consoleTab) {
            case LOGS -> drawLogsTab(bodyX, bodyY, bodyW, bodyH);
            case DIAGNOSTICS -> drawDiagnosticsTab(bodyX, bodyY, bodyW, bodyH);
            case API -> drawApiTab(bodyX, bodyY, bodyW, bodyH);
        }
    }

    private float drawConsoleTab(float x, float y, float h, String label, String badge, boolean active, Runnable onClick) {
        ScriptStudioTheme t = theme();
        float labelW = PanelNvg.textWidth(active ? PanelNvg.bold() : PanelNvg.medium(), label, 11f);
        float badgeW = badge.isEmpty() ? 0f : (PanelNvg.textWidth(PanelNvg.bold(), badge, 8.8f) + 14f);
        float tw = labelW + badgeW + 20f;
        boolean hov = hover(x, y + 4f, tw, h - 8f);

        if (active) {
            PanelNvg.roundedRect(x, y + 5f, tw, h - 10f, 7f, ScriptStudioTheme.accentAlpha(0.14f));
            PanelNvg.roundedRect(x + 8f, y + h - 2.5f, tw - 16f, 2f, 1f, ScriptStudioTheme.ACCENT);
        } else if (hov) {
            PanelNvg.roundedRect(x, y + 5f, tw, h - 10f, 7f, t.soft);
        }

        int fg = active ? ScriptStudioTheme.ACCENT : (hov ? t.text : t.muted);
        PanelNvg.text(active ? PanelNvg.bold() : PanelNvg.medium(), label, x + 10f, y + h * 0.5f, 11f, fg);
        if (!badge.isEmpty()) {
            float bx = x + 10f + labelW + 6f;
            float bw = badgeW - 6f;
            PanelNvg.roundedRect(bx, y + h * 0.5f - 8f, bw, 16f, 5f,
                    active ? ScriptStudioTheme.accentAlpha(0.22f) : t.soft);
            PanelNvg.textCentered(PanelNvg.bold(), badge, bx + bw * 0.5f, y + h * 0.5f, 8.8f, fg);
        }
        hit(x, y + 3f, tw, h - 6f, onClick, null);
        return tw;
    }

    private void drawLogsTab(float x, float y, float w, float h) {
        ScriptStudioTheme t = theme();
        pushClip(x, y, w, h);
        if (logs.isEmpty()) {
            consoleMaxScroll = 0f;
            consoleScroll = consoleTargetScroll = 0f;
            PanelNvg.textCentered(PanelNvg.regular(), "脚本运行日志与异常堆栈会实时显示在这里。",
                    x + w * 0.5f, y + h * 0.5f, 11f, t.muted);
            popClip();
            return;
        }

        float rowH = 24f;
        float curY = y + 8f - consoleScroll;
        float startY = curY;

        for (LogItem item : logs) {
            if (curY + rowH >= y - 4f && curY <= y + h + 4f) {
                boolean clickable = item.line() > 0;
                boolean hov = clickable && hover(x + 10f, curY, w - 20f, rowH);
                if (hov) {
                    PanelNvg.roundedRect(x + 10f, curY, w - 20f, rowH, 6f, t.soft);
                }
                int levelColor = switch (item.level()) {
                    case "ERROR" -> ScriptStudioTheme.ERROR_RED;
                    case "WARN" -> ScriptStudioTheme.WARN_AMBER;
                    default -> ScriptStudioTheme.LIVE_GREEN;
                };
                String badge = item.level() + (item.line() > 0 ? " L" + item.line() : "");
                float bw = Math.max(46f, PanelNvg.textWidth(PanelNvg.bold(), badge, 9f) + 12f);
                PanelNvg.roundedRect(x + 16f, curY + 4f, bw, 16f, 4f, ScriptStudioTheme.colorAlpha(levelColor, 0.14f));
                PanelNvg.textCentered(PanelNvg.bold(), badge, x + 16f + bw * 0.5f, curY + 12f, 9f, levelColor);

                String msg = PanelNvg.ellipsize(PanelNvg.regular(), item.message().replace('\n', ' '), 11f, w - bw - 44f);
                PanelNvg.text(PanelNvg.regular(), msg, x + 24f + bw, curY + 12f, 11f,
                        "ERROR".equals(item.level()) ? ScriptStudioTheme.ERROR_RED : t.text);

                if (clickable) {
                    hit(x + 10f, curY, w - 20f, rowH, () -> jumpToLine(item.line()), null);
                }
            }
            curY += rowH + 2f;
        }

        float contentH = (curY - startY) + 14f;
        consoleMaxScroll = Math.max(0f, contentH - h);
        consoleTargetScroll = clamp(consoleTargetScroll, 0f, consoleMaxScroll);
        if (consoleScroll > consoleMaxScroll) consoleScroll = consoleMaxScroll;
        drawScrollbar(x + w - 7f, y + 6f, 3.5f, h - 12f, consoleScroll, consoleMaxScroll, h, contentH);
        popClip();
    }

    private void drawDiagnosticsTab(float x, float y, float w, float h) {
        ScriptStudioTheme t = theme();
        pushClip(x, y, w, h);
        if (activeJob == null) {
            consoleMaxScroll = 0f;
            consoleScroll = consoleTargetScroll = 0f;
            PanelNvg.textCentered(PanelNvg.regular(), "点击“编译检查”或“加载”查看实时编译阶段与诊断信息。",
                    x + w * 0.5f, y + h * 0.5f, 11f, t.muted);
            popClip();
            return;
        }

        float curY = y + 10f - consoleScroll;
        float startY = curY;
        float cardX = x + 16f;
        float cardW = w - 32f;

        // Job summary banner
        String phase = PHASE_LABELS.getOrDefault(activeJob.phase == null ? "" : activeJob.phase,
                activeJob.phase == null ? "" : activeJob.phase);
        String elapsed = activeJob.startedAt > 0
                ? String.format(Locale.ROOT, "%.1fs", ((activeJob.finishedAt > 0 ? activeJob.finishedAt : System.currentTimeMillis()) - activeJob.startedAt) / 1000.0)
                : "";
        int stateColor = switch (activeJob.state) {
            case "loaded", "checked" -> ScriptStudioTheme.LIVE_GREEN;
            case "failed" -> ScriptStudioTheme.ERROR_RED;
            case "cancelled" -> t.muted;
            default -> ScriptStudioTheme.ACCENT;
        };

        PanelNvg.roundedRect(cardX, curY, cardW, 32f, 8f, ScriptStudioTheme.colorAlpha(stateColor, 0.11f));
        PanelNvg.strokeRoundedRect(cardX, curY, cardW, 32f, 8f, 1f, ScriptStudioTheme.colorAlpha(stateColor, 0.28f));
        String header = activeJob.script + ".java  ·  " + jobStateLabel(activeJob.state)
                + (phase.isEmpty() ? "" : "  ·  " + phase)
                + (elapsed.isEmpty() ? "" : "  ·  " + elapsed);
        PanelNvg.text(PanelNvg.bold(), header, cardX + 12f, curY + 16f, 11f, stateColor);
        curY += 40f;

        if (activeJob.error != null && !activeJob.error.isBlank()) {
            String err = PanelNvg.ellipsize(PanelNvg.regular(), activeJob.error.replace('\n', ' '), 11f, cardW - 16f);
            PanelNvg.text(PanelNvg.regular(), err, cardX + 6f, curY + 10f, 11f, ScriptStudioTheme.ERROR_RED);
            curY += 26f;
        }

        List<ScriptCompiler.Problem> probs = activeJob.diagnostics == null ? List.of() : activeJob.diagnostics;
        for (ScriptCompiler.Problem p : probs) {
            float ph = 28f;
            boolean hov = p.line() > 0 && hover(cardX, curY, cardW, ph);
            if (hov) PanelNvg.roundedRect(cardX, curY, cardW, ph, 7f, t.soft);
            int pColor = "ERROR".equalsIgnoreCase(p.severity()) ? ScriptStudioTheme.ERROR_RED : ScriptStudioTheme.WARN_AMBER;
            String loc = p.severity() + " L" + p.line() + ":" + p.column();
            float lw = Math.max(74f, PanelNvg.textWidth(PanelNvg.bold(), loc, 9.5f) + 12f);
            PanelNvg.roundedRect(cardX + 4f, curY + 5f, lw, 18f, 5f, ScriptStudioTheme.colorAlpha(pColor, 0.14f));
            PanelNvg.textCentered(PanelNvg.bold(), loc, cardX + 4f + lw * 0.5f, curY + 14f, 9.5f, pColor);
            String msg = PanelNvg.ellipsize(PanelNvg.regular(), p.message(), 11f, cardW - lw - 24f);
            PanelNvg.text(PanelNvg.regular(), msg, cardX + lw + 12f, curY + 14f, 11f, t.text);
            if (p.line() > 0) {
                hit(cardX, curY, cardW, ph, () -> jumpToLine(p.line()), null);
            }
            curY += ph + 4f;
        }

        if (probs.isEmpty() && "checked".equals(activeJob.state)) {
            PanelNvg.text(PanelNvg.regular(), "✓ 编译检查通过，尚未加载此版本。", cardX + 6f, curY + 10f, 11f, ScriptStudioTheme.LIVE_GREEN);
            curY += 24f;
        } else if (probs.isEmpty() && "loaded".equals(activeJob.state)) {
            PanelNvg.text(PanelNvg.regular(), "✓ 已应用运行代次 #" + activeJob.generation + "。", cardX + 6f, curY + 10f, 11f, ScriptStudioTheme.LIVE_GREEN);
            curY += 24f;
        }

        float contentH = (curY - startY) + 14f;
        consoleMaxScroll = Math.max(0f, contentH - h);
        consoleTargetScroll = clamp(consoleTargetScroll, 0f, consoleMaxScroll);
        if (consoleScroll > consoleMaxScroll) consoleScroll = consoleMaxScroll;
        drawScrollbar(x + w - 7f, y + 6f, 3.5f, h - 12f, consoleScroll, consoleMaxScroll, h, contentH);
        popClip();
    }

    private void drawApiTab(float x, float y, float w, float h) {
        ScriptStudioTheme t = theme();
        float pad = 14f;
        float barY = y + 10f;
        float barH = 30f;
        float btnW = 64f;
        float inpW = w - pad * 2f - btnW - 8f;

        boolean focused = focusField == FocusField.API_QUERY;
        PanelNvg.roundedRect(x + pad, barY, inpW, barH, 8f, t.soft);
        PanelNvg.strokeRoundedRect(x + pad, barY, inpW, barH, 8f, 1f,
                focused ? ScriptStudioTheme.accentAlpha(0.55f) : t.line);
        drawSingleLineInput(x + pad + 10f, barY, inpW - 20f, barH, apiQuery,
                "搜索脚本 API、事件或工具类，例如 RotationRequest（点击结果可复制）", 10.8f, focused);
        hit(x + pad, barY, inpW, barH, () -> {
            focusAcquiredThisClick = true;
            templateMenuOpen = false;
            focusField = FocusField.API_QUERY;
            lastTypedAt = System.currentTimeMillis();
        }, null);

        float qx = x + pad + inpW + 8f;
        boolean qHov = hover(qx, barY, btnW, barH);
        PanelNvg.roundedRect(qx, barY, btnW, barH, 8f, qHov ? ScriptStudioTheme.ACCENT_HOVER : ScriptStudioTheme.ACCENT);
        PanelNvg.textCentered(PanelNvg.bold(), "查询", qx + btnW * 0.5f, barY + barH * 0.5f, 11f, 0xFFFFFFFF);
        hit(qx, barY, btnW, barH, () -> runApiSearch(apiQuery), null);

        float listY = barY + barH + 8f;
        float listH = Math.max(30f, (y + h) - listY);
        pushClip(x, listY, w, listH);

        if (apiResults.isEmpty()) {
            consoleMaxScroll = 0f;
            consoleScroll = consoleTargetScroll = 0f;
            PanelNvg.textCentered(PanelNvg.regular(), "没有匹配的 API 条目。", x + w * 0.5f, listY + listH * 0.5f, 11f, t.muted);
            popClip();
            return;
        }

        float rowH = 40f;
        float curY = listY + 2f - consoleScroll;
        float startY = curY;

        for (ApiEntry entry : apiResults) {
            if (curY + rowH >= listY - 4f && curY <= listY + listH + 4f) {
                boolean hov = hover(x + pad, curY, w - pad * 2f, rowH);
                if (hov) {
                    PanelNvg.roundedRect(x + pad, curY, w - pad * 2f, rowH, 8f, t.soft);
                }
                PanelNvg.text(PanelNvg.medium(), PanelNvg.ellipsize(PanelNvg.medium(), entry.owner(), 9.5f, w - pad * 2f - 20f),
                        x + pad + 10f, curY + 13f, 9.5f, ScriptStudioTheme.ACCENT);
                PanelNvg.text(PanelNvg.regular(), PanelNvg.ellipsize(PanelNvg.regular(), entry.signature(), 11f, w - pad * 2f - 20f),
                        x + pad + 10f, curY + 29f, 11f, t.text);
                PanelNvg.rect(x + pad + 8f, curY + rowH - 1f, w - pad * 2f - 16f, 1f, t.line);

                hit(x + pad, curY, w - pad * 2f, rowH, () -> {
                    if (client != null && client.keyboard != null) {
                        client.keyboard.setClipboard(entry.signature());
                        showToast("已复制签名到剪贴板", false);
                    }
                }, null);
            }
            curY += rowH + 2f;
        }

        float contentH = (curY - startY) + 10f;
        consoleMaxScroll = Math.max(0f, contentH - listH);
        consoleTargetScroll = clamp(consoleTargetScroll, 0f, consoleMaxScroll);
        if (consoleScroll > consoleMaxScroll) consoleScroll = consoleMaxScroll;
        drawScrollbar(x + w - 7f, listY + 4f, 3.5f, listH - 8f, consoleScroll, consoleMaxScroll, listH, contentH);
        popClip();
    }

    // ---- 6. Overlays (Template Menu, Confirm Modal, Toast) ------------------------------------

    private void drawTemplateMenuOverlay() {
        ScriptStudioTheme t = theme();
        float itemH = 28f;
        float pad = 5f;
        float menuH = Math.min(200f, templates.size() * itemH + pad * 2f);
        float menuW = templateAnchorW;
        float menuX = templateAnchorX;
        float menuY = Math.max(HEADER_H + 8f, templateAnchorY - menuH - 6f);

        PanelNvg.dropShadow(menuX, menuY, menuW, menuH, 10f, 20f, 8f, t.shadow);
        PanelNvg.roundedRect(menuX, menuY, menuW, menuH, 10f, t.surfaceSolid);
        PanelNvg.strokeRoundedRect(menuX, menuY, menuW, menuH, 10f, 1f, t.lineStrong);

        pushClip(menuX + 1f, menuY + 1f, menuW - 2f, menuH - 2f);
        float curY = menuY + pad;
        for (String tpl : templates) {
            boolean sel = tpl.equals(selectedTemplate);
            boolean hov = hover(menuX + pad, curY, menuW - pad * 2f, itemH);
            if (sel || hov) {
                PanelNvg.roundedRect(menuX + pad, curY, menuW - pad * 2f, itemH, 6f, ScriptStudioTheme.accentAlpha(0.14f));
            }
            PanelNvg.text(sel ? PanelNvg.bold() : PanelNvg.regular(), tpl, menuX + pad + 9f, curY + itemH * 0.5f, 10.8f,
                    sel ? ScriptStudioTheme.ACCENT : t.text);
            if (sel) {
                PanelNvg.drawIcon(Icon.CHECK, menuX + menuW - pad - 13f, curY + itemH * 0.5f, 12f, ScriptStudioTheme.ACCENT, 2f, 0f);
            }
            hit(menuX + pad, curY, menuW - pad * 2f, itemH, () -> {
                selectedTemplate = tpl;
                templateMenuOpen = false;
            }, null);
            curY += itemH;
        }
        popClip();
    }

    private void drawModalOverlay() {
        ScriptStudioTheme t = theme();
        PanelNvg.rect(0, 0, W, H, t.dark ? 0x70000000 : 0x40141824);
        hit(0, 0, W, H, () -> {
            modalKind = ModalKind.NONE;
            pendingSwitchScriptId = null;
        }, null);

        float dw = 380f;
        float dh = 158f;
        float dx = (W - dw) * 0.5f;
        float dy = (H - dh) * 0.5f;

        PanelNvg.dropShadow(dx, dy, dw, dh, 18f, 32f, 12f, t.shadow);
        PanelNvg.roundedRect(dx, dy, dw, dh, 18f, t.surfaceSolid);
        PanelNvg.strokeRoundedRect(dx, dy, dw, dh, 18f, 1f, t.lineStrong);
        hit(dx, dy, dw, dh, () -> {}, null);

        boolean isDelete = modalKind == ModalKind.CONFIRM_DELETE;
        String title = isDelete ? "删除磁盘源码" : "未保存的修改";
        String body = isDelete
                ? "删除 " + selectedId + ".java 的磁盘文件？运行中的脚本会保留至手动卸载。"
                : "当前脚本有未保存的编辑。是否放弃这些修改并切换？";
        String okLabel = isDelete ? "删除源码" : "放弃并切换";

        PanelNvg.text(PanelNvg.bold(), title, dx + 22f, dy + 32f, 15f, t.text);
        PanelNvg.text(PanelNvg.regular(), PanelNvg.ellipsize(PanelNvg.regular(), body, 11f, dw - 44f),
                dx + 22f, dy + 66f, 11f, t.muted);

        float btnH = 34f;
        float btnW = 98f;
        float btnY = dy + dh - 20f - btnH;

        float cancelX = dx + dw - 22f - btnW * 2f - 10f;
        PanelNvg.roundedRect(cancelX, btnY, btnW, btnH, 9f, hover(cancelX, btnY, btnW, btnH) ? t.surfaceHover : t.soft);
        PanelNvg.strokeRoundedRect(cancelX, btnY, btnW, btnH, 9f, 1f, t.lineStrong);
        PanelNvg.textCentered(PanelNvg.medium(), "取消", cancelX + btnW * 0.5f, btnY + btnH * 0.5f, 11.5f, t.text);
        hit(cancelX, btnY, btnW, btnH, () -> {
            modalKind = ModalKind.NONE;
            pendingSwitchScriptId = null;
        }, null);

        float okX = dx + dw - 22f - btnW;
        int okBg = isDelete ? ScriptStudioTheme.ERROR_RED : ScriptStudioTheme.ACCENT;
        PanelNvg.roundedRect(okX, btnY, btnW, btnH, 9f, okBg);
        PanelNvg.textCentered(PanelNvg.bold(), okLabel, okX + btnW * 0.5f, btnY + btnH * 0.5f, 11.5f, 0xFFFFFFFF);
        hit(okX, btnY, btnW, btnH, () -> {
            ModalKind kind = modalKind;
            String target = pendingSwitchScriptId;
            modalKind = ModalKind.NONE;
            pendingSwitchScriptId = null;
            if (kind == ModalKind.CONFIRM_DELETE) {
                deleteCurrentSource();
            } else if (kind == ModalKind.CONFIRM_DISCARD && target != null) {
                loadScriptIntoEditor(target);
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
        float out = elapsed > TOAST_DURATION_MS - 260L ? clamp((TOAST_DURATION_MS - elapsed) / 260f, 0f, 1f) : 1f;
        float vis = easeOutCubic(in) * out;

        ScriptStudioTheme t = theme();
        float fs = 11f;
        float bw = PanelNvg.textWidth(PanelNvg.bold(), toastText, fs) + 28f;
        float bh = 32f;
        float bx = W - 20f - bw;
        float by = H - 20f - bh + (1f - easeOutCubic(in)) * 8f;

        int accent = toastError ? ScriptStudioTheme.ERROR_RED : ScriptStudioTheme.LIVE_GREEN;
        PanelNvg.dropShadow(bx, by, bw, bh, 10f, 20f, 6f, PanelNvg.fade(t.shadow, vis));
        PanelNvg.roundedRect(bx, by, bw, bh, 10f, PanelNvg.fade(t.surfaceSolid, vis));
        PanelNvg.strokeRoundedRect(bx, by, bw, bh, 10f, 1f, PanelNvg.fade(ScriptStudioTheme.colorAlpha(accent, 0.35f), vis));
        PanelNvg.textCentered(PanelNvg.bold(), toastText, bx + bw * 0.5f, by + bh * 0.5f, fs, PanelNvg.fade(accent, vis));
    }

    // ---- Shared UI Primitives -----------------------------------------------------------------

    private void drawPill(float x, float y, String text, float size, int fg, int bg, int border) {
        float w = PanelNvg.textWidth(PanelNvg.bold(), text, size) + 14f;
        float h = 20f;
        PanelNvg.roundedRect(x, y, w, h, 6f, bg);
        PanelNvg.strokeRoundedRect(x, y, w, h, 6f, 1f, border);
        PanelNvg.textCentered(PanelNvg.bold(), text, x + w * 0.5f, y + h * 0.5f, size, fg);
    }

    private void drawTinyButton(float rightEdge, float cy, String label, boolean danger, Runnable onClick) {
        ScriptStudioTheme t = theme();
        float bw = PanelNvg.textWidth(PanelNvg.medium(), label, 10f) + 16f;
        float bh = 22f;
        float bx = rightEdge - bw;
        float by = cy - bh * 0.5f;
        boolean hov = hover(bx, by, bw, bh);
        int bg = danger ? ScriptStudioTheme.colorAlpha(ScriptStudioTheme.ERROR_RED, hov ? 0.22f : 0.12f)
                : (hov ? t.surfaceHover : t.soft);
        int fg = danger ? ScriptStudioTheme.ERROR_RED : (hov ? t.text : t.muted);
        PanelNvg.roundedRect(bx, by, bw, bh, 6f, bg);
        PanelNvg.strokeRoundedRect(bx, by, bw, bh, 6f, 1f, t.line);
        PanelNvg.textCentered(PanelNvg.medium(), label, bx + bw * 0.5f, cy, 10f, fg);
        hit(bx, by, bw, bh, onClick, null);
    }

    private void drawSingleLineInput(float x, float y, float w, float h, String value,
                                     String placeholder, float fontSize, boolean focused) {
        ScriptStudioTheme t = theme();
        float cy = y + h * 0.5f;
        pushClip(x, y, w, h);
        String text = value == null ? "" : value;
        if (text.isEmpty()) {
            PanelNvg.text(PanelNvg.regular(), placeholder, x, cy, fontSize, t.faint);
        } else {
            float tw = PanelNvg.textWidth(PanelNvg.regular(), text, fontSize);
            float ox = tw > w - 4f ? (w - 4f - tw) : 0f;
            PanelNvg.text(PanelNvg.regular(), text, x + ox, cy, fontSize, t.text);
        }
        if (focused) {
            long blink = (System.currentTimeMillis() - lastTypedAt) % 1000L;
            if (blink < 560L) {
                float tw = PanelNvg.textWidth(PanelNvg.regular(), text, fontSize);
                float caretX = x + Math.min(w - 3f, tw) + 1f;
                PanelNvg.rect(caretX, cy - fontSize * 0.58f, 1.3f, fontSize * 1.16f, ScriptStudioTheme.ACCENT);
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
        PanelNvg.roundedRect(x, thumbY, w, thumbH, w * 0.5f, ScriptStudioTheme.accentAlpha(0.38f));
    }

    // ---- Input Handling -----------------------------------------------------------------------

    @Override
    public boolean mouseClicked(Click event, boolean doubleClick) {
        if (closing) return true;
        updateViewportLayout();
        mouseX = toLogicalX(event.x());
        mouseY = toLogicalY(event.y());
        boolean right = event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
        boolean left = event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT;
        if (!left && !right) return true;

        if (modalKind != ModalKind.NONE || templateMenuOpen) {
            for (int i = overlayHits.size() - 1; i >= 0; i--) {
                HitRegion r = overlayHits.get(i);
                if (!r.contains(mouseX, mouseY)) continue;
                Runnable act = right ? r.onRight : r.onLeft;
                if (act != null) {
                    act.run();
                    return true;
                }
            }
            templateMenuOpen = false;
            return true;
        }

        focusAcquiredThisClick = false;
        for (int i = hits.size() - 1; i >= 0; i--) {
            HitRegion r = hits.get(i);
            if (!r.contains(mouseX, mouseY)) continue;
            Runnable act = right ? r.onRight : r.onLeft;
            if (act != null) {
                act.run();
                if (!focusAcquiredThisClick) {
                    focusField = FocusField.NONE;
                    allSelected = false;
                }
                return true;
            }
        }

        focusField = FocusField.NONE;
        allSelected = false;
        if (mouseX < 0f || mouseX > W || mouseY < 0f || mouseY > H) {
            close();
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (closing) return true;
        updateViewportLayout();
        float lx = toLogicalX(x);
        float ly = toLogicalY(y);
        float delta = (float) vertical * 44f;

        if (lx >= listX0 && lx <= listX1 && ly >= listY0 && ly <= listY1) {
            listTargetScroll = clamp(listTargetScroll - delta, 0f, listMaxScroll);
            return true;
        }
        if (lx >= editorViewX0 && lx <= editorViewX1 && ly >= editorViewY0 && ly <= editorViewY1) {
            if (horizontal != 0.0) {
                editorTargetScrollX = clamp(editorTargetScrollX - (float) horizontal * 44f, 0f, editorMaxScrollX);
            }
            editorTargetScrollY = clamp(editorTargetScrollY - delta, 0f, editorMaxScrollY);
            return true;
        }
        if (lx >= consoleX0 && lx <= consoleX1 && ly >= consoleY0 && ly <= consoleY1) {
            consoleTargetScroll = clamp(consoleTargetScroll - delta, 0f, consoleMaxScroll);
            return true;
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyInput event) {
        int key = event.key();
        boolean ctrl = (event.modifiers() & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0;

        if (modalKind != ModalKind.NONE) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                modalKind = ModalKind.NONE;
                pendingSwitchScriptId = null;
            }
            return true;
        }

        // Global Ctrl/Cmd+S saves current script
        if (ctrl && key == GLFW.GLFW_KEY_S) {
            if (!selectedId.isEmpty()) saveCurrent();
            return true;
        }

        if (focusField == FocusField.CODE_EDITOR) {
            return handleEditorKey(key, ctrl);
        }

        if (focusField != FocusField.NONE) {
            return handleSingleLineFieldKey(key, ctrl);
        }

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (templateMenuOpen) {
                templateMenuOpen = false;
                return true;
            }
            close();
            return true;
        }
        return super.keyPressed(event);
    }

    private boolean handleSingleLineFieldKey(int key, boolean ctrl) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            focusField = FocusField.NONE;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (focusField == FocusField.CREATE_NAME) createFromTemplate();
            else if (focusField == FocusField.API_QUERY) runApiSearch(apiQuery);
            else focusField = FocusField.NONE;
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            lastTypedAt = System.currentTimeMillis();
            switch (focusField) {
                case SCRIPT_FILTER -> scriptFilter = dropLastCodePoint(scriptFilter, ctrl);
                case CREATE_NAME -> createIdInput = dropLastCodePoint(createIdInput, ctrl);
                case API_QUERY -> {
                    apiQuery = dropLastCodePoint(apiQuery, ctrl);
                    runApiSearch(apiQuery);
                }
                default -> {
                }
            }
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_V) {
            String clip = readClipboard().replaceAll("[\\r\\n]+", " ");
            if (!clip.isEmpty()) appendToSingleLineField(clip);
            return true;
        }
        return true;
    }

    private boolean handleEditorKey(int key, boolean ctrl) {
        lastTypedAt = System.currentTimeMillis();
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            allSelected = false;
            focusField = FocusField.NONE;
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_A) {
            allSelected = true;
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_C) {
            if (client != null && client.keyboard != null) {
                String text = allSelected ? currentSource() : editorLines.get(caretLine);
                client.keyboard.setClipboard(text);
                showToast(allSelected ? "已复制全部源码" : "已复制当前行", false);
            }
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_V) {
            String clip = readClipboard();
            if (!clip.isEmpty()) {
                insertEditorText(clip);
            }
            return true;
        }

        switch (key) {
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (allSelected) {
                    replaceEditorDocument("");
                    return true;
                }
                String line = editorLines.get(caretLine);
                if (caretCol > 0) {
                    int delFrom = ctrl ? wordStartBefore(line, caretCol) : line.offsetByCodePoints(caretCol, -1);
                    editorLines.set(caretLine, line.substring(0, delFrom) + line.substring(caretCol));
                    caretCol = delFrom;
                    rehighlight();
                } else if (caretLine > 0) {
                    String prev = editorLines.get(caretLine - 1);
                    caretCol = prev.length();
                    editorLines.set(caretLine - 1, prev + line);
                    editorLines.remove(caretLine);
                    caretLine--;
                    rehighlight();
                }
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_DELETE -> {
                if (allSelected) {
                    replaceEditorDocument("");
                    return true;
                }
                String line = editorLines.get(caretLine);
                if (caretCol < line.length()) {
                    int delTo = line.offsetByCodePoints(caretCol, 1);
                    editorLines.set(caretLine, line.substring(0, caretCol) + line.substring(delTo));
                    rehighlight();
                } else if (caretLine + 1 < editorLines.size()) {
                    editorLines.set(caretLine, line + editorLines.remove(caretLine + 1));
                    rehighlight();
                }
                return true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (allSelected) replaceEditorDocument("");
                String line = editorLines.get(caretLine);
                String before = line.substring(0, caretCol);
                String after = line.substring(caretCol);
                String indent = leadingSpaces(before);
                if (before.stripTrailing().endsWith("{")) indent += "    ";
                editorLines.set(caretLine, before);
                editorLines.add(caretLine + 1, indent + after);
                caretLine++;
                caretCol = indent.length();
                rehighlight();
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_TAB -> {
                insertEditorText("    ");
                return true;
            }
            case GLFW.GLFW_KEY_LEFT -> {
                allSelected = false;
                if (caretCol > 0) caretCol = editorLines.get(caretLine).offsetByCodePoints(caretCol, -1);
                else if (caretLine > 0) {
                    caretLine--;
                    caretCol = editorLines.get(caretLine).length();
                }
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_RIGHT -> {
                allSelected = false;
                String line = editorLines.get(caretLine);
                if (caretCol < line.length()) caretCol = line.offsetByCodePoints(caretCol, 1);
                else if (caretLine + 1 < editorLines.size()) {
                    caretLine++;
                    caretCol = 0;
                }
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_UP -> {
                allSelected = false;
                if (caretLine > 0) {
                    caretLine--;
                    caretCol = Math.min(caretCol, editorLines.get(caretLine).length());
                }
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_DOWN -> {
                allSelected = false;
                if (caretLine + 1 < editorLines.size()) {
                    caretLine++;
                    caretCol = Math.min(caretCol, editorLines.get(caretLine).length());
                }
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_HOME -> {
                allSelected = false;
                caretCol = 0;
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_END -> {
                allSelected = false;
                caretCol = editorLines.get(caretLine).length();
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_PAGE_UP -> {
                allSelected = false;
                caretLine = Math.max(0, caretLine - 15);
                caretCol = Math.min(caretCol, editorLines.get(caretLine).length());
                ensureCaretVisible();
                return true;
            }
            case GLFW.GLFW_KEY_PAGE_DOWN -> {
                allSelected = false;
                caretLine = Math.min(editorLines.size() - 1, caretLine + 15);
                caretCol = Math.min(caretCol, editorLines.get(caretLine).length());
                ensureCaretVisible();
                return true;
            }
            default -> {
                return true;
            }
        }
    }

    @Override
    public boolean charTyped(CharInput event) {
        if (closing || !event.isValidChar() || modalKind != ModalKind.NONE) return false;
        String ch = event.asString();
        if (focusField == FocusField.CODE_EDITOR) {
            insertEditorText(ch);
            return true;
        }
        if (focusField != FocusField.NONE) {
            appendToSingleLineField(ch);
            return true;
        }
        return false;
    }

    private void appendToSingleLineField(String ch) {
        lastTypedAt = System.currentTimeMillis();
        switch (focusField) {
            case SCRIPT_FILTER -> scriptFilter = appendCapped(scriptFilter, ch, 64);
            case CREATE_NAME -> createIdInput = appendCapped(createIdInput, ch, 80);
            case API_QUERY -> {
                apiQuery = appendCapped(apiQuery, ch, 80);
                runApiSearch(apiQuery);
            }
            default -> {
            }
        }
    }

    // ---- Editor Helpers -----------------------------------------------------------------------

    private void replaceEditorDocument(String source) {
        String normalized = source == null ? "" : source.replace("\r\n", "\n").replace('\r', '\n');
        editorLines.clear();
        for (String line : normalized.split("\n", -1)) {
            editorLines.add(line);
        }
        if (editorLines.isEmpty()) editorLines.add("");
        caretLine = 0;
        caretCol = 0;
        allSelected = false;
        editorScrollY = editorTargetScrollY = 0f;
        editorScrollX = editorTargetScrollX = 0f;
        rehighlight();
    }

    private void insertEditorText(String raw) {
        if (raw == null || raw.isEmpty()) return;
        if (allSelected) {
            replaceEditorDocument("");
        }
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        String[] parts = text.split("\n", -1);
        String line = editorLines.get(caretLine);
        String before = line.substring(0, caretCol);
        String after = line.substring(caretCol);
        if (parts.length == 1) {
            editorLines.set(caretLine, before + parts[0] + after);
            caretCol += parts[0].length();
        } else {
            editorLines.set(caretLine, before + parts[0]);
            for (int i = 1; i < parts.length - 1; i++) {
                editorLines.add(caretLine + i, parts[i]);
            }
            editorLines.add(caretLine + parts.length - 1, parts[parts.length - 1] + after);
            caretLine += parts.length - 1;
            caretCol = parts[parts.length - 1].length();
        }
        lastTypedAt = System.currentTimeMillis();
        rehighlight();
        ensureCaretVisible();
    }

    private void rehighlight() {
        highlightedLines = ScriptCodeHighlighter.tokenizeLines(editorLines);
    }

    private void placeCaretAtPointer(float lx, float ly, float codeStartX, float contentTopY) {
        int lineIdx = clampInt((int) ((ly - contentTopY + editorScrollY) / CODE_LINE_H), 0, editorLines.size() - 1);
        String line = editorLines.get(lineIdx);
        float relX = lx - codeStartX + editorScrollX;
        int bestCol = 0;
        float bestDist = Math.abs(relX);
        for (int i = 1; i <= line.length(); i++) {
            float w = PanelNvg.textWidth(PanelNvg.regular(), line.substring(0, i), CODE_FONT_SIZE);
            float dist = Math.abs(relX - w);
            if (dist < bestDist) {
                bestDist = dist;
                bestCol = i;
            }
        }
        caretLine = lineIdx;
        caretCol = bestCol;
    }

    private void jumpToLine(int oneBasedLine) {
        if (editorLines.isEmpty()) return;
        caretLine = clampInt(oneBasedLine - 1, 0, editorLines.size() - 1);
        caretCol = 0;
        focusField = FocusField.CODE_EDITOR;
        allSelected = false;
        lastTypedAt = System.currentTimeMillis();
        float viewH = Math.max(100f, editorViewY1 - editorViewY0);
        float targetY = caretLine * CODE_LINE_H - viewH * 0.42f;
        editorTargetScrollY = clamp(targetY, 0f, editorMaxScrollY);
    }

    private void ensureCaretVisible() {
        float viewH = Math.max(80f, editorViewY1 - editorViewY0);
        float caretY = caretLine * CODE_LINE_H;
        if (caretY < editorTargetScrollY + 12f) {
            editorTargetScrollY = Math.max(0f, caretY - 12f);
        } else if (caretY + CODE_LINE_H > editorTargetScrollY + viewH - 28f) {
            editorTargetScrollY = clamp(caretY + CODE_LINE_H - viewH + 28f, 0f, editorMaxScrollY);
        }
    }

    // ---- ScriptManager Operations -------------------------------------------------------------

    private void loadTemplates() {
        try {
            List<String> loaded = ScriptReference.templates();
            if (loaded != null && !loaded.isEmpty()) {
                templates = loaded;
                if (!templates.contains(selectedTemplate)) {
                    selectedTemplate = templates.getFirst();
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void refreshStatus() {
        ScriptManager mgr = manager();
        if (mgr == null) return;
        try {
            JsonObject status = mgr.status();
            directoryPath = status.has("directory") ? status.get("directory").getAsString() : "";
            JsonArray arr = status.getAsJsonArray("scripts");
            List<ScriptEntry> next = new ArrayList<>();
            if (arr != null) {
                for (JsonElement el : arr) {
                    JsonObject o = el.getAsJsonObject();
                    next.add(new ScriptEntry(
                            str(o, "id"),
                            o.has("loaded") && o.get("loaded").getAsBoolean(),
                            o.has("changed") && o.get("changed").getAsBoolean(),
                            str(o, "sourceHash"),
                            str(o, "runningHash"),
                            o.has("generation") ? o.get("generation").getAsLong() : 0L,
                            str(o, "latestJobState")
                    ));
                }
            }
            scripts = next;
        } catch (Exception ignored) {
        }
    }

    private void requestSelectScript(String id) {
        if (id.equals(selectedId)) return;
        if (isDirty()) {
            pendingSwitchScriptId = id;
            modalKind = ModalKind.CONFIRM_DISCARD;
            return;
        }
        loadScriptIntoEditor(id);
    }

    private void loadScriptIntoEditor(String id) {
        ScriptManager mgr = manager();
        if (mgr == null) return;
        try {
            ScriptEntry entry = scripts.stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
            if (entry != null && !entry.sourceHash().isEmpty()) {
                ScriptFiles.Source src = mgr.files().read(id);
                selectedId = src.id();
                diskHash = src.hash();
                savedSource = src.text();
                replaceEditorDocument(src.text());
            } else {
                selectedId = id;
                diskHash = "";
                savedSource = "";
                replaceEditorDocument("");
            }
            logs.clear();
            logCursor = 0L;
            activeJob = null;
            pollLogs();
        } catch (Exception e) {
            showToast("读取脚本失败: " + e.getMessage(), true);
        }
    }

    private boolean saveCurrent() {
        ScriptManager mgr = manager();
        if (mgr == null || selectedId.isEmpty()) return false;
        try {
            ScriptFiles.Source written = mgr.files().write(selectedId, currentSource(), diskHash);
            diskHash = written.hash();
            savedSource = written.text();
            showToast("源码已保存；运行版本尚未改变。", false);
            refreshStatus();
            return true;
        } catch (Exception e) {
            showToast("保存失败: " + e.getMessage(), true);
            return false;
        }
    }

    private void runCompileAction(String action) {
        ScriptManager mgr = manager();
        if (mgr == null || selectedId.isEmpty()) return;
        if (isDirty() && !saveCurrent()) return;
        try {
            activeJob = mgr.submit(selectedId, action);
            consoleTab = ConsoleTab.DIAGNOSTICS;
            consoleScroll = consoleTargetScroll = 0f;
            refreshStatus();
        } catch (Exception e) {
            showToast("提交任务失败: " + e.getMessage(), true);
        }
    }

    private void unloadSelected() {
        ScriptManager mgr = manager();
        if (mgr == null || selectedId.isEmpty()) return;
        try {
            mgr.unload(selectedId);
            showToast("脚本 " + selectedId + " 已卸载。", false);
            refreshStatus();
        } catch (Exception e) {
            showToast("卸载失败: " + e.getMessage(), true);
        }
    }

    private void createFromTemplate() {
        ScriptManager mgr = manager();
        if (mgr == null) return;
        String rawId = createIdInput.trim();
        if (rawId.isEmpty()) return;
        try {
            String validId = ScriptFiles.id(rawId);
            String tplSource = ScriptReference.read("examples/" + selectedTemplate + ".java");
            mgr.files().write(validId, tplSource, "");
            createIdInput = "";
            focusField = FocusField.NONE;
            refreshStatus();
            loadScriptIntoEditor(validId);
            showToast("已从模板 " + selectedTemplate + " 创建 " + validId + ".java", false);
        } catch (Exception e) {
            showToast("创建失败: " + e.getMessage(), true);
        }
    }

    private void deleteCurrentSource() {
        ScriptManager mgr = manager();
        if (mgr == null || selectedId.isEmpty() || diskHash.isEmpty()) return;
        try {
            String target = selectedId;
            mgr.files().delete(target, diskHash);
            diskHash = "";
            savedSource = "";
            replaceEditorDocument("");
            refreshStatus();
            if (scripts.stream().noneMatch(s -> s.id().equals(target))) {
                selectedId = "";
            }
            showToast("已删除 " + target + ".java 源码。", false);
        } catch (Exception e) {
            showToast("删除失败: " + e.getMessage(), true);
        }
    }

    private void cancelActiveJob() {
        ScriptManager mgr = manager();
        if (mgr == null || activeJob == null) return;
        try {
            mgr.cancel(activeJob.id);
            showToast("已取消编译任务", false);
        } catch (Exception e) {
            showToast(e.getMessage(), true);
        }
    }

    private void pollLogs() {
        ScriptManager mgr = manager();
        if (mgr == null || selectedId.isEmpty()) return;
        try {
            JsonObject res = mgr.log().read(selectedId, logCursor, 100);
            JsonArray arr = res.getAsJsonArray("entries");
            if (arr != null && !arr.isEmpty()) {
                for (JsonElement el : arr) {
                    JsonObject o = el.getAsJsonObject();
                    logs.add(new LogItem(
                            o.has("sequence") ? o.get("sequence").getAsLong() : 0L,
                            str(o, "level"),
                            o.has("line") ? o.get("line").getAsInt() : 0,
                            str(o, "message")
                    ));
                }
                while (logs.size() > 200) logs.removeFirst();
            }
            if (res.has("nextCursor")) {
                logCursor = res.get("nextCursor").getAsLong();
            }
        } catch (Exception ignored) {
        }
    }

    private void runApiSearch(String query) {
        try {
            JsonArray arr = ScriptReference.search(query == null ? "" : query, 50);
            List<ApiEntry> list = new ArrayList<>();
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                list.add(new ApiEntry(str(o, "owner"), str(o, "signature")));
            }
            apiResults = list;
            consoleScroll = consoleTargetScroll = 0f;
        } catch (Exception e) {
            showToast("API 查询失败: " + e.getMessage(), true);
        }
    }

    private void openDocsInBrowser() {
        try {
            WebUiRuntime.getInstance().openScriptDocsInBrowser();
            showToast("已在系统浏览器中打开脚本文档", false);
        } catch (Exception e) {
            showToast("无法打开脚本文档: " + e.getMessage(), true);
        }
    }

    private void openScriptsFolder() {
        ScriptManager mgr = manager();
        if (mgr == null) return;
        try {
            Util.getOperatingSystem().open(mgr.files().root().toFile());
            showToast("已打开脚本目录", false);
        } catch (Exception e) {
            showToast("无法打开目录: " + e.getMessage(), true);
        }
    }

    private void switchConsoleTab(ConsoleTab tab) {
        consoleTab = tab;
        consoleScroll = consoleTargetScroll = 0f;
    }

    private List<ScriptEntry> getFilteredScripts() {
        String q = scriptFilter.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return scripts;
        return scripts.stream().filter(s -> s.id().toLowerCase(Locale.ROOT).contains(q)).toList();
    }

    private void showToast(String message, boolean error) {
        toastText = (error ? "! " : "✓ ") + message;
        toastError = error;
        toastAt = System.currentTimeMillis();
    }

    // ---- Clip, Hit, Animation & Static Helpers ------------------------------------------------

    private boolean hover(float x, float y, float w, float h) {
        if (!recordingOverlay && (modalKind != ModalKind.NONE || templateMenuOpen)) return false;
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

    public static String jobStateLabel(String state) {
        if (state == null) return "";
        return switch (state) {
            case "queued" -> "排队中";
            case "compiling" -> "编译中";
            case "applying" -> "应用中";
            case "checked" -> "检查通过";
            case "loaded" -> "已加载";
            case "failed" -> "失败";
            case "cancelled" -> "已取消";
            default -> state;
        };
    }

    private static String shortHash(String hash) {
        return hash == null ? "" : (hash.length() <= 10 ? hash : hash.substring(0, 10));
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }

    private static String leadingSpaces(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) i++;
        return line.substring(0, i);
    }

    private static int wordStartBefore(String s, int col) {
        int i = col;
        while (i > 0 && Character.isWhitespace(s.charAt(i - 1))) i--;
        while (i > 0 && !Character.isWhitespace(s.charAt(i - 1))) i--;
        return i;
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

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float easeOutCubic(float t) {
        float inv = 1f - clamp(t, 0f, 1f);
        return 1f - inv * inv * inv;
    }
}
