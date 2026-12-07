package cn.omix.ui.agent;

import cn.omix.Client;
import cn.omix.ui.agent.harness.HarnessMarkdown;
import cn.omix.ui.agent.harness.HarnessMarkdown.Block;
import cn.omix.ui.agent.harness.HarnessMarkdown.BlockKind;
import cn.omix.ui.agent.harness.HarnessMarkdown.CodeToken;
import cn.omix.ui.agent.harness.HarnessMarkdown.InlineSpan;
import cn.omix.ui.agent.harness.HarnessMarkdown.PlanTask;
import cn.omix.ui.agent.harness.HarnessMarkdown.TurnGroup;
import cn.omix.ui.agent.harness.HarnessNvg;
import cn.omix.ui.agent.harness.HarnessPanels;
import cn.omix.ui.agent.harness.HarnessPrefs;
import cn.omix.ui.agent.harness.HarnessPrefs.AccessMode;
import cn.omix.ui.agent.harness.HarnessPrefs.Appearance;
import cn.omix.ui.agent.harness.HarnessPrefs.PresetMode;
import cn.omix.ui.agent.harness.HarnessTheme;
import cn.omix.ui.agent.harness.HarnessWorkspaceModel;
import cn.omix.ui.agent.render.AgentIcons;
import cn.omix.util.ai.agent.AgentBackend;
import cn.omix.util.ai.agent.AgentBackendState;
import cn.omix.util.ai.agent.AgentBackendType;
import cn.omix.util.ai.agent.AgentFrontendType;
import cn.omix.util.ai.agent.AgentHub;
import cn.omix.util.ai.agent.AgentMessage;
import cn.omix.util.ai.agent.AgentModelOption;
import cn.omix.util.ai.agent.AgentSessionInfo;
import cn.omix.util.ai.agent.HarnessAgentBackend;
import cn.omix.util.ai.codex.CodexAgentBackend;
import cn.omix.util.opai.render.NanoGui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.lwjgl.nanovg.NanoVG.*;

/**
 * 1:1 native NanoVG replica of the DeepSeek Harness desktop/web interface, decoupled from CEF
 * and connected to Omix's {@link AgentHub} ({@link AgentBackendType#HARNESS} or {@link AgentBackendType#CODEX}).
 */
public class HarnessAgentScreen extends Screen implements NanoGui {
    public enum MainPage {
        CONVERSATION,
        PLUGINS,
        AUTOMATIONS
    }

    public enum ConvTab {
        CHAT,
        TRAJECTORY
    }

    public enum RightTab {
        START,
        FILES,
        SCRIPTS,
        TOOLS,
        PREVIEW
    }

    public enum Popover {
        NONE,
        MODEL_ROOT,
        MODEL_LIST,
        EFFORT_LIST,
        ACCESS_MODE,
        PRESET_MODE,
        WORKSPACE_MENU,
        PLUS_MENU,
        SIDEBAR_MORE_GLOBAL,
        SIDEBAR_FOOTER_MORE,
        SESSION_HEADER_MORE
    }

    private static final float SIDEBAR_EXPANDED_W = 280f;
    private static final float SIDEBAR_RAIL_W = 52f;
    private static final float RIGHT_PANEL_W = 420f;
    private static final int MAX_INPUT_LEN = 4000;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private static final String[][] SLASH_COMMANDS = {
            {"/inspect", "检查当前玩家坐标、生命值、背包物品与世界环境"},
            {"/scripts", "列出 Workspace/scripts 下所有 Java 脚本及其编译加载状态"},
            {"/packets", "抓取最近的 Minecraft 协议数据包并分析异常收发"},
            {"/tools", "列出当前后端已注册的所有游戏桥接与脚本工具"},
            {"/new-script", "在 Workspace/scripts 中编写并热加载一个新的 Java 脚本"},
            {"/fix", "排查最近一次脚本编译或运行错误并给出修复代码"}
    };

    public final AgentHub hub;
    public final HarnessPrefs prefs;
    public final HarnessWorkspaceModel workspaceModel;

    // Logical CSS viewport & transform
    public float W = 1380f;
    public float H = 860f;
    private float panelGuiX, panelGuiY, panelGuiW, panelGuiH, uiScale = 1f;
    private boolean fullscreen = false;

    // Lifecycle & animation
    private float openProgress = 0f;
    private boolean closing = false;
    private long lastFrameNs = 0L;
    public float dt = 1f / 60f;
    public float alpha = 1f;
    private int frameCounter = 0;
    private final Map<String, float[]> anims = new HashMap<>();

    // Navigation & layout states
    public MainPage page = MainPage.CONVERSATION;
    public ConvTab convTab = ConvTab.CHAT;
    public boolean rightPanelOpen = false;
    public RightTab rightTab = RightTab.START;
    public Popover popover = Popover.NONE;
    public float popoverAnchorX, popoverAnchorY;

    // Settings Modal state (rendered by HarnessPanels)
    public boolean settingsOpen = false;
    public int settingsCategory = 0; // 0:通用设置, 1:模型, 2:插件管理, 3:Agent预设, 4:后端与连接
    public float settingsScroll = 0f, settingsTargetScroll = 0f, settingsMaxScroll = 0f;
    public String editingProviderId = null;
    public boolean addingProvider = false;
    public int activeModalField = -1;
    public String modalField0 = ""; // providerId or apiKey
    public String modalField1 = ""; // baseUrl
    public String modalField2 = ""; // modelId / protocol
    public String modalProtocol = "openai-completions";

    // Sidebar & Workspace tree states
    private boolean workspaceFolderOpen = true;
    private boolean archivedFolderOpen = false;
    private boolean sessionSearchActive = false;
    private String sessionSearchQuery = "";

    // Secondary views scroll & filters (used by HarnessPanels)
    public float pageScroll = 0f, pageTargetScroll = 0f, pageMaxScroll = 0f;
    public float rightScroll = 0f, rightTargetScroll = 0f, rightMaxScroll = 0f;
    public int automationFilter = 0; // 0:已开启, 1:已暂停, 2:已结束, 3:全部
    public String secondarySearchQuery = "";
    public boolean secondarySearchFocused = false;
    public final Set<String> experimentalPlugins = new HashSet<>(Set.of("auto_review", "worktree"));

    // Chat stream states
    private float chatScroll = 0f, chatTargetScroll = 0f, chatMaxScroll = 0f;
    private boolean chatFollow = true;
    private final Set<String> toggledAccordions = new HashSet<>();
    private final Set<Integer> likedTurns = new HashSet<>();
    private final Set<Integer> dislikedTurns = new HashSet<>();
    private boolean taskDrawerExpanded = false;
    private final String openTimeLabel = LocalTime.now().format(TIME_FMT);

    // Composer & input states
    public String input = "";
    private boolean composerFocused = true;
    private String renameSessionId = null;
    private List<String> completions = List.of();
    private int completionIndex = 0;
    private long lastTypedAt = System.currentTimeMillis();

    // Toast notification
    private String toastText = "";
    private boolean toastError = false;
    private long toastAt = 0L;

    // Per-frame pointer, clip stack & hit regions
    public float mouseX = -1f, mouseY = -1f;
    private final List<HitRegion> hits = new ArrayList<>();
    private final List<HitRegion> overlayHits = new ArrayList<>();
    private boolean recordingOverlay = false;
    private final Deque<float[]> clipStack = new ArrayDeque<>();
    private float clipX0 = -1e6f, clipY0 = -1e6f, clipX1 = 1e6f, clipY1 = 1e6f;

    public record HitRegion(float x, float y, float w, float h, Runnable onLeft, Runnable onRight) {
        public boolean contains(float px, float py) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }
    }

    public HarnessAgentScreen(AgentHub hub) {
        super(Text.literal("Omix Agent · DeepSeek Harness"));
        this.hub = hub;
        this.prefs = HarnessPrefs.loadDefault();
        this.workspaceModel = new HarnessWorkspaceModel();
        if (hub != null) {
            hub.activeBackend().ensureLoaded();
        }
    }

    public AgentBackend backend() {
        return hub.activeBackend();
    }

    public HarnessAgentBackend harnessBackend() {
        return hub.harnessBackend();
    }

    public CodexAgentBackend codexBackend() {
        return hub.codexBackend();
    }

    public HarnessTheme theme() {
        return prefs.theme();
    }

    @Override
    protected void init() {
        super.init();
        releaseMovementKeys();
    }

    @Override
    public void tick() {
        super.tick();
        releaseMovementKeys();
        if (hub != null) {
            String notice = backend().pollFinishedNotice();
            if (notice != null && !notice.isBlank()) {
                if (notice.contains("出错")) showToastError(notice);
                else showToast(notice);
            }
        }
    }

    private static void releaseMovementKeys() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.options == null) return;
        mc.options.forwardKey.setPressed(false);
        mc.options.backKey.setPressed(false);
        mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);
        mc.options.jumpKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
        mc.options.sprintKey.setPressed(false);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void close() {
        closing = true;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // Keep GUI stratum alive so MixinOpaiGuiRenderer runs OpaiRuntime.renderScreen() -> renderNano().
        context.fill(0, 0, width, height, 0x00000000);
    }

    @Override
    public void render(DrawContext context, int guiMouseX, int guiMouseY, float delta) {
        updateViewportLayout();
        this.mouseX = toLogicalX(guiMouseX);
        this.mouseY = toLogicalY(guiMouseY);
    }

    private void updateViewportLayout() {
        if (client == null || client.getWindow() == null) return;
        int guiW = Math.max(1, client.getWindow().getScaledWidth());
        int guiH = Math.max(1, client.getWindow().getScaledHeight());
        int fbW = Math.max(1, client.getWindow().getFramebufferWidth());
        int fbH = Math.max(1, client.getWindow().getFramebufferHeight());

        if (fullscreen) {
            panelGuiX = 0f;
            panelGuiY = 0f;
            panelGuiW = guiW;
            panelGuiH = guiH;
        } else {
            boolean compact = fbW < 1280 || fbH < 720;
            float wr = compact ? 0.94f : 0.86f;
            float hr = compact ? 0.92f : 0.86f;
            panelGuiW = Math.max(200f, Math.round(guiW * wr));
            panelGuiH = Math.max(150f, Math.round(guiH * hr));
            panelGuiX = Math.round((guiW - panelGuiW) * 0.5f);
            panelGuiY = Math.round((guiH - panelGuiH) * 0.5f);
        }

        float aspect = Math.max(1.22f, Math.min(2.15f, panelGuiW / Math.max(1f, panelGuiH)));
        H = 850f;
        W = Math.round(H * aspect);
        uiScale = panelGuiH / H;
    }

    private float toLogicalX(double guiX) {
        return (float) ((guiX - panelGuiX) / Math.max(1e-4f, uiScale));
    }

    private float toLogicalY(double guiY) {
        return (float) ((guiY - panelGuiY) / Math.max(1e-4f, uiScale));
    }

    // ---- NanoVG main frame --------------------------------------------------------------------

    @Override
    public void renderNano() {
        if (hub == null || client == null) return;
        long now = System.nanoTime();
        dt = lastFrameNs == 0L ? (1f / 60f) : Math.min(0.1f, (now - lastFrameNs) / 1.0e9f);
        lastFrameNs = now;
        frameCounter++;

        openProgress = approach(openProgress, closing ? 0f : 1f, closing ? 22f : 14f);
        if (closing && openProgress < 0.015f) {
            client.setScreen(null);
            return;
        }
        alpha = easeOutCubic(openProgress);
        updateViewportLayout();

        hits.clear();
        overlayHits.clear();
        clipStack.clear();
        clipX0 = 0f;
        clipY0 = 0f;
        clipX1 = W;
        clipY1 = H;

        chatScroll = approach(chatScroll, chatTargetScroll, 18f);
        pageScroll = approach(pageScroll, pageTargetScroll, 18f);
        rightScroll = approach(rightScroll, rightTargetScroll, 18f);
        settingsScroll = approach(settingsScroll, settingsTargetScroll, 18f);

        long vg = HarnessNvg.vg();
        int guiW = client.getWindow().getScaledWidth();
        int guiH = client.getWindow().getScaledHeight();

        // Screen dim backdrop outside panel
        if (!fullscreen) {
            HarnessNvg.rect(0, 0, guiW, guiH, HarnessNvg.fade(0x78000000, alpha));
        }

        nvgSave(vg);
        nvgGlobalAlpha(vg, alpha);
        float zoom = 0.972f + 0.028f * alpha;
        float cx = panelGuiX + panelGuiW * 0.5f;
        float cy = panelGuiY + panelGuiH * 0.5f + (1f - alpha) * 10f;
        nvgTranslate(vg, cx, cy);
        nvgScale(vg, uiScale * zoom, uiScale * zoom);
        nvgTranslate(vg, -W * 0.5f, -H * 0.5f);

        drawHarnessWindow();

        nvgRestore(vg);
    }

    private void drawHarnessWindow() {
        HarnessTheme t = theme();
        float winRadius = fullscreen ? 0f : 18f;

        if (!fullscreen) {
            HarnessNvg.dropShadow(0, 0, W, H, winRadius, 36f, 12f, 0x88000000);
        }
        HarnessNvg.roundedRect(0, 0, W, H, winRadius, t.bgBase);

        pushClip(0, 0, W, H);

        // Auto-collapse sidebar to icon rail when right panel is open on narrower widths (exact Harness behavior!)
        boolean wantExpanded = prefs.sidebarExpanded() && !(rightPanelOpen && W < 1320f);
        float sideAnim = anim("sidebar", wantExpanded ? 1f : 0f, 16f);
        float sideW = Math.round(SIDEBAR_RAIL_W + (SIDEBAR_EXPANDED_W - SIDEBAR_RAIL_W) * sideAnim);

        float rightAnim = anim("rightPanel", rightPanelOpen ? 1f : 0f, 16f);
        float rightW = Math.round(RIGHT_PANEL_W * rightAnim);
        float mainX = sideW;
        float mainW = Math.max(360f, W - sideW - rightW);

        // 1. Left Sidebar
        drawSidebar(0, 0, sideW, H, sideAnim > 0.55f);
        HarnessNvg.rect(sideW - 1f, 0, 1f, H, t.borderL2);

        // 2. Main Center Column
        pushClip(mainX, 0, mainW, H);
        switch (page) {
            case PLUGINS -> HarnessPanels.drawPluginsPage(this, mainX, 0, mainW, H);
            case AUTOMATIONS -> HarnessPanels.drawAutomationsPage(this, mainX, 0, mainW, H);
            case CONVERSATION -> drawConversationOrHome(mainX, 0, mainW, H);
        }
        popClip();

        // 3. Right DockKit Panel
        if (rightW > 2f) {
            float rx = W - rightW;
            HarnessNvg.rect(rx, 0, rightW, H, t.bgBase);
            HarnessNvg.rect(rx, 0, 1f, H, t.borderL2);
            pushClip(rx, 0, rightW, H);
            HarnessPanels.drawRightPanel(this, rx, 0, RIGHT_PANEL_W, H);
            popClip();
        }

        // 4. Floating Omix Multi-Frontend / Multi-Backend Switcher Bar (top-right, matching client.js)
        drawOmixSwitcherBar();

        // 5. Overlays: Active Popovers & Settings Modal & Toast
        recordingOverlay = true;
        if (popover != Popover.NONE) {
            drawActivePopover();
        }
        if (settingsOpen) {
            HarnessPanels.drawSettingsModal(this);
        }
        recordingOverlay = false;

        drawToast();

        popClip();

        if (!fullscreen) {
            HarnessNvg.strokeRoundedRect(0, 0, W, H, winRadius, 1f, t.borderL3);
        }
    }

    // ---- 1. Left Sidebar (280px expanded / 52px collapsed icon rail) --------------------------

    private void drawSidebar(float x, float y, float w, float h, boolean expanded) {
        HarnessTheme t = theme();
        HarnessNvg.rect(x, y, w, h, t.sidebarFill);
        pushClip(x, y, w, h);

        if (!expanded) {
            // Collapsed Icon Rail (exact match to screenshot 05c!)
            float cx = x + w * 0.5f;
            boolean logoHover = hover(x + 8, 12, 36, 32);
            if (logoHover) HarnessNvg.roundedRect(x + 8, 12, 36, 32, 10f, t.sidebarHover);
            HarnessNvg.drawWhaleLogo(cx - 11.5f, 20f, 23f, t.brandPrimary);
            hit(x + 8, 12, 36, 32, () -> prefs.setSidebarExpanded(true), null);

            railIconBtn(cx, 66f, AgentIcons.CIRCLE_PLUS, false, this::startNewSession);
            railIconBtn(cx, 110f, AgentIcons.BLOCKS, page == MainPage.PLUGINS, () -> setMainPage(MainPage.PLUGINS));
            railIconBtn(cx, 150f, AgentIcons.CALENDAR_CLOCK, page == MainPage.AUTOMATIONS, () -> setMainPage(MainPage.AUTOMATIONS));
            railIconBtn(cx, 190f, AgentIcons.LAYOUT_GRID, popover == Popover.SIDEBAR_MORE_GLOBAL,
                    () -> togglePopover(Popover.SIDEBAR_MORE_GLOBAL, x + w + 6f, 176f));
            railIconBtn(cx, 234f, AgentIcons.SQUARE_PLUS, false, this::startNewSession);
            railIconBtn(cx, 274f, AgentIcons.SEARCH, false, () -> {
                prefs.setSidebarExpanded(true);
                sessionSearchActive = true;
            });

            railIconBtn(cx, h - 26f, AgentIcons.ELLIPSIS, popover == Popover.SIDEBAR_FOOTER_MORE,
                    () -> togglePopover(Popover.SIDEBAR_FOOTER_MORE, x + w + 6f, h - 168f));
            popClip();
            return;
        }

        // Header: Official DeepSeek Whale + deepseek + HARNESS badge + Collapse button
        HarnessNvg.drawBrandHeader(x + 16f, y + 16f, 23f, t.brandPrimary, t.brandInverted);
        iconBtn(x + w - 38f, y + 14f, 28f, 28f, AgentIcons.PANEL_LEFT, 15f, t.textTertiary,
                () -> prefs.setSidebarExpanded(false));

        // Primary CTA: "+ 新会话" pill button (256 x 38, rx=12)
        float ctaX = x + 12f, ctaY = y + 58f, ctaW = w - 24f, ctaH = 38f;
        boolean ctaHover = hover(ctaX, ctaY, ctaW, ctaH);
        HarnessNvg.roundedRect(ctaX, ctaY, ctaW, ctaH, 12f, ctaHover ? t.newChatHover : t.newChatFill);
        if (!t.dark) {
            HarnessNvg.strokeRoundedRect(ctaX, ctaY, ctaW, ctaH, 12f, 1f, t.borderL2);
        }
        String ctaLabel = "新会话";
        float labelW = HarnessNvg.textWidth(HarnessNvg.medium(), ctaLabel, 14f);
        float groupX = ctaX + (ctaW - (18f + labelW)) * 0.5f;
        HarnessNvg.drawIcon(AgentIcons.CIRCLE_PLUS, groupX + 6f, ctaY + ctaH * 0.5f, 15f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.medium(), ctaLabel, groupX + 20f, ctaY + ctaH * 0.5f, 14f, t.textPrimary);
        if (ctaHover || !t.dark) {
            HarnessNvg.textRight(HarnessNvg.regular(), "⌘N", ctaX + ctaW - 12f, ctaY + ctaH * 0.5f, 11.5f, t.textCaption);
        }
        hit(ctaX, ctaY, ctaW, ctaH, this::startNewSession, null);

        // Global Panel nav items: 插件 / 自动化任务 / 更多
        float ny = y + 112f;
        sidebarNavRow(x + 8f, ny, w - 16f, AgentIcons.BLOCKS, "插件", page == MainPage.PLUGINS,
                () -> setMainPage(MainPage.PLUGINS), null);
        ny += 36f;
        sidebarNavRow(x + 8f, ny, w - 16f, AgentIcons.CALENDAR_CLOCK, "自动化任务", page == MainPage.AUTOMATIONS,
                () -> setMainPage(MainPage.AUTOMATIONS), null);
        ny += 36f;
        sidebarNavRow(x + 8f, ny, w - 16f, AgentIcons.LAYOUT_GRID, "更多", popover == Popover.SIDEBAR_MORE_GLOBAL,
                () -> togglePopover(Popover.SIDEBAR_MORE_GLOBAL, x + 16f, y + 222f), null);

        // Workspace Section Header: "工作区" + search / filter / add icons
        float wy = y + 234f;
        HarnessNvg.text(HarnessNvg.medium(), "工作区", x + 18f, wy + 14f, 12.5f, t.textTertiary);
        iconBtn(x + w - 92f, wy, 26f, 26f, AgentIcons.SEARCH, 14f,
                sessionSearchActive ? t.accent : t.textTertiary, () -> {
                    sessionSearchActive = !sessionSearchActive;
                    if (!sessionSearchActive) sessionSearchQuery = "";
                });
        iconBtn(x + w - 64f, wy, 26f, 26f, AgentIcons.SLIDERS, 14f,
                prefs.showArchivedSessions() ? t.accent : t.textTertiary, () -> {
                    prefs.setShowArchivedSessions(!prefs.showArchivedSessions());
                    showToast(prefs.showArchivedSessions() ? "已显示归档会话" : "已隐藏归档会话");
                });
        iconBtn(x + w - 36f, wy, 26f, 26f, AgentIcons.SQUARE_PLUS, 14f, t.textTertiary, this::startNewSession);

        float treeTop = wy + 32f;
        if (sessionSearchActive) {
            float sx = x + 12f, sw = w - 24f, sh = 30f;
            HarnessNvg.roundedRect(sx, treeTop, sw, sh, 9f, t.layer2);
            HarnessNvg.strokeRoundedRect(sx, treeTop, sw, sh, 9f, 1f, t.accent);
            HarnessNvg.drawIcon(AgentIcons.SEARCH, sx + 14f, treeTop + sh * 0.5f, 13f, t.textTertiary);
            String shown = sessionSearchQuery.isEmpty() ? "搜索会话标题…" : sessionSearchQuery;
            HarnessNvg.text(HarnessNvg.regular(),
                    HarnessNvg.ellipsize(HarnessNvg.regular(), shown, 12.5f, sw - 46f),
                    sx + 28f, treeTop + sh * 0.5f, 12.5f,
                    sessionSearchQuery.isEmpty() ? t.textCaption : t.textPrimary);
            if (!sessionSearchQuery.isEmpty()) {
                iconBtn(sx + sw - 24f, treeTop + 3f, 22f, 24f, AgentIcons.X, 12f, t.textTertiary,
                        () -> sessionSearchQuery = "");
            }
            treeTop += 36f;
        }

        // Workspace Folder & Session List
        float footerTop = h - 48f;
        pushClip(x, treeTop, w, Math.max(20f, footerTop - treeTop));

        float sy = treeTop + 2f;
        boolean wsHover = hover(x + 8f, sy, w - 16f, 32f);
        if (wsHover) HarnessNvg.roundedRect(x + 8f, sy, w - 16f, 32f, 10f, t.sidebarHover);
        HarnessNvg.drawIcon(workspaceFolderOpen ? AgentIcons.FOLDER_OPEN : AgentIcons.FOLDER,
                x + 25f, sy + 16f, 15f, t.folderBlue);
        HarnessNvg.text(HarnessNvg.medium(), "Workspace", x + 41f, sy + 16f, 13.5f, t.textPrimary);
        hit(x + 8f, sy, w - 16f, 32f, () -> workspaceFolderOpen = !workspaceFolderOpen, null);
        sy += 35f;

        if (workspaceFolderOpen) {
            AgentBackend active = backend();
            String currentSid = active.currentSessionId();
            String q = sessionSearchQuery.trim().toLowerCase(Locale.ROOT);

            // Show "新会话" virtual active row when in a fresh unsaved session
            if ((currentSid == null || currentSid.isBlank()) && active.messages().isEmpty() && q.isEmpty()) {
                boolean activeNew = page == MainPage.CONVERSATION;
                HarnessNvg.roundedRect(x + 8f, sy, w - 16f, 32f, 10f,
                        activeNew ? t.sidebarActive : (hover(x + 8f, sy, w - 16f, 32f) ? t.sidebarHover : 0));
                HarnessNvg.text(HarnessNvg.regular(), "新会话", x + 41f, sy + 16f, 13.5f, t.textPrimary);
                hit(x + 8f, sy, w - 16f, 32f, () -> setMainPage(MainPage.CONVERSATION), null);
                sy += 34f;
            }

            // Active sessions (pinned first)
            List<AgentSessionInfo> ordered = new ArrayList<>();
            for (AgentSessionInfo s : active.sessions()) {
                if (prefs.isPinned(s.id())) ordered.add(s);
            }
            for (AgentSessionInfo s : active.sessions()) {
                if (!prefs.isPinned(s.id())) ordered.add(s);
            }

            for (AgentSessionInfo session : ordered) {
                if (sy > footerTop) break;
                if (!q.isEmpty() && !session.title().toLowerCase(Locale.ROOT).contains(q)) continue;
                sy = drawSessionRow(x, sy, w, session, false, currentSid);
            }

            // Archived sessions when toggled on
            List<AgentSessionInfo> archived = active.archivedSessions();
            if (prefs.showArchivedSessions() && !archived.isEmpty() && sy < footerTop - 20f) {
                sy += 6f;
                boolean archHover = hover(x + 8f, sy, w - 16f, 28f);
                if (archHover) HarnessNvg.roundedRect(x + 8f, sy, w - 16f, 28f, 8f, t.sidebarHover);
                HarnessNvg.drawIcon(archivedFolderOpen ? AgentIcons.CHEVRON_DOWN : AgentIcons.CHEVRON_RIGHT,
                        x + 25f, sy + 14f, 13f, t.textCaption);
                HarnessNvg.text(HarnessNvg.medium(), "已归档 (" + archived.size() + ")",
                        x + 41f, sy + 14f, 12.5f, t.textTertiary);
                hit(x + 8f, sy, w - 16f, 28f, () -> archivedFolderOpen = !archivedFolderOpen, null);
                sy += 30f;
                if (archivedFolderOpen) {
                    for (AgentSessionInfo session : archived) {
                        if (sy > footerTop) break;
                        if (!q.isEmpty() && !session.title().toLowerCase(Locale.ROOT).contains(q)) continue;
                        sy = drawSessionRow(x, sy, w, session, true, currentSid);
                    }
                }
            }
        }
        popClip();

        // Footer: "... 更多"
        float fy = h - 42f;
        boolean fHover = hover(x + 8f, fy, w - 16f, 34f) || popover == Popover.SIDEBAR_FOOTER_MORE;
        if (fHover) HarnessNvg.roundedRect(x + 8f, fy, w - 16f, 34f, 10f, t.sidebarHover);
        HarnessNvg.drawIcon(AgentIcons.ELLIPSIS, x + 25f, fy + 17f, 15f, t.textSecondary);
        HarnessNvg.text(HarnessNvg.medium(), "更多", x + 42f, fy + 17f, 13.5f, t.textSecondary);
        hit(x + 8f, fy, w - 16f, 34f,
                () -> togglePopover(Popover.SIDEBAR_FOOTER_MORE, x + 12f, h - 188f), null);

        popClip();
    }

    private float drawSessionRow(float x, float sy, float w, AgentSessionInfo session, boolean archived, String currentSid) {
        HarnessTheme t = theme();
        float rx = x + 8f, rw = w - 16f, rh = 32f;
        boolean selected = !archived && page == MainPage.CONVERSATION && session.id().equals(currentSid);
        boolean rowHover = hover(rx, sy, rw, rh);

        if (selected || rowHover) {
            HarnessNvg.roundedRect(rx, sy, rw, rh, 10f, selected ? t.sidebarActive : t.sidebarHover);
        }

        float textLeft = x + 41f;
        if (session.running()) {
            HarnessNvg.spinner(x + 26f, sy + 16f, 5.5f, 1.6f, t.borderL3, t.accent);
        } else if (prefs.isPinned(session.id())) {
            HarnessNvg.circle(x + 26f, sy + 16f, 2.5f, t.accent);
        }

        if (rowHover) {
            // Hover quick actions (rename / archive or unarchive / pin) matching screenshot 10!
            float maxLabelW = rw - 102f;
            String title = HarnessNvg.ellipsize(HarnessNvg.regular(), session.title(), 13.5f, maxLabelW);
            HarnessNvg.text(HarnessNvg.regular(), title, textLeft, sy + 16f, 13.5f,
                    archived ? t.textTertiary : t.textPrimary);

            float ax = rx + rw - 64f;
            if (archived) {
                iconBtn(ax + 34f, sy + 4f, 24f, 24f, AgentIcons.ROTATE_CCW, 13f, t.accent, () -> {
                    String msg = backend().unarchiveSession(session.id());
                    showToast(msg);
                });
            } else {
                iconBtn(ax, sy + 4f, 20f, 24f, AgentIcons.SQUARE_PEN, 12.5f, t.textTertiary,
                        () -> beginRenameSession(session.id(), session.title()));
                iconBtn(ax + 21f, sy + 4f, 20f, 24f, AgentIcons.SAVE, 12.5f, t.textTertiary, () -> {
                    String res = backend().archiveSession(session.id());
                    showToast(res);
                });
                iconBtn(ax + 42f, sy + 4f, 20f, 24f, AgentIcons.CIRCLE_CHECK, 12.5f,
                        prefs.isPinned(session.id()) ? t.accent : t.textTertiary, () -> {
                            prefs.togglePin(session.id());
                            showToast(prefs.isPinned(session.id()) ? "已置顶会话" : "已取消置顶");
                        });
            }
        } else {
            String ageStr = archived ? "已归档" : formatRelativeAge(session.updatedAt());
            float ageW = HarnessNvg.textWidth(HarnessNvg.regular(), ageStr, 11.5f);
            String title = HarnessNvg.ellipsize(HarnessNvg.regular(), session.title(), 13.5f, rw - 52f - ageW);
            HarnessNvg.text(HarnessNvg.regular(), title, textLeft, sy + 16f, 13.5f,
                    archived ? t.textTertiary : t.textPrimary);
            HarnessNvg.textRight(HarnessNvg.regular(), ageStr, rx + rw - 10f, sy + 16f, 11.5f, t.textCaption);
        }

        hit(rx, sy, rw - (rowHover ? 68f : 0f), rh, () -> {
            if (archived) {
                String res = backend().unarchiveSession(session.id());
                showToast(res);
                if (res.startsWith("已恢复")) {
                    backend().openSession(session.id());
                    setMainPage(MainPage.CONVERSATION);
                    chatFollow = true;
                }
            } else {
                renameSessionId = null;
                backend().openSession(session.id());
                setMainPage(MainPage.CONVERSATION);
                chatFollow = true;
            }
        }, () -> {
            if (!archived) beginRenameSession(session.id(), session.title());
        });

        return sy + 34f;
    }

    private void sidebarNavRow(float x, float y, float w, char icon, String label, boolean active,
                               Runnable onLeft, Runnable onRight) {
        HarnessTheme t = theme();
        float h = 32f;
        boolean hovered = hover(x, y, w, h);
        if (active || hovered) {
            HarnessNvg.roundedRect(x, y, w, h, 10f, active ? t.sidebarActive : t.sidebarHover);
        }
        HarnessNvg.drawIcon(icon, x + 17f, y + h * 0.5f, 15f, active ? t.textPrimary : t.textSecondary);
        HarnessNvg.text(HarnessNvg.regular(), label, x + 33f, y + h * 0.5f, 13.5f,
                active ? t.textPrimary : t.textSecondary);
        hit(x, y, w, h, onLeft, onRight);
    }

    private void railIconBtn(float cx, float cy, char icon, boolean active, Runnable action) {
        HarnessTheme t = theme();
        float x = cx - 18f, y = cy - 17f, w = 36f, h = 34f;
        boolean hovered = hover(x, y, w, h);
        if (active || hovered) {
            HarnessNvg.roundedRect(x, y, w, h, 10f, active ? t.sidebarActive : t.sidebarHover);
        }
        HarnessNvg.drawIcon(icon, cx, cy, 16f, active ? t.textPrimary : t.textSecondary);
        hit(x, y, w, h, action, null);
    }

    // ---- 2. Floating Top-Right Omix Multi-Frontend / Multi-Backend Bar ------------------------

    private void drawOmixSwitcherBar() {
        HarnessTheme t = theme();
        // Exact visual replica of plugin/agent-router/client.js floating pill bar
        String[][] backends = {{"harness", "Harness"}, {"codex", "Codex"}};
        String[][] frontends = {{"harness", "Harness"}, {"codex", "Codex"}, {"zcode", "ZCode"}};

        float padX = 9f;
        float gap = 5f;
        float barH = 28f;

        // Measure exact total width
        float totalW = padX * 2f;
        totalW += HarnessNvg.textWidth(HarnessNvg.medium(), "后端", 11f) + gap;
        for (String[] b : backends) {
            totalW += HarnessNvg.textWidth(HarnessNvg.medium(), b[1], 11f) + 14f + gap;
        }
        totalW += 5f; // divider
        totalW += HarnessNvg.textWidth(HarnessNvg.medium(), "界面", 11f) + gap;
        for (int i = 0; i < frontends.length; i++) {
            totalW += HarnessNvg.textWidth(HarnessNvg.medium(), frontends[i][1], 11f) + 14f
                    + (i + 1 < frontends.length ? gap : 0f);
        }

        // Leave space on far right for Right-Panel toggle & Window Close button
        float barX = W - totalW - 86f;
        float barY = 8f;

        HarnessNvg.dropShadow(barX, barY, totalW, barH, 10f, 14f, 4f, 0x50000000);
        HarnessNvg.roundedRect(barX, barY, totalW, barH, 10f, t.switcherBg);
        HarnessNvg.strokeRoundedRect(barX, barY, totalW, barH, 10f, 1f, t.switcherBorder);

        float cx = barX + padX;
        float cy = barY + barH * 0.5f;

        HarnessNvg.text(HarnessNvg.medium(), "后端", cx, cy, 11f, t.switcherLabel);
        cx += HarnessNvg.textWidth(HarnessNvg.medium(), "后端", 11f) + gap;

        for (String[] b : backends) {
            AgentBackendType type = AgentBackendType.parse(b[0]);
            boolean isAct = hub.activeBackendType() == type;
            float pw = HarnessNvg.textWidth(HarnessNvg.medium(), b[1], 11f) + 14f;
            float py = barY + 4f, ph = barH - 8f;
            boolean hov = hover(cx, py, pw, ph);
            HarnessNvg.roundedRect(cx, py, pw, ph, 6f,
                    isAct ? t.switcherPillActive : (hov ? t.switcherPillHover : t.switcherPillIdle));
            HarnessNvg.textCentered(isAct ? HarnessNvg.bold() : HarnessNvg.medium(), b[1],
                    cx + pw * 0.5f, cy, 11f, isAct ? t.switcherTextActive : t.switcherTextIdle);
            hit(cx, py, pw, ph, () -> switchBackend(type), null);
            cx += pw + gap;
        }

        HarnessNvg.rect(cx, barY + 7f, 1f, barH - 14f, 0x29FFFFFF);
        cx += 5f;

        HarnessNvg.text(HarnessNvg.medium(), "界面", cx, cy, 11f, t.switcherLabel);
        cx += HarnessNvg.textWidth(HarnessNvg.medium(), "界面", 11f) + gap;

        for (String[] f : frontends) {
            AgentFrontendType type = AgentFrontendType.parse(f[0]);
            boolean isAct = type == AgentFrontendType.HARNESS;
            float pw = HarnessNvg.textWidth(HarnessNvg.medium(), f[1], 11f) + 14f;
            float py = barY + 4f, ph = barH - 8f;
            boolean hov = hover(cx, py, pw, ph);
            HarnessNvg.roundedRect(cx, py, pw, ph, 6f,
                    isAct ? t.switcherPillActive : (hov ? t.switcherPillHover : t.switcherPillIdle));
            HarnessNvg.textCentered(isAct ? HarnessNvg.bold() : HarnessNvg.medium(), f[1],
                    cx + pw * 0.5f, cy, 11f, isAct ? t.switcherTextActive : t.switcherTextIdle);
            hit(cx, py, pw, ph, () -> {
                if (type != AgentFrontendType.HARNESS) hub.openFrontend(type);
            }, null);
            cx += pw + gap;
        }

        // Far top-right utility buttons: Right-Sidebar toggle & Fullscreen/Close
        iconBtn(W - 74f, 8f, 28f, 28f, AgentIcons.PANEL_RIGHT, 15f,
                rightPanelOpen ? t.accent : t.textTertiary, () -> rightPanelOpen = !rightPanelOpen);
        iconBtn(W - 42f, 8f, 28f, 28f, AgentIcons.X, 15f, t.textTertiary, this::close);
    }

    // ---- 3. Home & Conversation Main Area -----------------------------------------------------

    private void drawConversationOrHome(float x, float y, float w, float h) {
        List<AgentMessage> messages = backend().messages();
        String sid = backend().currentSessionId();
        boolean isHome = messages.isEmpty() && (sid == null || sid.isBlank());

        if (isHome) {
            drawHomeEmptyState(x, y, w, h);
        } else {
            drawActiveConversation(x, y, w, h, messages);
        }
    }

    private void drawHomeEmptyState(float x, float y, float w, float h) {
        HarnessTheme t = theme();

        // Status banner if backend is starting or unconfigured/failed
        drawBackendStatusHint(x, y + 48f, w);

        float compW = Math.min(w - 48f, Math.max(620f, Math.min(820f, w * 0.72f)));
        float compX = x + (w - compW) * 0.5f;
        float compH = computeComposerHeight(compW, true);
        float compY = y + h * 0.45f;

        // Centered Hero above composer: Whale mark + "探索未至之境" + "预览版" pill badge
        float heroY = compY - 76f;
        String heroTitle = "探索未至之境";
        float titleW = HarnessNvg.textWidth(HarnessNvg.bold(), heroTitle, 25f);
        float whaleW = 33f;
        float badgeW = 46f;
        float heroTotalW = whaleW + 12f + titleW + 10f + badgeW;
        float hx = x + (w - heroTotalW) * 0.5f;

        HarnessNvg.drawWhaleLogo(hx, heroY - 12f, whaleW, t.brandPrimary);
        HarnessNvg.text(HarnessNvg.bold(), heroTitle, hx + whaleW + 12f, heroY, 25f, t.textPrimary);

        float bx = hx + whaleW + 12f + titleW + 10f;
        HarnessNvg.roundedRect(bx, heroY - 11f, badgeW, 21f, 10.5f, t.previewBadgeBg);
        HarnessNvg.textCentered(HarnessNvg.medium(), "预览版", bx + badgeW * 0.5f, heroY - 0.5f, 11f, t.previewBadgeText);

        // Above-composer left-aligned dropdowns: [Folder] Workspace v   [Sliders] 标准模式 v
        float barY = compY - 34f;
        float wx = drawSmallDropdownTrigger(compX + 6f, barY, AgentIcons.FOLDER, "Workspace",
                popover == Popover.WORKSPACE_MENU,
                () -> togglePopover(Popover.WORKSPACE_MENU, compX + 6f, barY + 28f));
        drawSmallDropdownTrigger(wx + 12f, barY, AgentIcons.BLOCKS, prefs.presetMode().title(),
                popover == Popover.PRESET_MODE,
                () -> togglePopover(Popover.PRESET_MODE, wx + 12f, barY + 28f));

        // 28px-radius Composer Card
        drawComposerCard(compX, compY, compW, compH, true);
    }

    private void drawActiveConversation(float x, float y, float w, float h, List<AgentMessage> messages) {
        HarnessTheme t = theme();

        // 2-Row Conversation Header (76px total height, exact match to screenshot 03!)
        float headerH = 76f;
        HarnessNvg.rect(x, y, w, headerH, t.bgBase);
        HarnessNvg.rect(x, y + headerH - 1f, w, 1f, t.borderL2);

        String title = resolveCurrentSessionTitle(messages);
        float titleMaxW = Math.max(120f, w - 460f);
        String shownTitle = HarnessNvg.ellipsize(HarnessNvg.bold(), title, 15f, titleMaxW);
        float titleW = HarnessNvg.textWidth(HarnessNvg.bold(), shownTitle, 15f);
        HarnessNvg.text(HarnessNvg.bold(), shownTitle, x + 22f, y + 23f, 15f, t.textPrimary);
        if (backend().currentSessionId() != null) {
            hit(x + 20f, y + 10f, titleW + 8f, 26f,
                    () -> beginRenameSession(backend().currentSessionId(), title), null);
        }

        // Active Preset chip next to title
        float presetX = x + 32f + titleW;
        HarnessNvg.drawIcon(AgentIcons.BLOCKS, presetX + 7f, y + 23f, 13f, t.textTertiary);
        HarnessNvg.text(HarnessNvg.regular(), prefs.presetMode().title(), presetX + 18f, y + 23f, 12.5f, t.textTertiary);
        float pw = 24f + HarnessNvg.textWidth(HarnessNvg.regular(), prefs.presetMode().title(), 12.5f);
        hit(presetX, y + 11f, pw, 24f, () -> togglePopover(Popover.PRESET_MODE, presetX, y + 38f), null);

        // Session actions button ("...") near top right (left of Omix switcher bar if narrow, or row 2 right)
        iconBtn(x + w - 108f, y + 42f, 26f, 26f, AgentIcons.SQUARE_PEN, 13.5f, t.textTertiary, () -> {
            if (backend().currentSessionId() != null) beginRenameSession(backend().currentSessionId(), title);
        });
        iconBtn(x + w - 78f, y + 42f, 26f, 26f, AgentIcons.ELLIPSIS, 14f, t.textTertiary,
                () -> togglePopover(Popover.SESSION_HEADER_MORE, x + w - 196f, y + 72f));
        iconBtn(x + w - 48f, y + 42f, 26f, 26f, fullscreen ? AgentIcons.MINUS : AgentIcons.SQUARE, 13f, t.textTertiary,
                () -> fullscreen = !fullscreen);

        // Row 2 Tabs: "对话" | "轨迹"
        drawHeaderTab(x + 22f, y + 44f, "对话", convTab == ConvTab.CHAT, () -> convTab = ConvTab.CHAT);
        drawHeaderTab(x + 74f, y + 44f, "轨迹", convTab == ConvTab.TRAJECTORY, () -> convTab = ConvTab.TRAJECTORY);

        List<TurnGroup> turns = HarnessMarkdown.groupTurns(messages);
        List<PlanTask> planTasks = HarnessMarkdown.extractLatestPlan(messages);

        // Compute bottom composer & optional floating Task Drawer geometry
        float colW = Math.min(w - 40f, Math.max(600f, Math.min(840f, w * 0.72f)));
        float colX = x + (w - colW) * 0.5f;
        float compH = computeComposerHeight(colW, false);
        float footerH = 26f;
        float compY = y + h - footerH - compH;

        float taskDrawerH = 0f;
        if (!planTasks.isEmpty()) {
            taskDrawerH = taskDrawerExpanded ? (38f + planTasks.size() * 26f + 8f) : 36f;
        }
        float streamBottom = compY - taskDrawerH - (taskDrawerH > 0 ? 12f : 8f);
        float streamTop = y + headerH;

        if (convTab == ConvTab.TRAJECTORY) {
            HarnessPanels.drawTrajectoryView(this, x, streamTop, w, Math.max(80f, streamBottom - streamTop), turns);
        } else {
            drawChatStream(x, streamTop, w, Math.max(80f, streamBottom - streamTop), colX, colW, turns);
        }

        // Floating Task Drawer ("任务 X 已完成 · Y 进行中 · Z 待处理") right above composer
        if (!planTasks.isEmpty()) {
            drawTaskDrawer(colX + 8f, compY - taskDrawerH - 6f, colW - 16f, taskDrawerH, planTasks);
        }

        // Composer Card
        drawComposerCard(colX, compY, colW, compH, false);

        // Footer telemetry pill: "X 轮 Y 步"
        int stepCount = 0;
        for (TurnGroup tg : turns) {
            stepCount += Math.max(1, tg.workSteps().size() + (tg.assistantMessages().isEmpty() ? 0 : 1));
        }
        String telem = turns.size() + " 轮 " + stepCount + " 步";
        float tw = HarnessNvg.textWidth(HarnessNvg.regular(), telem, 11.5f) + 22f;
        float tx = x + (w - tw) * 0.5f;
        float ty = y + h - 22f;
        boolean thov = hover(tx, ty, tw, 18f);
        HarnessNvg.drawIcon(AgentIcons.HISTORY, tx + 7f, ty + 9f, 11.5f, thov ? t.textPrimary : t.textCaption);
        HarnessNvg.text(HarnessNvg.regular(), telem, tx + 17f, ty + 9f, 11.5f, thov ? t.textPrimary : t.textCaption);
        hit(tx, ty, tw, 18f, () -> convTab = (convTab == ConvTab.CHAT ? ConvTab.TRAJECTORY : ConvTab.CHAT), null);
    }

    private void drawHeaderTab(float x, float y, String label, boolean active, Runnable action) {
        HarnessTheme t = theme();
        float lw = HarnessNvg.textWidth(HarnessNvg.medium(), label, 13.5f);
        boolean hov = hover(x - 4f, y, lw + 8f, 30f);
        HarnessNvg.text(active ? HarnessNvg.bold() : HarnessNvg.medium(), label, x, y + 14f, 13.5f,
                active ? t.accent : (hov ? t.textPrimary : t.textTertiary));
        if (active) {
            HarnessNvg.roundedRect(x, y + 29f, lw, 2.2f, 1.1f, t.accent);
        }
        hit(x - 4f, y, lw + 8f, 30f, action, null);
    }

    // ---- 4. Chat Stream Renderer (User Bubble, Work Steps Accordion, Markdown & Code) ---------

    private void drawChatStream(float areaX, float areaY, float areaW, float areaH,
                                float colX, float colW, List<TurnGroup> turns) {
        HarnessTheme t = theme();
        float fontSize = prefs.chatFontSize();
        float lineH = Math.round(fontSize * 1.62f);

        pushClip(areaX, areaY, areaW, areaH);
        float cursorY = areaY + 20f - chatScroll;
        float startY = cursorY;
        boolean thinkingNow = backend().isThinkingCurrent();

        for (int ti = 0; ti < turns.size(); ti++) {
            TurnGroup turn = turns.get(ti);
            boolean isLastTurn = (ti == turns.size() - 1);
            boolean turnRunning = isLastTurn && thinkingNow;

            // A. Right-aligned User Message Bubble
            if (turn.userMessage() != null && !turn.userMessage().text().isBlank()) {
                String uText = turn.userMessage().text();
                float maxBubbleW = Math.min(colW * 0.76f, 560f);
                List<String> uLines = HarnessNvg.wrapLines(HarnessNvg.regular(), uText, fontSize, maxBubbleW - 32f);
                float maxLineW = 0f;
                for (String ul : uLines) {
                    maxLineW = Math.max(maxLineW, HarnessNvg.textWidth(HarnessNvg.regular(), ul, fontSize));
                }
                float bw = Math.min(maxBubbleW, Math.max(64f, maxLineW + 32f));
                float bh = uLines.size() * lineH + 18f;
                float bx = colX + colW - bw;

                HarnessNvg.roundedRect(bx, cursorY, bw, bh, 20f, t.userBubble);
                if (!t.dark) {
                    HarnessNvg.strokeRoundedRect(bx, cursorY, bw, bh, 20f, 1f, t.borderL1);
                }
                for (int li = 0; li < uLines.size(); li++) {
                    HarnessNvg.text(HarnessNvg.regular(), uLines.get(li),
                            bx + 16f, cursorY + 9f + li * lineH + lineH * 0.5f, fontSize, t.textPrimary);
                }
                cursorY += bh + 6f;

                // Timestamp + copy icon below bubble
                HarnessNvg.textRight(HarnessNvg.regular(), openTimeLabel, colX + colW - 26f, cursorY + 9f, 11.5f, t.textCaption);
                iconBtn(colX + colW - 20f, cursorY, 20f, 18f, AgentIcons.SQUARE, 11.5f, t.textCaption,
                        () -> copyToClipboard(uText, "已复制用户消息"));
                cursorY += 26f;
            }

            // B. Work Steps / Reasoning & Tool Calls Accordion ("已完成，用时 X 秒 v")
            if (!turn.workSteps().isEmpty() || turnRunning) {
                String accKey = "turn-steps:" + ti;
                boolean defaultExpanded = turnRunning || !prefs.autoCollapseSteps() || turn.assistantMessages().isEmpty();
                boolean expanded = toggledAccordions.contains(accKey) != defaultExpanded;

                String summary = turnRunning
                        ? "正在思考与执行步骤…"
                        : ("已完成，用时 " + Math.max(1, turn.durationSeconds()) + " 秒");
                float sumW = HarnessNvg.textWidth(HarnessNvg.regular(), summary, 13f);
                boolean sumHov = hover(colX, cursorY, sumW + 36f, 26f);

                float labelX = colX;
                if (turnRunning) {
                    HarnessNvg.spinner(colX + 8f, cursorY + 13f, 6f, 1.8f, t.borderL3, t.accent);
                    labelX += 22f;
                }
                HarnessNvg.text(HarnessNvg.regular(), summary, labelX, cursorY + 13f, 13f,
                        sumHov ? t.textPrimary : t.textTertiary);
                HarnessNvg.drawIcon(expanded ? AgentIcons.CHEVRON_DOWN : AgentIcons.CHEVRON_RIGHT,
                        labelX + sumW + 12f, cursorY + 13f, 13f, t.textTertiary);
                hit(colX, cursorY, sumW + 40f, 26f, () -> toggleSet(toggledAccordions, accKey), null);
                cursorY += 30f;
                HarnessNvg.rect(colX, cursorY, colW, 1f, t.borderL1);
                cursorY += 12f;

                if (expanded && !turn.workSteps().isEmpty()) {
                    // Header "已调用工具"
                    HarnessNvg.drawIcon(AgentIcons.ZAP, colX + 8f, cursorY + 10f, 13f, t.textTertiary);
                    HarnessNvg.text(HarnessNvg.medium(), "已调用工具", colX + 22f, cursorY + 10f, 13f, t.textSecondary);
                    cursorY += 26f;

                    for (int si = 0; si < turn.workSteps().size(); si++) {
                        AgentMessage step = turn.workSteps().get(si);
                        String stepKey = "step:" + ti + ":" + si;
                        if (step.role() == AgentMessage.Role.THINKING) {
                            boolean stepOpen = !toggledAccordions.contains(stepKey); // open by default inside expanded turn
                            boolean hov = hover(colX, cursorY, 120f, 22f);
                            HarnessNvg.drawIcon(stepOpen ? AgentIcons.CHEVRON_DOWN : AgentIcons.CHEVRON_RIGHT,
                                    colX + 7f, cursorY + 11f, 12f, t.textTertiary);
                            HarnessNvg.text(HarnessNvg.medium(), "思考", colX + 20f, cursorY + 11f, 13f,
                                    hov ? t.textPrimary : t.textTertiary);
                            hit(colX, cursorY, 120f, 22f, () -> toggleSet(toggledAccordions, stepKey), null);
                            cursorY += 24f;

                            if (stepOpen && !step.text().isBlank()) {
                                List<String> tLines = HarnessNvg.wrapLines(HarnessNvg.regular(), step.text(),
                                        13f, colW - 28f);
                                for (String tl : tLines) {
                                    HarnessNvg.text(HarnessNvg.regular(), tl, colX + 20f, cursorY + 10f, 13f, t.textTertiary);
                                    cursorY += 21f;
                                }
                                cursorY += 6f;
                            }
                        } else if (step.role() == AgentMessage.Role.CALL) {
                            boolean stepOpen = prefs.detailedSteps() != toggledAccordions.contains(stepKey);
                            String cName = step.callName() != null ? step.callName() : "tool";
                            String cArgs = step.callArgs() != null ? step.callArgs().replace('\n', ' ') : "{}";
                            String head = "工具调用 · " + cName + " · "
                                    + HarnessNvg.ellipsize(HarnessNvg.regular(), cArgs, 12.5f, colW - 220f);
                            boolean hov = hover(colX, cursorY, colW, 24f);
                            HarnessNvg.drawIcon(stepOpen ? AgentIcons.CHEVRON_DOWN : AgentIcons.CHEVRON_RIGHT,
                                    colX + 7f, cursorY + 12f, 12f, step.error() ? t.error : t.textTertiary);
                            HarnessNvg.text(HarnessNvg.regular(), head, colX + 20f, cursorY + 12f, 13f,
                                    step.error() ? t.error : (hov ? t.textPrimary : t.textTertiary));
                            hit(colX, cursorY, colW, 24f, () -> toggleSet(toggledAccordions, stepKey), null);
                            cursorY += 26f;

                            if (stepOpen) {
                                cursorY = drawToolCallTable(colX + 12f, cursorY, colW - 12f, step);
                            }
                        }
                    }
                    cursorY += 6f;
                }
            }

            // C. Assistant Markdown Replies
            for (int ai = 0; ai < turn.assistantMessages().size(); ai++) {
                AgentMessage reply = turn.assistantMessages().get(ai);
                if (reply.error()) {
                    List<String> errLines = HarnessNvg.wrapLines(HarnessNvg.regular(), reply.text(), fontSize, colW - 32f);
                    float eh = errLines.size() * lineH + 20f;
                    HarnessNvg.roundedRect(colX, cursorY, colW, eh, 12f, HarnessNvg.withAlpha(t.error, 26));
                    HarnessNvg.strokeRoundedRect(colX, cursorY, colW, eh, 12f, 1f, HarnessNvg.withAlpha(t.error, 96));
                    for (int li = 0; li < errLines.size(); li++) {
                        HarnessNvg.text(HarnessNvg.regular(), errLines.get(li),
                                colX + 16f, cursorY + 10f + li * lineH + lineH * 0.5f, fontSize, t.error);
                    }
                    cursorY += eh + 12f;
                } else {
                    cursorY = drawMarkdownBlocks(colX, cursorY, colW, reply.text(), fontSize, lineH);
                }
            }

            // D. Assistant Turn Action Bar: Copy | Like | Dislike | Branch | Timestamp
            if (!turn.assistantMessages().isEmpty()) {
                String combinedReply = combineAssistantText(turn.assistantMessages());
                int turnId = turn.turnNumber();
                float ay = cursorY + 2f;
                iconBtn(colX, ay, 24f, 24f, AgentIcons.SQUARE, 13.5f, t.textCaption,
                        () -> copyToClipboard(combinedReply, "已复制助手回复"));
                iconBtn(colX + 30f, ay, 24f, 24f, AgentIcons.CIRCLE_CHECK, 13.5f,
                        likedTurns.contains(turnId) ? t.success : t.textCaption, () -> {
                            toggleSet(likedTurns, turnId);
                            dislikedTurns.remove(turnId);
                        });
                iconBtn(colX + 60f, ay, 24f, 24f, AgentIcons.CIRCLE_ALERT, 13.5f,
                        dislikedTurns.contains(turnId) ? t.warning : t.textCaption, () -> {
                            toggleSet(dislikedTurns, turnId);
                            likedTurns.remove(turnId);
                        });
                iconBtn(colX + 90f, ay, 24f, 24f, AgentIcons.MESSAGE_CIRCLE_PLUS, 13.5f, t.textCaption, () -> {
                    backend().newSession();
                    input = "基于上一轮结果继续：";
                    showToast("已开启分支新会话");
                });
                HarnessNvg.text(HarnessNvg.regular(), openTimeLabel, colX + 124f, ay + 12f, 12f, t.textCaption);
                cursorY += 38f;
            } else {
                cursorY += 14f;
            }
        }

        float totalContentH = (cursorY - startY) + 24f;
        chatMaxScroll = Math.max(0f, totalContentH - areaH);
        if (chatFollow) {
            chatTargetScroll = chatMaxScroll;
            chatScroll = chatMaxScroll;
        } else {
            chatTargetScroll = Math.max(0f, Math.min(chatMaxScroll, chatTargetScroll));
        }

        // Floating scroll-to-bottom button ("v") when scrolled up (exact match to screenshot 04b!)
        if (chatMaxScroll - chatScroll > 48f) {
            float sbx = areaX + areaW - 48f;
            float sby = areaY + areaH - 44f;
            HarnessNvg.dropShadow(sbx, sby, 32f, 32f, 16f, 10f, 3f, 0x44000000);
            HarnessNvg.circle(sbx + 16f, sby + 16f, 16f, t.layer2);
            HarnessNvg.strokeCircle(sbx + 16f, sby + 16f, 16f, 1f, t.borderL3);
            HarnessNvg.drawIcon(AgentIcons.CHEVRON_DOWN, sbx + 16f, sby + 16f, 15f, t.textSecondary);
            hit(sbx, sby, 32f, 32f, () -> {
                chatFollow = true;
                chatTargetScroll = chatMaxScroll;
            }, null);
        }

        popClip();
    }

    private float drawToolCallTable(float x, float y, float w, AgentMessage step) {
        HarnessTheme t = theme();
        String args = step.callArgs() == null || step.callArgs().isBlank() ? "{}" : step.callArgs();
        String res = step.callResult() == null ? "执行中…" : step.callResult();

        float valueW = w - 74f;
        List<String> inLines = limitLines(HarnessNvg.wrapLines(HarnessNvg.regular(), args, 12f, valueW), 3);
        List<String> outLines = limitLines(HarnessNvg.wrapLines(HarnessNvg.regular(), res, 12f, valueW), 5);

        float inH = Math.max(32f, inLines.size() * 18f + 14f);
        float outH = Math.max(34f, outLines.size() * 18f + 14f);
        float totalH = inH + outH;

        HarnessNvg.roundedRect(x, y, w, totalH, 12f, t.toolTableBg);
        HarnessNvg.strokeRoundedRect(x, y, w, totalH, 12f, 1f, t.borderL2);
        HarnessNvg.rect(x, y + inH, w, 1f, t.borderL1);

        HarnessNvg.text(HarnessNvg.regular(), "输入", x + 14f, y + 16f, 12f, t.textCaption);
        for (int i = 0; i < inLines.size(); i++) {
            HarnessNvg.text(HarnessNvg.regular(), inLines.get(i), x + 54f, y + 16f + i * 18f, 12f, t.textSecondary);
        }

        HarnessNvg.text(HarnessNvg.regular(), "输出", x + 14f, y + inH + 17f, 12f, t.textCaption);
        for (int i = 0; i < outLines.size(); i++) {
            HarnessNvg.text(HarnessNvg.regular(), outLines.get(i), x + 54f, y + inH + 17f + i * 18f, 12f,
                    step.error() ? t.error : t.textSecondary);
        }

        // "</> 查看" pill button below tool table (opens full JSON in right panel!)
        float pillY = y + totalH + 6f;
        boolean phov = hover(x, pillY, 64f, 22f);
        HarnessNvg.roundedRect(x, pillY, 64f, 22f, 11f, phov ? t.layer3 : t.layer2);
        HarnessNvg.strokeRoundedRect(x, pillY, 64f, 22f, 11f, 1f, t.borderL2);
        HarnessNvg.textCentered(HarnessNvg.medium(), "</> 查看", x + 32f, pillY + 11f, 11f, t.textSecondary);
        hit(x, pillY, 64f, 22f, () -> {
            String full = "// Tool: " + step.callName() + "\n// Arguments:\n" + args + "\n\n// Result:\n" + res;
            workspaceModel.openCustomPreview(
                    step.callName() != null ? step.callName() : "Tool Call",
                    "工具调用输入与输出详情",
                    "json",
                    full
            );
            rightPanelOpen = true;
            rightTab = RightTab.PREVIEW;
        }, null);

        return pillY + 30f;
    }

    private float drawMarkdownBlocks(float x, float y, float w, String markdown, float fontSize, float lineH) {
        HarnessTheme t = theme();
        List<Block> blocks = HarnessMarkdown.parseMarkdown(markdown);
        float cy = y;

        for (Block block : blocks) {
            switch (block.kind()) {
                case SPACER -> cy += 8f;
                case HEADING -> {
                    float hSize = block.level() == 1 ? fontSize + 5f
                            : block.level() == 2 ? fontSize + 3f : fontSize + 1.5f;
                    cy += 4f;
                    cy = drawInlineFlow(x, cy, w, block.spans(), hSize, Math.round(hSize * 1.45f), true);
                    cy += 4f;
                }
                case BULLET -> {
                    HarnessNvg.text(HarnessNvg.bold(), block.prefix(), x + 4f, cy + lineH * 0.5f, fontSize, t.textSecondary);
                    float indent = block.prefix().length() > 1 ? 24f : 18f;
                    cy = drawInlineFlow(x + indent, cy, w - indent, block.spans(), fontSize, lineH, false);
                    cy += 3f;
                }
                case QUOTE -> {
                    float start = cy;
                    cy = drawInlineFlow(x + 14f, cy, w - 14f, block.spans(), fontSize, lineH, false);
                    HarnessNvg.roundedRect(x + 2f, start + 2f, 3f, Math.max(14f, cy - start - 4f), 1.5f, t.accent);
                    cy += 4f;
                }
                case PARAGRAPH -> {
                    cy = drawInlineFlow(x, cy, w, block.spans(), fontSize, lineH, false);
                    cy += 3f;
                }
                case CODE -> {
                    cy += 6f;
                    cy = drawCodeBlockCard(x, cy, w, block.codeLang(), block.rawCode());
                    cy += 10f;
                }
            }
        }
        return cy;
    }

    private float drawInlineFlow(float x, float y, float maxW, List<InlineSpan> spans,
                                 float size, float lineH, boolean forceBold) {
        HarnessTheme t = theme();
        float curX = x;
        float curY = y;

        for (InlineSpan span : spans) {
            if (span.code()) {
                float codeSize = Math.max(11.5f, size - 1.5f);
                float cw = HarnessNvg.textWidth(HarnessNvg.regular(), span.text(), codeSize) + 12f;
                if (curX > x && curX + cw > x + maxW) {
                    curX = x;
                    curY += lineH;
                }
                float drawW = Math.min(cw, maxW);
                float chipH = lineH - 4f;
                HarnessNvg.roundedRect(curX, curY + 2f, drawW, chipH, 6f, t.inlineCode);
                HarnessNvg.strokeRoundedRect(curX, curY + 2f, drawW, chipH, 6f, 1f, t.borderL1);
                String fitted = HarnessNvg.ellipsize(HarnessNvg.regular(), span.text(), codeSize, drawW - 10f);
                HarnessNvg.text(HarnessNvg.regular(), fitted, curX + 6f, curY + lineH * 0.5f, codeSize, t.textPrimary);
                curX += drawW + 3f;
                continue;
            }

            int font = (forceBold || span.bold()) ? HarnessNvg.bold() : HarnessNvg.regular();
            String txt = span.text();
            int i = 0;
            while (i < txt.length()) {
                int cp = txt.codePointAt(i);
                int cc = Character.charCount(cp);
                String ch = txt.substring(i, i + cc);
                float chw = HarnessNvg.textWidth(font, ch, size);
                if (curX > x && curX + chw > x + maxW) {
                    curX = x;
                    curY += lineH;
                }
                HarnessNvg.text(font, ch, curX, curY + lineH * 0.5f, size, t.textPrimary);
                curX += chw;
                i += cc;
            }
        }
        return curY + lineH;
    }

    public float drawCodeBlockCard(float x, float y, float w, String lang, String rawCode) {
        HarnessTheme t = theme();
        float codeSize = Math.max(11.5f, prefs.chatFontSize() - 2f);
        float codeLineH = 20f;
        float bannerH = 34f;
        float innerW = w - 32f;

        List<String> lines = new ArrayList<>();
        String[] rawLines = (rawCode == null ? "" : rawCode).split("\n", -1);
        for (String rl : rawLines) {
            if (prefs.codeWrap()) {
                lines.addAll(HarnessNvg.wrapLines(HarnessNvg.regular(), rl, codeSize, innerW));
            } else {
                lines.add(HarnessNvg.ellipsize(HarnessNvg.regular(), rl, codeSize, innerW));
            }
        }
        if (lines.isEmpty()) lines.add("");

        float bodyH = lines.size() * codeLineH + 22f;
        float cardH = bannerH + bodyH;

        HarnessNvg.roundedRect(x, y, w, cardH, 16f, t.codeBlock);
        HarnessNvg.roundedRectVarying(x, y, w, bannerH, 16f, 16f, 0f, 0f, t.codeBanner);
        HarnessNvg.strokeRoundedRect(x, y, w, cardH, 16f, 1f, t.borderL2);

        HarnessNvg.text(HarnessNvg.regular(), lang == null || lang.isBlank() ? "code" : lang,
                x + 16f, y + bannerH * 0.5f, 12f, t.textTertiary);

        // Wrap toggle & Copy buttons in code header (matching screenshot 03!)
        iconBtn(x + w - 58f, y + 5f, 24f, 24f, AgentIcons.ARROW_RIGHT, 12.5f,
                prefs.codeWrap() ? t.accent : t.textCaption, () -> {
                    prefs.setCodeWrap(!prefs.codeWrap());
                    showToast(prefs.codeWrap() ? "已开启代码自动换行" : "已关闭代码自动换行");
                });
        iconBtn(x + w - 32f, y + 5f, 24f, 24f, AgentIcons.SQUARE, 12.5f, t.textCaption,
                () -> copyToClipboard(rawCode == null ? "" : rawCode, "已复制代码片段"));

        float ly = y + bannerH + 11f;
        for (String codeLine : lines) {
            float lx = x + 16f;
            for (CodeToken tok : HarnessMarkdown.tokenizeCodeLine(codeLine)) {
                int col = switch (tok.kind()) {
                    case CodeToken.KEYWORD -> t.synKeyword;
                    case CodeToken.TYPE -> t.synType;
                    case CodeToken.STRING -> t.synString;
                    case CodeToken.COMMENT -> t.synComment;
                    case CodeToken.METHOD -> t.synMethod;
                    default -> t.textPrimary;
                };
                HarnessNvg.text(HarnessNvg.regular(), tok.text(), lx, ly + codeLineH * 0.5f, codeSize, col);
                lx += HarnessNvg.textWidth(HarnessNvg.regular(), tok.text(), codeSize);
            }
            ly += codeLineH;
        }
        return y + cardH;
    }

    // ---- 5. Floating Task Drawer & Composer Card ----------------------------------------------

    private void drawTaskDrawer(float x, float y, float w, float h, List<PlanTask> tasks) {
        HarnessTheme t = theme();
        int done = 0, running = 0, pending = 0;
        for (PlanTask task : tasks) {
            if (task.isCompleted()) done++;
            else if (task.isInProgress()) running++;
            else pending++;
        }

        HarnessNvg.roundedRect(x, y, w, h, 14f, t.taskDrawerBg);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 14f, 1f, t.borderL2);

        HarnessNvg.drawIcon(AgentIcons.LIST_FILTER, x + 18f, y + 18f, 13.5f, t.textSecondary);
        HarnessNvg.text(HarnessNvg.bold(), "任务", x + 32f, y + 18f, 13f, t.textPrimary);
        String summary = done + " 已完成 · " + running + " 进行中 · " + pending + " 待处理";
        HarnessNvg.text(HarnessNvg.regular(), summary, x + 68f, y + 18f, 12.5f, t.textTertiary);
        HarnessNvg.drawIcon(taskDrawerExpanded ? AgentIcons.CHEVRON_DOWN : AgentIcons.ARROW_UP,
                x + w - 18f, y + 18f, 13f, t.textTertiary);
        hit(x, y, w, 36f, () -> taskDrawerExpanded = !taskDrawerExpanded, null);

        if (taskDrawerExpanded) {
            float ry = y + 38f;
            for (PlanTask task : tasks) {
                if (task.isCompleted()) {
                    HarnessNvg.circle(x + 19f, ry + 11f, 3.5f, t.success);
                } else if (task.isInProgress()) {
                    HarnessNvg.spinner(x + 19f, ry + 11f, 4.8f, 1.5f, t.borderL3, t.textSecondary);
                } else {
                    HarnessNvg.circle(x + 19f, ry + 11f, 3f, t.textCaption);
                }
                String stepStr = HarnessNvg.ellipsize(HarnessNvg.regular(), task.step(), 13f, w - 48f);
                HarnessNvg.text(HarnessNvg.regular(), stepStr, x + 34f, ry + 11f, 13f,
                        task.isCompleted() ? t.textSecondary : t.textPrimary);
                ry += 26f;
            }
        }
    }

    private float computeComposerHeight(float compW, boolean isHome) {
        List<String> lines = HarnessNvg.wrapLines(HarnessNvg.regular(), input, 14f, compW - 36f);
        int visibleLines = Math.max(isHome ? 2 : 1, Math.min(6, lines.size()));
        return 54f + visibleLines * 22f + 16f;
    }

    private void drawComposerCard(float x, float y, float w, float h, boolean isHome) {
        HarnessTheme t = theme();
        if (!t.dark) {
            HarnessNvg.dropShadow(x, y, w, h, 28f, 18f, 4f, 0x16000000);
        }
        HarnessNvg.roundedRect(x, y, w, h, 28f, t.composerFill);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 28f, 1f,
                composerFocused && !settingsOpen ? t.borderL3 : t.borderL2);

        // Optional inline Rename Session banner inside composer
        String placeholder = renameSessionId != null
                ? "输入新的会话标题，按 Enter 确认（Esc 取消）…"
                : (isHome ? "描述你想要构建的内容, / 调用指令, @ 文件或对话"
                : "发消息或创建任务, / 调用指令, @ 文件或对话");

        float textX = x + 18f;
        float textTop = y + 15f;
        float lineH = 22f;

        if (input.isEmpty()) {
            HarnessNvg.text(HarnessNvg.regular(), placeholder, textX, textTop + lineH * 0.5f, 14f,
                    renameSessionId != null ? t.accent : t.textCaption);
            if (composerFocused && !settingsOpen && ((System.currentTimeMillis() - lastTypedAt) % 1060L) < 560L) {
                HarnessNvg.rect(textX, textTop + 3f, 1.6f, 16f, t.accent);
            }
        } else {
            List<String> lines = HarnessNvg.wrapLines(HarnessNvg.regular(), input, 14f, w - 36f);
            int startIdx = Math.max(0, lines.size() - 6);
            int drawn = 0;
            for (int i = startIdx; i < lines.size(); i++) {
                String ln = lines.get(i);
                HarnessNvg.text(HarnessNvg.regular(), ln, textX, textTop + drawn * lineH + lineH * 0.5f, 14f, t.textPrimary);
                if (i == lines.size() - 1 && composerFocused && !settingsOpen
                        && ((System.currentTimeMillis() - lastTypedAt) % 1060L) < 560L) {
                    float cx = textX + HarnessNvg.textWidth(HarnessNvg.regular(), ln, 14f) + 1.5f;
                    HarnessNvg.rect(cx, textTop + drawn * lineH + 3f, 1.6f, 16f, t.accent);
                }
                drawn++;
            }
        }
        hit(x + 8f, y + 6f, w - 16f, h - 50f, () -> {
            composerFocused = true;
            secondarySearchFocused = false;
        }, null);

        // Bottom Controls Row inside Composer:
        // Left: (+) circle button + [Shield] 工作区内修改 v
        // Right: DeepSeek V4 Pro 高 v + (↑) circular send/stop button
        float ctrlY = y + h - 42f;

        // (+) button (32 x 32)
        float plusX = x + 12f;
        boolean plusHov = hover(plusX, ctrlY, 32f, 32f) || popover == Popover.PLUS_MENU;
        HarnessNvg.circle(plusX + 16f, ctrlY + 16f, 16f, plusHov ? t.layer3 : (t.dark ? 0xFF35363A : 0xFFF3F4F6));
        HarnessNvg.drawIcon(AgentIcons.PLUS, plusX + 16f, ctrlY + 16f, 15f, t.textPrimary);
        hit(plusX, ctrlY, 32f, 32f, () -> togglePopover(Popover.PLUS_MENU, plusX, y - 8f), null);

        // Access mode trigger ("[Shield] 工作区内修改 v")
        float accX = plusX + 42f;
        drawSmallDropdownTrigger(accX, ctrlY + 2f, AgentIcons.SHIELD_ALERT, prefs.accessMode().label(),
                popover == Popover.ACCESS_MODE,
                () -> togglePopover(Popover.ACCESS_MODE, accX, y - 8f));

        // Send / Stop circular button (32 x 32)
        boolean running = backend().isThinkingCurrent();
        boolean canSend = running || !input.trim().isEmpty();
        float sendX = x + w - 44f;
        boolean sendHov = hover(sendX, ctrlY, 32f, 32f);
        int sendFill = running ? t.error : (canSend ? (sendHov ? t.accent : t.sendBtnActive) : t.sendBtnIdle);
        HarnessNvg.circle(sendX + 16f, ctrlY + 16f, 16f, sendFill);
        if (running) {
            HarnessNvg.roundedRect(sendX + 11f, ctrlY + 11f, 10f, 10f, 2f, 0xFFFFFFFF);
        } else {
            HarnessNvg.drawIcon(AgentIcons.ARROW_UP, sendX + 16f, ctrlY + 16f, 15f, t.sendBtnText);
        }
        hit(sendX, ctrlY, 32f, 32f, () -> {
            if (running) {
                backend().cancel();
                showToast("已停止当前回合");
            } else {
                submitInput();
            }
        }, null);

        // Model + Reasoning Effort pill ("DeepSeek V4 Pro 高 v") to the left of Send button
        String modelName = HarnessNvg.ellipsize(HarnessNvg.medium(), backend().selectedModelDisplay(), 12.5f, 170f);
        String effortName = AgentBackend.effortLabel(backend().effort());
        float mw = HarnessNvg.textWidth(HarnessNvg.medium(), modelName, 12.5f);
        float ew = HarnessNvg.textWidth(HarnessNvg.regular(), effortName, 12.5f);
        float mpW = mw + 6f + ew + 26f;
        float mpX = sendX - mpW - 10f;
        float mpY = ctrlY + 2f;
        boolean mpAct = popover == Popover.MODEL_ROOT || popover == Popover.MODEL_LIST || popover == Popover.EFFORT_LIST;
        boolean mpHov = hover(mpX, mpY, mpW, 28f) || mpAct;
        if (mpHov) {
            HarnessNvg.roundedRect(mpX, mpY, mpW, 28f, 8f, t.dark ? 0xFF38393E : 0xFFF1F3F5);
        }
        HarnessNvg.text(HarnessNvg.medium(), modelName, mpX + 8f, mpY + 14f, 12.5f, t.textSecondary);
        HarnessNvg.text(HarnessNvg.regular(), effortName, mpX + 8f + mw + 6f, mpY + 14f, 12.5f, t.textCaption);
        HarnessNvg.drawIcon(AgentIcons.CHEVRON_DOWN, mpX + mpW - 10f, mpY + 14f, 12f, t.textCaption);
        hit(mpX, mpY, mpW, 28f, () -> togglePopover(Popover.MODEL_ROOT, mpX + mpW - 246f, y - 122f), null);

        // Command / Slash Autocomplete Popup above composer
        if (!completions.isEmpty() && composerFocused && !settingsOpen) {
            drawCompletionsPopup(x + 14f, y - 6f);
        }
    }

    private float drawSmallDropdownTrigger(float x, float y, char icon, String label, boolean active, Runnable action) {
        HarnessTheme t = theme();
        float lw = HarnessNvg.textWidth(HarnessNvg.medium(), label, 12.5f);
        float w = 22f + lw + 20f;
        float h = 28f;
        boolean hov = hover(x, y, w, h) || active;
        if (hov) {
            HarnessNvg.roundedRect(x, y, w, h, 8f, t.dark ? t.layer3 : 0xFFF1F3F5);
        }
        HarnessNvg.drawIcon(icon, x + 11f, y + h * 0.5f, 13.5f, t.textSecondary);
        HarnessNvg.text(HarnessNvg.medium(), label, x + 22f, y + h * 0.5f, 12.5f, t.textSecondary);
        HarnessNvg.drawIcon(AgentIcons.CHEVRON_DOWN, x + w - 9f, y + h * 0.5f, 11.5f, t.textCaption);
        hit(x, y, w, h, action, null);
        return x + w;
    }

    private void drawBackendStatusHint(float x, float y, float w) {
        HarnessTheme t = theme();
        AgentBackendState st = backend().state();
        if (st == AgentBackendState.IDLE || st == AgentBackendState.THINKING) return;

        String msg = backend().statusDetail();
        float bw = Math.min(w - 60f, Math.max(320f, HarnessNvg.textWidth(HarnessNvg.regular(), msg, 12.5f) + 128f));
        float bx = x + (w - bw) * 0.5f;
        float bh = 34f;
        int tone = st == AgentBackendState.FAILED ? t.error
                : st == AgentBackendState.UNCONFIGURED ? t.warning : t.accent;

        HarnessNvg.roundedRect(bx, y, bw, bh, 12f, t.layer2);
        HarnessNvg.strokeRoundedRect(bx, y, bw, bh, 12f, 1f, HarnessNvg.withAlpha(tone, 90));
        if (st == AgentBackendState.STARTING) {
            HarnessNvg.spinner(bx + 18f, y + bh * 0.5f, 6f, 1.8f, t.borderL3, tone);
        } else {
            HarnessNvg.circle(bx + 18f, y + bh * 0.5f, 4f, tone);
        }
        HarnessNvg.text(HarnessNvg.regular(),
                HarnessNvg.ellipsize(HarnessNvg.regular(), msg, 12.5f, bw - 116f),
                bx + 32f, y + bh * 0.5f, 12.5f, t.textSecondary);

        String actionLabel = st == AgentBackendState.FAILED ? "重试后端" : "配置模型";
        float ax = bx + bw - 74f;
        HarnessNvg.roundedRect(ax, y + 5f, 66f, 24f, 8f, t.layer3);
        HarnessNvg.textCentered(HarnessNvg.medium(), actionLabel, ax + 33f, y + 17f, 11.5f, t.accent);
        hit(ax, y + 5f, 66f, 24f, () -> {
            if (st == AgentBackendState.FAILED) {
                if (hub.activeBackendType() == AgentBackendType.HARNESS) harnessBackend().restart();
                else backend().refresh();
                showToast("正在重新启动后端…");
            } else {
                openSettings(1);
            }
        }, null);
    }

    // ---- 6. Popovers & Menus (Exact replica of Screenshot 02 Model Picker & Menus) ------------

    private void togglePopover(Popover target, float ax, float ay) {
        if (popover == target) {
            popover = Popover.NONE;
        } else {
            popover = target;
            popoverAnchorX = ax;
            popoverAnchorY = ay;
        }
    }

    private void drawActivePopover() {
        switch (popover) {
            case MODEL_ROOT -> drawModelRootPopover();
            case MODEL_LIST -> drawModelListPopover();
            case EFFORT_LIST -> drawEffortListPopover();
            case ACCESS_MODE -> {
                List<MenuItem> items = new ArrayList<>();
                for (AccessMode mode : AccessMode.values()) {
                    items.add(new MenuItem(AgentIcons.SHIELD_ALERT, mode.label(),
                            prefs.accessMode() == mode ? "✓" : null, () -> {
                                prefs.setAccessMode(mode);
                                popover = Popover.NONE;
                            }));
                }
                drawMenuBox(popoverAnchorX, popoverAnchorY - items.size() * 34f - 10f, 200f, items);
            }
            case PRESET_MODE -> {
                List<MenuItem> items = new ArrayList<>();
                for (PresetMode pm : PresetMode.values()) {
                    items.add(new MenuItem(AgentIcons.BLOCKS, pm.title(),
                            prefs.presetMode() == pm ? "✓" : pm.id(), () -> {
                                prefs.setPresetMode(pm);
                                popover = Popover.NONE;
                            }));
                }
                items.add(new MenuItem(AgentIcons.SETTINGS, "管理 Agent 预设…", null, () -> {
                    popover = Popover.NONE;
                    openSettings(3);
                }));
                drawMenuBox(popoverAnchorX, popoverAnchorY, 224f, items);
            }
            case WORKSPACE_MENU -> {
                List<MenuItem> items = List.of(
                        new MenuItem(AgentIcons.FOLDER_OPEN, "Workspace (默认游戏工作区)", "✓", () -> popover = Popover.NONE),
                        new MenuItem(AgentIcons.PANEL_RIGHT, "在右侧面板浏览工作区文件", null, () -> {
                            popover = Popover.NONE;
                            rightPanelOpen = true;
                            rightTab = RightTab.FILES;
                        }),
                        new MenuItem(AgentIcons.TERMINAL, "查看已加载 Java 脚本 (" + workspaceModel.scripts().size() + ")", null, () -> {
                            popover = Popover.NONE;
                            rightPanelOpen = true;
                            rightTab = RightTab.SCRIPTS;
                        })
                );
                drawMenuBox(popoverAnchorX, popoverAnchorY, 256f, items);
            }
            case PLUS_MENU -> {
                List<MenuItem> items = List.of(
                        new MenuItem(AgentIcons.PRESENTATION, "插入：检查当前玩家与游戏环境", "/inspect", () -> {
                            prefillInput(SLASH_COMMANDS[0][1]);
                            popover = Popover.NONE;
                        }),
                        new MenuItem(AgentIcons.TERMINAL, "插入：检查 Java 脚本编译状态", "/scripts", () -> {
                            prefillInput(SLASH_COMMANDS[1][1]);
                            popover = Popover.NONE;
                        }),
                        new MenuItem(AgentIcons.BUG, "插入：抓取并诊断数据包日志", "/packets", () -> {
                            prefillInput(SLASH_COMMANDS[2][1]);
                            popover = Popover.NONE;
                        }),
                        new MenuItem(AgentIcons.FOLDER, "浏览并引用 Workspace 文件…", null, () -> {
                            popover = Popover.NONE;
                            rightPanelOpen = true;
                            rightTab = RightTab.FILES;
                        })
                );
                drawMenuBox(popoverAnchorX, popoverAnchorY - items.size() * 34f - 10f, 276f, items);
            }
            case SIDEBAR_MORE_GLOBAL -> {
                List<MenuItem> items = List.of(
                        new MenuItem(AgentIcons.SLIDERS, "浏览可用游戏与脚本工具 (" + backend().toolNames().size() + ")", null, () -> {
                            popover = Popover.NONE;
                            rightPanelOpen = true;
                            rightTab = RightTab.TOOLS;
                        }),
                        new MenuItem(AgentIcons.TERMINAL, "Java 脚本列表与状态", null, () -> {
                            popover = Popover.NONE;
                            rightPanelOpen = true;
                            rightTab = RightTab.SCRIPTS;
                        }),
                        new MenuItem(AgentIcons.BLOCKS, "管理内置插件", null, () -> {
                            popover = Popover.NONE;
                            setMainPage(MainPage.PLUGINS);
                        })
                );
                drawMenuBox(popoverAnchorX, popoverAnchorY, 248f, items);
            }
            case SIDEBAR_FOOTER_MORE -> {
                List<MenuItem> items = List.of(
                        new MenuItem(AgentIcons.SETTINGS, "设置", "⌘,", () -> {
                            popover = Popover.NONE;
                            openSettings(0);
                        }),
                        new MenuItem(AgentIcons.MOON, "外观：" + (theme().dark ? "切换为浅色" : "切换为深色"), null, () -> {
                            prefs.setAppearance(theme().dark ? Appearance.LIGHT : Appearance.DARK);
                            popover = Popover.NONE;
                        }),
                        new MenuItem(AgentIcons.SLIDERS, "模型与 API 密钥管理", null, () -> {
                            popover = Popover.NONE;
                            openSettings(1);
                        }),
                        new MenuItem(AgentIcons.ROTATE_CCW, "刷新 / 重启当前后端", null, () -> {
                            popover = Popover.NONE;
                            if (hub.activeBackendType() == AgentBackendType.HARNESS) harnessBackend().restart();
                            else backend().refresh();
                            showToast("正在刷新后端状态…");
                        })
                );
                drawMenuBox(popoverAnchorX, popoverAnchorY, 232f, items);
            }
            case SESSION_HEADER_MORE -> {
                String sid = backend().currentSessionId();
                List<MenuItem> items = List.of(
                        new MenuItem(AgentIcons.SQUARE_PEN, "重命名当前会话", null, () -> {
                            popover = Popover.NONE;
                            if (sid != null) beginRenameSession(sid, resolveCurrentSessionTitle(backend().messages()));
                        }),
                        new MenuItem(AgentIcons.SAVE, "归档当前会话", null, () -> {
                            popover = Popover.NONE;
                            if (sid != null) showToast(backend().archiveSession(sid));
                        }),
                        new MenuItem(AgentIcons.ROTATE_CCW, "清空并新建会话", null, () -> {
                            popover = Popover.NONE;
                            startNewSession();
                        }),
                        new MenuItem(AgentIcons.SETTINGS, "打开设置", null, () -> {
                            popover = Popover.NONE;
                            openSettings(0);
                        })
                );
                drawMenuBox(popoverAnchorX, popoverAnchorY, 210f, items);
            }
            default -> {
            }
        }
    }

    /** Exact replica of Screenshot 02: 3-row Model / Reasoning Effort / Team Collab popover! */
    private void drawModelRootPopover() {
        HarnessTheme t = theme();
        float w = 252f, rowH = 36f, h = rowH * 3 + 12f;
        float x = clampX(popoverAnchorX, w);
        float y = clampY(popoverAnchorY, h);

        HarnessNvg.dropShadow(x, y, w, h, 14f, 22f, 6f, 0x66000000);
        HarnessNvg.roundedRect(x, y, w, h, 14f, t.menuFill);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 14f, 1f, t.borderL3);

        String curModel = HarnessNvg.ellipsize(HarnessNvg.regular(), backend().selectedModelDisplay(), 12.5f, 138f);
        String curEffort = AgentBackend.effortLabel(backend().effort());
        String curTeam = prefs.teamCollab() ? "开启" : "关闭";

        drawPopoverArrowRow(x + 6f, y + 6f, w - 12f, rowH, "模型", curModel,
                () -> popover = Popover.MODEL_LIST);
        drawPopoverArrowRow(x + 6f, y + 6f + rowH, w - 12f, rowH, "推理等级", curEffort,
                () -> popover = Popover.EFFORT_LIST);
        drawPopoverArrowRow(x + 6f, y + 6f + rowH * 2, w - 12f, rowH, "智能体团队协作", curTeam, () -> {
            prefs.setTeamCollab(!prefs.teamCollab());
            showToast("智能体团队协作已" + (prefs.teamCollab() ? "开启" : "关闭"));
        });
        // Consume background clicks inside popover
        hit(x, y, w, h, () -> {}, null);
    }

    private void drawModelListPopover() {
        List<AgentModelOption> models = backend().models();
        List<MenuItem> items = new ArrayList<>();
        items.add(new MenuItem(AgentIcons.ARROW_LEFT, "返回", null, () -> popover = Popover.MODEL_ROOT));
        String selKey = backend().selectedModelKey();
        if (models.isEmpty()) {
            items.add(new MenuItem(AgentIcons.CIRCLE_ALERT, "暂无可用模型 — 点击前往配置", null, () -> {
                popover = Popover.NONE;
                openSettings(1);
            }));
        } else {
            int limit = Math.min(10, models.size());
            for (int i = 0; i < limit; i++) {
                AgentModelOption opt = models.get(i);
                boolean selected = opt.selectionKey().equals(selKey) || opt.id().equals(selKey);
                items.add(new MenuItem((char) 0, opt.displayName(), selected ? "✓" : opt.provider(), () -> {
                    backend().selectModel(opt.selectionKey());
                    popover = Popover.MODEL_ROOT;
                    showToast("已切换模型: " + opt.displayName());
                }));
            }
            items.add(new MenuItem(AgentIcons.SETTINGS, "管理模型提供商…", null, () -> {
                popover = Popover.NONE;
                openSettings(1);
            }));
        }
        float boxH = items.size() * 34f + 12f;
        drawMenuBox(popoverAnchorX - 24f, popoverAnchorY + 120f - boxH, 286f, items);
    }

    private void drawEffortListPopover() {
        List<String> efforts = backend().supportedEfforts();
        List<MenuItem> items = new ArrayList<>();
        items.add(new MenuItem(AgentIcons.ARROW_LEFT, "返回", null, () -> popover = Popover.MODEL_ROOT));
        String cur = backend().effort();
        for (String ef : efforts) {
            boolean selected = ef.equalsIgnoreCase(cur);
            items.add(new MenuItem((char) 0, AgentBackend.effortLabel(ef) + " (" + ef + ")",
                    selected ? "✓" : null, () -> {
                        backend().setEffort(ef);
                        popover = Popover.MODEL_ROOT;
                        showToast("推理等级: " + AgentBackend.effortLabel(ef));
                    }));
        }
        float boxH = items.size() * 34f + 12f;
        drawMenuBox(popoverAnchorX, popoverAnchorY + 120f - boxH, 240f, items);
    }

    private void drawPopoverArrowRow(float x, float y, float w, float h, String label, String value, Runnable action) {
        HarnessTheme t = theme();
        boolean hov = hover(x, y, w, h);
        if (hov) HarnessNvg.roundedRect(x, y, w, h, 9f, t.sidebarHover);
        HarnessNvg.text(HarnessNvg.medium(), label, x + 10f, y + h * 0.5f, 13f, t.textPrimary);
        HarnessNvg.textRight(HarnessNvg.regular(), value, x + w - 22f, y + h * 0.5f, 12.5f, t.textTertiary);
        HarnessNvg.drawIcon(AgentIcons.CHEVRON_RIGHT, x + w - 11f, y + h * 0.5f, 12.5f, t.textTertiary);
        hit(x, y, w, h, action, null);
    }

    public record MenuItem(char icon, String label, String trailing, Runnable action) {
    }

    public void drawMenuBox(float rawX, float rawY, float w, List<MenuItem> items) {
        HarnessTheme t = theme();
        float rowH = 34f;
        float h = items.size() * rowH + 12f;
        float x = clampX(rawX, w);
        float y = clampY(rawY, h);

        HarnessNvg.dropShadow(x, y, w, h, 14f, 22f, 6f, 0x66000000);
        HarnessNvg.roundedRect(x, y, w, h, 14f, t.menuFill);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 14f, 1f, t.borderL3);

        for (int i = 0; i < items.size(); i++) {
            MenuItem item = items.get(i);
            float ry = y + 6f + i * rowH;
            boolean hov = hover(x + 6f, ry, w - 12f, rowH);
            if (hov) HarnessNvg.roundedRect(x + 6f, ry, w - 12f, rowH, 9f, t.sidebarHover);
            float lx = x + 14f;
            if (item.icon() != 0) {
                HarnessNvg.drawIcon(item.icon(), x + 20f, ry + rowH * 0.5f, 14f, t.textSecondary);
                lx = x + 36f;
            }
            float maxLW = w - (lx - x) - (item.trailing() != null ? 54f : 16f);
            HarnessNvg.text(HarnessNvg.regular(),
                    HarnessNvg.ellipsize(HarnessNvg.regular(), item.label(), 13f, maxLW),
                    lx, ry + rowH * 0.5f, 13f, t.textPrimary);
            if (item.trailing() != null) {
                HarnessNvg.textRight(HarnessNvg.regular(), item.trailing(), x + w - 14f, ry + rowH * 0.5f, 12f,
                        "✓".equals(item.trailing()) ? t.accent : t.textCaption);
            }
            hit(x + 6f, ry, w - 12f, rowH, item.action(), null);
        }
    }

    private void drawCompletionsPopup(float x, float bottomY) {
        HarnessTheme t = theme();
        int shown = Math.min(6, completions.size());
        float rowH = 30f;
        float w = 360f;
        float h = shown * rowH + 10f;
        float y = Math.max(12f, bottomY - h);

        HarnessNvg.dropShadow(x, y, w, h, 12f, 16f, 4f, 0x55000000);
        HarnessNvg.roundedRect(x, y, w, h, 12f, t.menuFill);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 12f, 1f, t.borderL3);

        for (int i = 0; i < shown; i++) {
            String item = completions.get(i);
            float ry = y + 5f + i * rowH;
            boolean sel = i == completionIndex;
            if (sel || hover(x + 5f, ry, w - 10f, rowH)) {
                HarnessNvg.roundedRect(x + 5f, ry, w - 10f, rowH, 8f, sel ? t.sidebarActive : t.sidebarHover);
            }
            HarnessNvg.text(HarnessNvg.medium(),
                    HarnessNvg.ellipsize(HarnessNvg.medium(), item, 12.5f, w - 28f),
                    x + 14f, ry + rowH * 0.5f, 12.5f, sel ? t.accent : t.textPrimary);
            final int idx = i;
            hit(x + 5f, ry, w - 10f, rowH, () -> {
                completionIndex = idx;
                applyCompletion();
            }, null);
        }
    }

    private void drawToast() {
        if (toastText == null || toastText.isEmpty()) return;
        long age = System.currentTimeMillis() - toastAt;
        if (age > 3200L) return;
        float k = age < 180L ? (age / 180f) : age > 2800L ? ((3200L - age) / 400f) : 1f;
        HarnessTheme t = theme();
        float tw = HarnessNvg.textWidth(HarnessNvg.medium(), toastText, 12.5f) + 42f;
        float tx = (W - tw) * 0.5f;
        float ty = 16f - (1f - k) * 8f;
        int dot = toastError ? t.error : t.accent;

        HarnessNvg.dropShadow(tx, ty, tw, 32f, 16f, 14f, 4f, HarnessNvg.fade(0x55000000, k));
        HarnessNvg.roundedRect(tx, ty, tw, 32f, 16f, HarnessNvg.fade(t.menuFill, k));
        HarnessNvg.strokeRoundedRect(tx, ty, tw, 32f, 16f, 1f, HarnessNvg.fade(t.borderL3, k));
        HarnessNvg.circle(tx + 15f, ty + 16f, 3.8f, HarnessNvg.fade(dot, k));
        HarnessNvg.text(HarnessNvg.medium(), toastText, tx + 26f, ty + 16f, 12.5f, HarnessNvg.fade(t.textPrimary, k));
    }

    // ---- 7. Actions, Input & Helpers ----------------------------------------------------------

    public void setMainPage(MainPage target) {
        if (this.page != target) {
            this.page = target;
            this.pageScroll = 0f;
            this.pageTargetScroll = 0f;
            this.secondarySearchQuery = "";
            this.secondarySearchFocused = false;
        }
    }

    public void openSettings(int category) {
        this.settingsOpen = true;
        this.settingsCategory = category;
        this.settingsScroll = 0f;
        this.settingsTargetScroll = 0f;
        this.editingProviderId = null;
        this.addingProvider = false;
        this.activeModalField = -1;
    }

    public void startNewSession() {
        backend().newSession();
        renameSessionId = null;
        toggledAccordions.clear();
        setMainPage(MainPage.CONVERSATION);
        convTab = ConvTab.CHAT;
        chatFollow = true;
        chatScroll = 0f;
        chatTargetScroll = 0f;
        composerFocused = true;
    }

    private void beginRenameSession(String sessionId, String currentTitle) {
        this.renameSessionId = sessionId;
        this.input = currentTitle == null ? "" : currentTitle;
        this.composerFocused = true;
        showToast("在下方输入框修改会话标题，回车保存");
    }

    public void switchBackend(AgentBackendType target) {
        if (target == null || hub.activeBackendType() == target) return;
        hub.setActiveBackend(target);
        toggledAccordions.clear();
        popover = Popover.NONE;
        showToast("已切换后端至 " + target.displayName());
    }

    public void prefillInput(String text) {
        this.input = text == null ? "" : text;
        this.lastTypedAt = System.currentTimeMillis();
        this.composerFocused = true;
        this.page = MainPage.CONVERSATION;
        updateCompletions();
    }

    public void submitPromptDirectly(String prompt) {
        this.page = MainPage.CONVERSATION;
        this.convTab = ConvTab.CHAT;
        sendToBackend(prompt);
    }

    private void submitInput() {
        String trimmed = input.trim();
        if (trimmed.isEmpty()) return;

        if (renameSessionId != null) {
            backend().renameSession(renameSessionId, trimmed);
            renameSessionId = null;
            input = "";
            updateCompletions();
            showToast("已更新会话标题");
            return;
        }

        for (String[] slash : SLASH_COMMANDS) {
            if (trimmed.equalsIgnoreCase(slash[0])) {
                input = "";
                updateCompletions();
                sendToBackend(slash[1]);
                return;
            }
        }

        if (trimmed.startsWith(".")) {
            if (Client.instance != null && Client.instance.getCommandManager() != null) {
                Client.instance.getCommandManager().executeClientCommand(trimmed);
                showToast("已执行客户端指令: " + trimmed);
            }
            input = "";
            updateCompletions();
            return;
        }

        sendToBackend(trimmed);
    }

    private void sendToBackend(String text) {
        AgentBackend active = backend();
        active.ensureLoaded();
        AgentBackendState st = active.state();
        if (st == AgentBackendState.UNCONFIGURED) {
            openSettings(1);
            showToastError("请先在「设置 · 模型」中配置 API 密钥");
            return;
        }
        if (st == AgentBackendState.STARTING) {
            showToast(active.type().displayName() + " 正在启动，请稍候…");
            return;
        }
        if (st == AgentBackendState.FAILED) {
            openSettings(4);
            showToastError(active.type().displayName() + " 启动失败，请重启或切换后端");
            return;
        }
        if (active.isThinkingCurrent()) {
            showToast("当前会话正在回复中");
            return;
        }
        input = "";
        updateCompletions();
        chatFollow = true;
        page = MainPage.CONVERSATION;
        convTab = ConvTab.CHAT;
        active.send(text);
    }

    private void updateCompletions() {
        if (input.startsWith("/") && !input.contains(" ")) {
            String q = input.toLowerCase(Locale.ROOT);
            List<String> list = new ArrayList<>();
            for (String[] sc : SLASH_COMMANDS) {
                if (sc[0].startsWith(q)) list.add(sc[0] + " — " + sc[1]);
            }
            completions = List.copyOf(list);
        } else if (input.startsWith(".") && Client.instance != null && Client.instance.getCommandManager() != null) {
            completions = Client.instance.getCommandManager().getCompletions(input);
        } else {
            completions = List.of();
        }
        completionIndex = Math.min(completionIndex, Math.max(0, completions.size() - 1));
    }

    private void applyCompletion() {
        if (completions.isEmpty()) return;
        String choice = completions.get(completionIndex);
        if (choice.startsWith("/")) {
            int sep = choice.indexOf(" — ");
            String cmd = sep > 0 ? choice.substring(0, sep) : choice;
            for (String[] sc : SLASH_COMMANDS) {
                if (sc[0].equals(cmd)) {
                    input = sc[1];
                    break;
                }
            }
        } else {
            int space = input.lastIndexOf(' ');
            if (space < 0) {
                input = (choice.startsWith(".") ? choice : "." + choice) + " ";
            } else {
                input = input.substring(0, space + 1) + choice + " ";
            }
        }
        completionIndex = 0;
        updateCompletions();
    }

    public void copyToClipboard(String content, String notice) {
        if (client != null && client.keyboard != null) {
            client.keyboard.setClipboard(content == null ? "" : content);
            showToast(notice);
        }
    }

    public String readClipboard() {
        if (client != null && client.keyboard != null) {
            String clip = client.keyboard.getClipboard();
            return clip == null ? "" : clip;
        }
        return "";
    }

    public void showToast(String text) {
        this.toastText = text;
        this.toastError = false;
        this.toastAt = System.currentTimeMillis();
    }

    public void showToastError(String text) {
        this.toastText = text;
        this.toastError = true;
        this.toastAt = System.currentTimeMillis();
    }

    // ---- Mouse & Keyboard Event Routing -------------------------------------------------------

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        updateViewportLayout();
        mouseX = toLogicalX(click.x());
        mouseY = toLogicalY(click.y());
        boolean right = click.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT;

        // 1. Check overlay hits first (Settings modal & Popovers)
        if (settingsOpen || popover != Popover.NONE) {
            for (int i = overlayHits.size() - 1; i >= 0; i--) {
                HitRegion hit = overlayHits.get(i);
                if (!hit.contains(mouseX, mouseY)) continue;
                Runnable action = right ? hit.onRight : hit.onLeft;
                if (action != null) {
                    action.run();
                    return true;
                }
            }
            if (popover != Popover.NONE) {
                popover = Popover.NONE;
                return true;
            }
            if (settingsOpen) {
                return true;
            }
        }

        // 2. Main UI hits
        for (int i = hits.size() - 1; i >= 0; i--) {
            HitRegion hit = hits.get(i);
            if (!hit.contains(mouseX, mouseY)) continue;
            Runnable action = right ? hit.onRight : hit.onLeft;
            if (action != null) {
                action.run();
                return true;
            }
        }

        // Click outside panel closes screen
        if (!fullscreen && (mouseX < 0 || mouseX > W || mouseY < 0 || mouseY > H)) {
            close();
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        updateViewportLayout();
        float lx = toLogicalX(x);
        float delta = (float) scrollY * 46f;

        if (settingsOpen) {
            settingsTargetScroll = Math.max(0f, Math.min(settingsMaxScroll, settingsTargetScroll - delta));
            return true;
        }
        if (rightPanelOpen && lx >= W - RIGHT_PANEL_W) {
            rightTargetScroll = Math.max(0f, Math.min(rightMaxScroll, rightTargetScroll - delta));
            return true;
        }
        if (page != MainPage.CONVERSATION || convTab == ConvTab.TRAJECTORY) {
            pageTargetScroll = Math.max(0f, Math.min(pageMaxScroll, pageTargetScroll - delta));
            return true;
        }
        chatTargetScroll = Math.max(0f, Math.min(chatMaxScroll, chatTargetScroll - delta));
        chatFollow = chatTargetScroll >= chatMaxScroll - 6f;
        return true;
    }

    @Override
    public boolean charTyped(CharInput event) {
        if (!event.isValidChar()) return false;
        String ch = event.asString();
        if (settingsOpen) {
            return HarnessPanels.handleModalChar(this, ch);
        }
        if (sessionSearchActive && mouseX < SIDEBAR_EXPANDED_W) {
            sessionSearchQuery += ch;
            return true;
        }
        if (secondarySearchFocused) {
            secondarySearchQuery += ch;
            return true;
        }
        if (input.length() + ch.length() <= MAX_INPUT_LEN) {
            input += ch;
            lastTypedAt = System.currentTimeMillis();
            completionIndex = 0;
            updateCompletions();
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyInput event) {
        int key = event.key();
        boolean ctrl = (event.modifiers() & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0;
        boolean shift = (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0;

        if (settingsOpen) {
            if (HarnessPanels.handleModalKey(this, key, ctrl)) return true;
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                settingsOpen = false;
                return true;
            }
            return true;
        }

        if (ctrl && key == GLFW.GLFW_KEY_COMMA) {
            openSettings(0);
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_N) {
            startNewSession();
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_P) {
            rightPanelOpen = !rightPanelOpen;
            if (rightPanelOpen && rightTab == RightTab.START) rightTab = RightTab.FILES;
            return true;
        }

        if (secondarySearchFocused) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                secondarySearchFocused = false;
                return true;
            }
            if (key == GLFW.GLFW_KEY_BACKSPACE && !secondarySearchQuery.isEmpty()) {
                secondarySearchQuery = dropLastCodePoint(secondarySearchQuery, ctrl);
                return true;
            }
            return true;
        }

        if (sessionSearchActive && !sessionSearchQuery.isEmpty() && key == GLFW.GLFW_KEY_BACKSPACE && mouseX < SIDEBAR_EXPANDED_W) {
            sessionSearchQuery = dropLastCodePoint(sessionSearchQuery, ctrl);
            return true;
        }

        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE -> {
                if (popover != Popover.NONE) {
                    popover = Popover.NONE;
                } else if (renameSessionId != null) {
                    renameSessionId = null;
                    input = "";
                } else if (!completions.isEmpty()) {
                    completions = List.of();
                } else if (!input.isEmpty()) {
                    input = "";
                    updateCompletions();
                } else if (rightPanelOpen) {
                    rightPanelOpen = false;
                } else if (page != MainPage.CONVERSATION) {
                    setMainPage(MainPage.CONVERSATION);
                } else {
                    close();
                }
                return true;
            }
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (!input.isEmpty()) {
                    input = dropLastCodePoint(input, ctrl);
                    lastTypedAt = System.currentTimeMillis();
                    updateCompletions();
                }
                return true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (shift && renameSessionId == null) {
                    if (input.length() + 1 <= MAX_INPUT_LEN) {
                        input += "\n";
                        lastTypedAt = System.currentTimeMillis();
                    }
                } else {
                    submitInput();
                }
                return true;
            }
            case GLFW.GLFW_KEY_TAB -> {
                if (!completions.isEmpty()) {
                    applyCompletion();
                    return true;
                }
            }
            case GLFW.GLFW_KEY_UP -> {
                if (!completions.isEmpty()) {
                    completionIndex = Math.floorMod(completionIndex - 1, completions.size());
                    return true;
                }
            }
            case GLFW.GLFW_KEY_DOWN -> {
                if (!completions.isEmpty()) {
                    completionIndex = Math.floorMod(completionIndex + 1, completions.size());
                    return true;
                }
            }
            case GLFW.GLFW_KEY_V -> {
                if (ctrl) {
                    String clip = readClipboard();
                    if (!clip.isEmpty()) {
                        String clean = renameSessionId != null ? clip.replaceAll("[\\r\\n]+", " ") : clip;
                        if (input.length() + clean.length() <= MAX_INPUT_LEN) {
                            input += clean;
                        } else {
                            input += clean.substring(0, Math.max(0, MAX_INPUT_LEN - input.length()));
                        }
                        lastTypedAt = System.currentTimeMillis();
                        updateCompletions();
                    }
                    return true;
                }
            }
            default -> {
            }
        }
        return super.keyPressed(event);
    }

    public static String dropLastCodePoint(String s, boolean wholeWord) {
        if (s == null || s.isEmpty()) return "";
        if (wholeWord) {
            String trimmed = s.stripTrailing();
            int sp = Math.max(trimmed.lastIndexOf(' '), trimmed.lastIndexOf('\n'));
            return sp < 0 ? "" : trimmed.substring(0, sp + 1);
        }
        return s.substring(0, s.offsetByCodePoints(s.length(), -1));
    }

    // ---- Shared UI Primitives for HarnessPanels -----------------------------------------------

    public void iconBtn(float x, float y, float w, float h, char icon, float iconSize, int color, Runnable action) {
        HarnessTheme t = theme();
        boolean hov = hover(x, y, w, h);
        if (hov) {
            HarnessNvg.roundedRect(x, y, w, h, 8f, t.sidebarHover);
        }
        HarnessNvg.drawIcon(icon, x + w * 0.5f, y + h * 0.5f, iconSize, hov ? t.textPrimary : color);
        hit(x, y, w, h, action, null);
    }

    public boolean hover(float x, float y, float w, float h) {
        if (!recordingOverlay && (settingsOpen || popover != Popover.NONE)) return false;
        return mouseX >= Math.max(x, clipX0) && mouseY >= Math.max(y, clipY0)
                && mouseX < Math.min(x + w, clipX1) && mouseY < Math.min(y + h, clipY1);
    }

    public void hit(float x, float y, float w, float h, Runnable onLeft, Runnable onRight) {
        float x0 = Math.max(x, clipX0), y0 = Math.max(y, clipY0);
        float x1 = Math.min(x + w, clipX1), y1 = Math.min(y + h, clipY1);
        if (x1 > x0 && y1 > y0) {
            HitRegion region = new HitRegion(x0, y0, x1 - x0, y1 - y0, onLeft, onRight);
            if (recordingOverlay) overlayHits.add(region);
            else hits.add(region);
        }
    }

    public void pushClip(float x, float y, float w, float h) {
        long vg = HarnessNvg.vg();
        clipStack.push(new float[]{clipX0, clipY0, clipX1, clipY1});
        clipX0 = Math.max(clipX0, x);
        clipY0 = Math.max(clipY0, y);
        clipX1 = Math.min(clipX1, x + w);
        clipY1 = Math.min(clipY1, y + h);
        nvgSave(vg);
        nvgIntersectScissor(vg, x, y, Math.max(0f, w), Math.max(0f, h));
    }

    public void popClip() {
        long vg = HarnessNvg.vg();
        nvgRestore(vg);
        if (!clipStack.isEmpty()) {
            float[] prev = clipStack.pop();
            clipX0 = prev[0];
            clipY0 = prev[1];
            clipX1 = prev[2];
            clipY1 = prev[3];
        }
    }

    public float anim(String key, float target, float speed) {
        float[] st = anims.computeIfAbsent(key, k -> new float[]{target, -1f});
        if (st[1] != frameCounter) {
            st[1] = frameCounter;
            st[0] = approach(st[0], target, speed);
        }
        return st[0];
    }

    public float approach(float cur, float target, float speed) {
        float next = cur + (target - cur) * (1f - (float) Math.exp(-speed * dt));
        return Math.abs(next - target) < 0.001f ? target : next;
    }

    private float clampX(float x, float w) {
        return Math.max(8f, Math.min(W - w - 8f, x));
    }

    private float clampY(float y, float h) {
        return Math.max(8f, Math.min(H - h - 8f, y));
    }

    private String resolveCurrentSessionTitle(List<AgentMessage> messages) {
        String sid = backend().currentSessionId();
        if (sid != null) {
            for (AgentSessionInfo s : backend().sessions()) {
                if (sid.equals(s.id()) && s.title() != null && !s.title().isBlank()) return s.title();
            }
        }
        for (AgentMessage m : messages) {
            if (m.role() == AgentMessage.Role.USER && !m.text().isBlank()) {
                return m.text().replace('\n', ' ').strip();
            }
        }
        return "新会话";
    }

    private static String combineAssistantText(List<AgentMessage> list) {
        StringBuilder sb = new StringBuilder();
        for (AgentMessage m : list) {
            if (!sb.isEmpty()) sb.append("\n\n");
            sb.append(m.text());
        }
        return sb.toString();
    }

    private static List<String> limitLines(List<String> lines, int max) {
        if (lines.size() <= max) return lines;
        List<String> sub = new ArrayList<>(lines.subList(0, max));
        sub.set(max - 1, sub.get(max - 1) + " …");
        return sub;
    }

    private static <T> void toggleSet(Set<T> set, T key) {
        if (!set.remove(key)) set.add(key);
    }

    private static String formatRelativeAge(long updatedAtMillis) {
        long sec = Math.max(0L, (System.currentTimeMillis() - updatedAtMillis) / 1000L);
        if (sec < 60L) return "刚刚";
        long min = sec / 60L;
        if (min < 60L) return min + "分钟";
        long hr = min / 60L;
        if (hr < 24L) return hr + "小时";
        return (hr / 24L) + "天";
    }

    private static float easeOutCubic(float t) {
        float inv = 1f - Math.max(0f, Math.min(1f, t));
        return 1f - inv * inv * inv;
    }
}
