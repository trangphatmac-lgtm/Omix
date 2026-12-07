package cn.omix.ui.agent;

import cn.omix.Client;
import cn.omix.script.ScriptManager;
import cn.omix.ui.agent.render.AgentIcons;
import cn.omix.ui.agent.render.AgentRender2D;
import cn.omix.ui.agent.render.AgentUiFont;
import cn.omix.util.ai.agent.AgentBackend;
import cn.omix.util.ai.agent.AgentBackendState;
import cn.omix.util.ai.agent.AgentBackendType;
import cn.omix.util.ai.agent.AgentFrontendType;
import cn.omix.util.ai.agent.AgentHub;
import cn.omix.util.ai.agent.AgentMessage;
import cn.omix.util.ai.agent.AgentModelOption;
import cn.omix.util.ai.agent.AgentSessionInfo;
import cn.omix.util.ai.agent.AgentUsage;
import cn.omix.util.ai.codex.CodexAccount;
import cn.omix.util.ai.codex.CodexAgentBackend;
import cn.omix.util.ai.agent.HarnessAgentBackend;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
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

import static cn.omix.ui.agent.CodexTheme.*;

/**
 * 1:1 visual replica of CodexClickgui's Codex desktop app ({@code 1551x1115}), re-architected
 * purely as an AI Agent frontend connected to Omix's decoupled {@link AgentHub} and any active
 * {@link AgentBackend} ({@link AgentBackendType#CODEX} or {@link AgentBackendType#HARNESS}).
 */
public class CodexAgentScreen extends Screen {
    private static final float RAIL_W = 64, SIDEBAR_W = 303, PANEL_TOP = 54, PANEL_BOTTOM = 1110, PANEL_RIGHT = 1547;
    private static final float PANE_W = 404;
    private static final float CARDS_TOP = 640, CARDS_BOTTOM = 900, CARD_H = 104, CARD_GAP = 12;
    private static final float[] MENU_X = {153, 218, 283, 347};
    private static final String[] MENUS = {"文件", "编辑", "视图", "帮助"};
    private static final float ACCOUNT_PANEL_W = 680, ACCOUNT_PANEL_H = 515;
    private static final float USAGE_POPUP_W = 380, USAGE_POPUP_H = 252;
    private static final int PINK = 0xFFEC4899;
    private static final int MAX_INPUT = 2000;
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("MM-dd");

    protected final AgentHub hub;
    protected final float W, H;
    protected final float accountPanelX, accountPanelY;
    protected float usagePopupX = 388, usagePopupY = 128;

    protected static boolean sidebarOpen = true, routingOpen = true, chatsOpen = true, archivedOpen = false;

    protected enum View { HOME, CHAT, SCRIPTS, TOOLS, BACKENDS }

    protected record QuickCard(char icon, String title, String subtitle, String badge, Runnable action) {
    }

    protected record ScriptEntry(String id, boolean loaded, boolean changed, List<String> tools, String jobState) {
    }

    protected record InspectItem(
            String kind,
            char icon,
            String title,
            String subtitle,
            String badge,
            boolean error,
            List<String[]> sections,
            String copyPayload,
            String primaryLabel,
            Runnable primaryAction,
            String secondaryLabel,
            Runnable secondaryAction
    ) {
    }

    protected View view = View.HOME;
    protected final Deque<View> back = new ArrayDeque<>(), forward = new ArrayDeque<>();

    protected String input = "";
    protected List<String> completions = List.of();
    protected int completionIndex;
    protected String accountInput = "";
    protected boolean accountFieldFocused;
    protected String accountFieldCache = null;
    protected List<String> accountFieldLines = List.of();

    protected InspectItem inspected;
    protected InspectItem paneCache;
    protected int openMenu = -1;
    protected int lastMenu = -1;
    protected boolean accountOpen;
    protected boolean modelOpen;
    protected boolean usageOpen;
    protected boolean chatFollow = true;
    protected final Set<Integer> expandedThinking = new HashSet<>();
    protected String renamePendingSessionId;

    protected String toast = "";
    protected long toastAt;
    protected boolean toastError;
    protected long viewChangedAt = System.currentTimeMillis();
    protected String heroText = "", heroPrevious = "";
    protected long heroChangedAt;

    protected float scroll, targetScroll, maxScroll;
    protected float inspectorScroll, inspectorTarget, inspectorMax;
    protected float open;
    protected boolean closing;
    protected long lastFrame, typedAt;
    protected final long openedAt = System.currentTimeMillis();

    // Cached Java script list (refreshed every ~750ms)
    private List<ScriptEntry> cachedScripts = List.of();
    private long scriptsFetchedAt;

    // Frame state.
    protected float s, alpha, mouseX = -1, mouseY = -1, dt;
    protected int originX, originY, frame;
    protected final Map<Object, float[]> animations = new HashMap<>();
    protected final List<Hit> hits = new ArrayList<>();
    protected final Deque<float[]> clips = new ArrayDeque<>();
    protected float clipX0 = -1e9f, clipY0 = -1e9f, clipX1 = 1e9f, clipY1 = 1e9f;

    protected record Hit(float x, float y, float w, float h, Runnable left, Runnable right) {
        boolean contains(float px, float py) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }
    }

    public CodexAgentScreen(AgentHub hub) {
        this(hub, 1551, 1115);
    }

    protected CodexAgentScreen(AgentHub hub, float designWidth, float designHeight) {
        super(Text.literal("Omix Agent · Codex"));
        this.hub = hub;
        this.W = designWidth;
        this.H = designHeight;
        this.accountPanelX = Math.round((W - ACCOUNT_PANEL_W) / 2);
        this.accountPanelY = Math.round((H - ACCOUNT_PANEL_H) / 2);
        hub.activeBackend().ensureLoaded();
        if (!hub.activeBackend().messages().isEmpty()) {
            this.view = View.CHAT;
        }
    }

    protected AgentBackend backend() {
        return hub.activeBackend();
    }

    protected CodexAgentBackend codexBackend() {
        return hub.codexBackend();
    }

    protected HarnessAgentBackend harnessBackend() {
        return hub.harnessBackend();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
    }

    @Override
    public void close() {
        closing = true;
    }

    // ---- frame --------------------------------------------------------------------------------

    @Override
    public void render(DrawContext g, int guiMouseX, int guiMouseY, float partialTick) {
        long now = System.nanoTime();
        dt = lastFrame == 0 ? 1 / 60f : Math.min(0.1f, (now - lastFrame) / 1.0e9f);
        lastFrame = now;
        frame++;
        open = approach(open, closing ? 0 : 1, closing ? 20 : 11);
        if (closing && open < 0.02f) {
            if (client != null) client.setScreen(null);
            return;
        }
        alpha = ease(open);

        int guiScale = client.getWindow().getScaleFactor();
        int fbWidth = client.getWindow().getFramebufferWidth();
        int fbHeight = client.getWindow().getFramebufferHeight();
        float fit = Math.min(fbWidth * 0.95f / W, fbHeight * 0.95f / H);
        s = Math.min(AgentUiFont.useScale(fit), fit);
        originX = snap(Math.round((fbWidth - W * s) / 2f), guiScale);
        originY = snap(Math.round((fbHeight - H * s) / 2f), guiScale);
        mouseX = toDesignX(guiMouseX);
        mouseY = toDesignY(guiMouseY);
        hits.clear();

        scroll = approach(scroll, targetScroll, 18);
        inspectorScroll = approach(inspectorScroll, inspectorTarget, 18);

        g.getMatrices().pushMatrix();
        g.getMatrices().translate(originX / (float) guiScale, originY / (float) guiScale);
        g.getMatrices().scale(s / guiScale, s / guiScale);
        float zoom = 0.965f + 0.035f * alpha;
        g.getMatrices().translate(W / 2, H / 2 + (1 - alpha) * 14);
        g.getMatrices().scale(zoom, zoom);
        g.getMatrices().translate(-W / 2, -H / 2);

        drawWindow(g);

        g.getMatrices().popMatrix();
    }

    protected void drawWindow(DrawContext g) {
        AgentRender2D.shadow(g, 0, 0, W, H, 10, 56, 18, c(0x90000000));
        AgentRender2D.shadow(g, 0, 0, W, H, 10, 8, 2, c(0x60000000));
        AgentRender2D.roundedRect(g, 0, 0, W, H, 10, c(CHROME));

        float sidebar = anim("sidebar", sidebarOpen ? 1 : 0, 14);
        float sidebarW = SIDEBAR_W * ease(sidebar);
        float mainX = RAIL_W + sidebarW;

        drawTitleBar(g);
        drawRail(g);

        AgentRender2D.roundedRect(g, RAIL_W, PANEL_TOP, PANEL_RIGHT - RAIL_W, PANEL_BOTTOM - PANEL_TOP, 14, c(MAIN));
        if (sidebarW > 1) {
            pushClip(g, RAIL_W, PANEL_TOP, sidebarW, PANEL_BOTTOM - PANEL_TOP);
            AgentRender2D.roundedRect(g, RAIL_W, PANEL_TOP, SIDEBAR_W + 20, PANEL_BOTTOM - PANEL_TOP, 14, c(SIDEBAR));
            drawSidebar(g, RAIL_W - (SIDEBAR_W - sidebarW));
            popClip(g);
            AgentRender2D.rect(g, mainX - 1, PANEL_TOP, 1, PANEL_BOTTOM - PANEL_TOP, c(SIDEBAR_DIVIDER));
        }
        AgentRender2D.roundedOutline(g, RAIL_W, PANEL_TOP, PANEL_RIGHT - RAIL_W, PANEL_BOTTOM - PANEL_TOP, 14, 1,
                c(PANEL_BORDER));

        drawMain(g, mainX);
        AgentRender2D.roundedOutline(g, 0, 0, W, H, 10, 1, c(WINDOW_BORDER));
        drawMenuDropdown(g);
        drawAccountPopup(g);
        drawEffortPopup(g, effortStyle());
        drawUsagePopup(g);
    }

    // ---- title bar ----------------------------------------------------------------------------

    protected void drawTitleBar(DrawContext g) {
        iconButton(g, AgentIcons.ARROW_LEFT, 25, 23, 34, back.isEmpty() ? 0xFF4C4D54 : ICON, this::goBack);
        iconButton(g, AgentIcons.ARROW_RIGHT, 68, 23, 34, forward.isEmpty() ? 0xFF4C4D54 : ICON, this::goForward);
        iconButton(g, AgentIcons.PANEL_LEFT, 110, 23, 34, ICON, () -> sidebarOpen = !sidebarOpen);

        for (int i = 0; i < MENUS.length; i++) {
            float w = AgentUiFont.SEMIBOLD.width(MENUS[i]);
            float x = MENU_X[i];
            boolean active = openMenu == i;
            float t = anim("menu" + i, active || hover(x - 8, 8, w + 16, 30) ? 1 : 0, 18);
            AgentRender2D.roundedRect(g, x - 8, 8, w + 16, 30, 6, c(AgentRender2D.fade(0xFF30313B, t)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, MENUS[i], x, 23, c(AgentRender2D.mix(ICON, TEXT_SIDEBAR, t)));
            final int index = i;
            hit(x - 8, 8, w + 16, 30, () -> openMenu = openMenu == index ? -1 : index, null);
        }

        windowButton(g, AgentIcons.MINUS, 1408, 0xFFC8C8CA, false, this::close);
        windowButton(g, AgentIcons.SQUARE, 1465, 0xFFC8C8CA, false, () -> sidebarOpen = !sidebarOpen);
        windowButton(g, AgentIcons.X, 1522, 0xFFFFFFFF, true, this::close);
    }

    protected void windowButton(DrawContext g, char icon, float cx, int color, boolean isClose, Runnable action) {
        float x = cx - 28, w = 57;
        float t = anim("win" + icon, hover(x, 0, w, 46) ? 1 : 0, 20);
        int bg = isClose ? CLOSE_HOVER : 0xFF30313B;
        if (isClose) {
            pushClip(g, x, 0, w, 46);
            AgentRender2D.roundedRect(g, x, 0, w + 10, 56, 10, c(AgentRender2D.fade(bg, t)));
            popClip(g);
        } else {
            AgentRender2D.rect(g, x, 0, w, 46, c(AgentRender2D.fade(bg, t)));
        }
        AgentUiFont.ICON_S.icon(g, icon, cx, 23, c(color));
        hit(x, 0, w, 46, action, null);
    }

    protected void iconButton(DrawContext g, char icon, float cx, float cy, float size, int color, Runnable action) {
        float t = anim("icon" + icon + cx + cy, hover(cx - size / 2, cy - size / 2, size, size) ? 1 : 0, 18);
        AgentRender2D.roundedRect(g, cx - size / 2, cy - size / 2, size, size, 8, c(AgentRender2D.fade(0xFF30313B, t)));
        AgentUiFont.ICON_M.icon(g, icon, cx, cy, c(AgentRender2D.mix(color, TEXT_SIDEBAR, t * 0.6f)));
        hit(cx - size / 2, cy - size / 2, size, size, action, null);
    }

    // ---- rail ---------------------------------------------------------------------------------

    protected void drawRail(DrawContext g) {
        View[] railViews = {View.HOME, View.CHAT, View.SCRIPTS, View.TOOLS, View.BACKENDS};
        char[] railIcons = {AgentIcons.HOUSE, AgentIcons.MESSAGE_CIRCLE, AgentIcons.TERMINAL, AgentIcons.SLIDERS, AgentIcons.BLOCKS};

        float activeY = -1;
        float y = 87;
        float[] ys = new float[railViews.length];
        for (int i = 0; i < railViews.length; i++) {
            ys[i] = y;
            if (view == railViews[i]) activeY = y;
            y += 55;
        }
        float separatorY = y - 22;
        float toggleY = separatorY + 33;

        float shownY = anim("railActive", activeY < 0 ? -200 : activeY, 16);
        float shown = anim("railActiveAlpha", activeY < 0 ? 0 : 1, 16);
        if (shown > 0.01f) {
            AgentRender2D.roundedRect(g, 11, shownY - 22, 42, 44, 10, c(AgentRender2D.fade(RAIL_ACTIVE, shown)));
        }

        for (int i = 0; i < railViews.length; i++) {
            View target = railViews[i];
            railIcon(g, railIcons[i], ys[i], activeY == ys[i], () -> navigate(target));
        }
        AgentRender2D.rect(g, 19, separatorY, 28, 1, c(0xFF3A3B45));
        railIcon(g, AgentIcons.LAYOUT_GRID, toggleY, false, () -> sidebarOpen = !sidebarOpen);
        railIcon(g, AgentIcons.ROTATE_CCW, toggleY + 55, false, () -> {
            backend().refresh();
            scriptsFetchedAt = 0;
            showToast("已刷新 " + backend().type().displayName() + " 状态");
        });

        // Account & Backend bubble.
        String name = client != null && client.getSession() != null ? client.getSession().getUsername() : "OM";
        String initials = name.length() >= 2 ? name.substring(0, 2).toUpperCase(Locale.ROOT) : "OM";
        AgentRender2D.circle(g, 32.5f, 1082.5f, 14.5f, c(AVATAR));
        AgentUiFont.SMALL.drawCentered(g, initials, 32.5f, 1082.5f, c(0xFFE8DDF0));
        hit(16, 1066, 33, 33, () -> accountOpen = !accountOpen, null);
    }

    protected void railIcon(DrawContext g, char icon, float cy, boolean active, Runnable action) {
        boolean hovered = hover(11, cy - 22, 42, 44);
        float t = anim("rail" + icon, active ? 1 : hovered ? 0.55f : 0, 18);
        AgentUiFont.ICON_L.icon(g, icon, 32, cy, c(AgentRender2D.mix(ICON, TEXT, t)));
        hit(11, cy - 22, 42, 44, action, null);
    }

    // ---- sidebar ------------------------------------------------------------------------------

    protected void drawSidebar(DrawContext g, float x0) {
        float dx = x0 - RAIL_W;
        String title = "Omix Agent";
        AgentUiFont.TITLE.drawMiddle(g, title, 86 + dx, 87, c(TEXT));
        float chevX = 86 + dx + AgentUiFont.TITLE.width(title) + 14;
        AgentUiFont.ICON_S.icon(g, AgentIcons.CHEVRON_DOWN, chevX, 88, c(ICON));
        hit(80 + dx, 70, AgentUiFont.TITLE.width(title) + 32, 34, () -> accountOpen = !accountOpen, null);

        iconButton(g, AgentIcons.BELL, 292 + dx, 88, 32, ICON, () -> usageOpen = !usageOpen);
        iconButton(g, AgentIcons.SEARCH, 334 + dx, 88, 32, ICON, () -> {
            input = "";
            navigate(View.TOOLS);
        });

        sidebarRow(g, dx, 139, AgentIcons.SQUARE_PEN, "开始新对话", null,
                view == View.CHAT && backend().messages().isEmpty(), this::startNewChat);

        float y = 192;
        float routing = sectionHeader(g, dx, y, "后端与界面", routingOpen, () -> routingOpen = !routingOpen, "routing");
        y += 28;
        float routingH = 5 * 38;
        if (routing > 0.01f) {
            pushClip(g, RAIL_W, y, SIDEBAR_W, routingH * routing);
            float rowY = y + 17 - (1 - routing) * 10;
            sidebarRow(g, dx, rowY, AgentIcons.GLOBE, "后端 · Harness",
                    hub.activeBackendType() == AgentBackendType.HARNESS ? "使用中" : null,
                    hub.activeBackendType() == AgentBackendType.HARNESS,
                    () -> switchBackend(AgentBackendType.HARNESS));
            rowY += 38;
            sidebarRow(g, dx, rowY, AgentIcons.TERMINAL, "后端 · Codex",
                    hub.activeBackendType() == AgentBackendType.CODEX ? "使用中" : null,
                    hub.activeBackendType() == AgentBackendType.CODEX,
                    () -> switchBackend(AgentBackendType.CODEX));
            rowY += 38;
            sidebarRow(g, dx, rowY, AgentIcons.LAPTOP, "界面 · DeepSeek Harness", null, false,
                    () -> switchFrontend(AgentFrontendType.HARNESS));
            rowY += 38;
            sidebarRow(g, dx, rowY, AgentIcons.BLOCKS, "界面 · ZCode GUI", null, false,
                    () -> switchFrontend(AgentFrontendType.ZCODE));
            rowY += 38;
            sidebarRow(g, dx, rowY, AgentIcons.SLIDERS, "Java 脚本与工具",
                    String.valueOf(backend().toolNames().size()),
                    view == View.SCRIPTS || view == View.TOOLS,
                    () -> navigate(View.SCRIPTS));
            popClip(g);
        }
        y += routingH * routing + 24;

        float chats = sectionHeader(g, dx, y, "对话", chatsOpen, () -> chatsOpen = !chatsOpen, "chats");
        y += 28;
        List<AgentSessionInfo> sessions = backend().sessions();
        List<AgentSessionInfo> archived = backend().archivedSessions();
        int archiveRows = 1 + (archivedOpen ? Math.max(1, archived.size()) : 0);
        float chatsH = (Math.max(1, sessions.size()) + archiveRows) * 38;
        if (chats > 0.01f) {
            pushClip(g, RAIL_W, y, SIDEBAR_W, Math.min(chatsH * chats, PANEL_BOTTOM - y - 10));
            float rowY = y + 17 - (1 - chats) * 10;
            if (sessions.isEmpty()) {
                AgentUiFont.SMALL.drawMiddle(g, "还没有对话记录", 115 + dx, rowY, c(TEXT_MUTED));
                rowY += 38;
            }
            for (AgentSessionInfo session : sessions) {
                String sessionTitle = AgentUiFont.SEMIBOLD.ellipsize(session.title(), 126);
                String when = session.running() ? "运行中"
                        : DAY_FMT.format(Instant.ofEpochMilli(session.updatedAt()).atZone(ZoneId.systemDefault()));
                boolean rowHover = hover(76 + dx, rowY - 18, 280, 36);
                boolean active = session.id().equals(backend().currentSessionId()) && view == View.CHAT;
                sidebarRow(g, dx, rowY, AgentIcons.MESSAGE_CIRCLE, sessionTitle, rowHover ? null : when, active, () -> {
                    renamePendingSessionId = null;
                    backend().openSession(session.id());
                    view = View.CHAT;
                    chatFollow = true;
                }, () -> {
                    renamePendingSessionId = session.id();
                    input = "";
                    updateCompletions();
                    showToast("在下方输入新标题，回车确认");
                });
                if (rowHover) drawArchiveButton(g, dx, rowY, session.id());
                rowY += 38;
            }
            sidebarRow(g, dx, rowY, AgentIcons.FOLDER, "已归档",
                    archived.isEmpty() ? null : String.valueOf(archived.size()), archivedOpen,
                    () -> archivedOpen = !archivedOpen);
            rowY += 38;
            if (archivedOpen && archived.isEmpty()) {
                AgentUiFont.SMALL.drawMiddle(g, "没有归档的对话", 115 + dx, rowY, c(TEXT_MUTED));
            }
            for (AgentSessionInfo session : archived) {
                if (!archivedOpen) break;
                String sessionTitle = AgentUiFont.SEMIBOLD.ellipsize(session.title(), 128);
                String when = DAY_FMT.format(Instant.ofEpochMilli(session.updatedAt()).atZone(ZoneId.systemDefault()));
                sidebarRow(g, dx, rowY, AgentIcons.ROTATE_CCW, sessionTitle, when, false, () -> {
                    String result = backend().unarchiveSession(session.id());
                    showToast(result);
                    if (result.startsWith("已恢复")) {
                        backend().openSession(session.id());
                        view = View.CHAT;
                        chatFollow = true;
                    }
                });
                rowY += 38;
            }
            popClip(g);
        }
    }

    protected void drawArchiveButton(DrawContext g, float dx, float rowY, String sessionId) {
        float bx = 76 + dx + 280 - 34, by = rowY;
        boolean btnHover = hover(bx - 4, by - 11, 26, 22);
        float t = anim("arch" + sessionId, btnHover ? 1 : 0, 14);
        AgentRender2D.roundedRect(g, bx - 4, by - 11, 26, 22, 6, c(AgentRender2D.fade(ITEM_HOVER, t)));
        AgentUiFont.ICON_S.icon(g, AgentIcons.FOLDER, bx + 9, by,
                c(AgentRender2D.mix(TEXT_MUTED, TEXT, Math.max(t, 0.35f))));
        hit(bx - 4, by - 11, 26, 22, () -> {
            if (backend().isRunningSession(sessionId)) {
                showToast("该对话有后台任务进行中，完成后再归档");
                return;
            }
            showToast(backend().archiveSession(sessionId));
        }, null);
    }

    protected float sectionHeader(DrawContext g, float dx, float cy, String label, boolean expanded,
                                  Runnable toggle, String key) {
        float t = anim("section" + key, expanded ? 1 : 0, 14);
        float w = AgentUiFont.SEMIBOLD.width(label);
        boolean hovered = hover(76 + dx, cy - 16, w + 50, 32);
        float h = anim("sectionHover" + key, hovered ? 1 : 0, 18);
        AgentUiFont.SEMIBOLD.drawMiddle(g, label, 86 + dx, cy, c(AgentRender2D.mix(TEXT_SECTION, TEXT_SIDEBAR, h)));
        float chevronX = 86 + dx + w + 14, chevronY = cy + 1;
        g.getMatrices().pushMatrix();
        g.getMatrices().translate(chevronX, chevronY);
        g.getMatrices().rotate((float) (Math.PI / 2 * ease(t)));
        g.getMatrices().translate(-chevronX, -chevronY);
        AgentUiFont.ICON_S.icon(g, AgentIcons.CHEVRON_RIGHT, chevronX, chevronY,
                c(AgentRender2D.mix(TEXT_SECTION, TEXT_SIDEBAR, h)));
        g.getMatrices().popMatrix();
        hit(76 + dx, cy - 16, w + 50, 32, toggle, null);
        return ease(t);
    }

    protected void sidebarRow(DrawContext g, float dx, float cy, char icon, String label, String trailing,
                              boolean active, Runnable action) {
        sidebarRow(g, dx, cy, icon, label, trailing, active, action, null);
    }

    protected void sidebarRow(DrawContext g, float dx, float cy, char icon, String label, String trailing,
                              boolean active, Runnable action, Runnable right) {
        float x = 76 + dx, w = 280, h = 36;
        boolean hovered = hover(x, cy - h / 2, w, h);
        float t = anim("row" + label + cy, active ? 1 : hovered ? 0.6f : 0, 18);
        int bg = active ? ITEM_ACTIVE : ITEM_HOVER;
        AgentRender2D.roundedRect(g, x, cy - h / 2, w, h, 8, c(AgentRender2D.fade(bg, t)));
        AgentUiFont.ICON_S.icon(g, icon, 95 + dx, cy, c(active ? TEXT : 0xFFC2C2C1));
        AgentUiFont.SEMIBOLD.drawMiddle(g, label, 115 + dx, cy, c(active ? TEXT : TEXT_SIDEBAR));
        if (trailing != null) AgentUiFont.SMALL.drawRight(g, trailing, x + w - 12, cy, c(TEXT_MUTED));
        hit(x, cy - h / 2, w, h, action, right);
    }

    // ---- main area ----------------------------------------------------------------------------

    protected void drawMain(DrawContext g, float mainX) {
        float pane = ease(anim("pane", inspected != null ? 1 : 0, 13));
        float paneX = PANEL_RIGHT - PANE_W * pane;
        float contentRight = PANEL_RIGHT - PANE_W * pane;
        float cx = (mainX + contentRight) / 2;
        float composerW = Math.min(920, contentRight - mainX - 80);
        float composerX = cx - composerW / 2;

        drawHeader(g, mainX);
        if (view == View.CHAT) {
            drawChat(g, composerX, composerW, 130, 908);
        } else {
            drawHero(g, cx);
            drawViewCards(g, composerX, composerW);
        }
        drawComposer(g, composerX, 968, composerW, 122);
        if (pane > 0.002f) drawPane(g, paneX, pane);
        drawToast(g, (mainX + PANEL_RIGHT) / 2);
    }

    protected void drawHeader(DrawContext g, float mainX) {
        float tabX = mainX + 17;
        AgentRender2D.roundedRect(g, tabX, 68, 326, 40, 8, c(TAB));
        AgentRender2D.roundedOutline(g, tabX, 68, 326, 40, 8, 1, c(TAB_BORDER));
        char icon = switch (view) {
            case HOME -> AgentIcons.HOUSE;
            case CHAT -> AgentIcons.MESSAGE_CIRCLE;
            case SCRIPTS -> AgentIcons.TERMINAL;
            case TOOLS -> AgentIcons.SLIDERS;
            case BACKENDS -> AgentIcons.BLOCKS;
        };
        AgentUiFont.ICON_S.icon(g, icon, tabX + 22, 88, c(TEXT));
        AgentUiFont.SEMIBOLD.drawMiddle(g, AgentUiFont.SEMIBOLD.ellipsize(viewTitle(), 268), tabX + 38, 88, c(TEXT));
        iconButton(g, AgentIcons.PLUS, mainX + 373, 88, 32, ICON, this::startNewChat);

        // Top-right: inspector toggle + backend switcher quick button.
        float t = anim("paneButton", hover(1455, 70, 35, 35) || inspected != null ? 1 : 0, 18);
        AgentRender2D.roundedRect(g, 1455, 70, 35, 35, 8, c(AgentRender2D.mix(BUTTON, 0xFF3B3D49, t)));
        AgentUiFont.ICON_S.icon(g, AgentIcons.PANEL_RIGHT, 1472.5f, 87.5f, c(AgentRender2D.mix(ICON, TEXT, t)));
        hit(1455, 70, 35, 35, () -> {
            if (inspected != null) inspected = null;
            else inspectBackend(backend());
        }, null);
        iconButton(g, AgentIcons.BLOCKS, 1515, 88, 32, ICON, () -> navigate(View.BACKENDS));

        AgentRender2D.rect(g, mainX, 119, PANEL_RIGHT - mainX, 1, c(HEADER_DIVIDER));
    }

    protected String viewTitle() {
        return switch (view) {
            case HOME -> "Omix Agent · " + backend().type().displayName();
            case CHAT -> "对话 · " + backend().type().displayName();
            case SCRIPTS -> "Java 脚本系统";
            case TOOLS -> "可用 Agent 工具 (" + backend().toolNames().size() + ")";
            case BACKENDS -> "多前端 × 多后端架构";
        };
    }

    protected void drawHero(DrawContext g, float cx) {
        float breathe = 1 + 0.018f * (float) Math.sin((System.currentTimeMillis() - openedAt) / 700.0);
        g.getMatrices().pushMatrix();
        g.getMatrices().translate(cx, 492);
        g.getMatrices().scale(breathe, breathe);
        drawLogo(g, 1);
        g.getMatrices().popMatrix();

        String text = heroLine();
        if (!text.equals(heroText)) {
            heroPrevious = heroText;
            heroText = text;
            heroChangedAt = System.currentTimeMillis();
        }
        float t = ease(Math.min(1, (System.currentTimeMillis() - heroChangedAt) / 280f));
        if (t < 1 && !heroPrevious.isEmpty()) drawHeadline(g, heroPrevious, cx, 579 - 10 * t, 1 - t);
        drawHeadline(g, heroText, cx, 579 + 10 * (1 - t), heroPrevious.isEmpty() ? 1 : t);
    }

    protected String heroLine() {
        return switch (view) {
            case HOME -> "你想让 \u0001" + backend().type().displayName() + "\u0001 帮你做什么?";
            case SCRIPTS -> "管理工作区中的 \u0001Java 脚本\u0001 与热重载";
            case TOOLS -> "当前由 \u0001" + backend().type().displayName() + "\u0001 接入的工具";
            case BACKENDS -> "自由组合 \u0001多前端 × 多后端\u0001 Agent 引擎";
            case CHAT -> "与 \u0001" + backend().type().displayName() + "\u0001 对话";
        };
    }

    protected void drawHeadline(DrawContext g, String line, float cx, float cy, float fade) {
        String[] parts = line.split("\u0001", -1);
        float total = 0;
        for (String part : parts) total += AgentUiFont.HERO.width(part);
        float x = cx - total / 2;
        for (int i = 0; i < parts.length; i++) {
            float w = AgentUiFont.HERO.width(parts[i]);
            AgentUiFont.HERO.drawMiddle(g, parts[i], x, cy, c(AgentRender2D.fade(TEXT, fade)));
            if (i % 2 == 1) {
                for (float d = 0; d < w; d += 4) {
                    AgentRender2D.rect(g, x + d, cy + 18, Math.min(2, w - d), 1.2f,
                            c(AgentRender2D.fade(0xFF8A8B91, fade)));
                }
            }
            x += w;
        }
    }

    /** Exact 8-petal Codex blossom logo with prompt chevron inside. */
    protected void drawLogo(DrawContext g, float scale) {
        int petals = 8;
        float orbit = 17 * scale, radius = 13 * scale, stroke = 2.4f * scale;
        for (int i = 0; i < petals; i++) {
            double a = Math.PI * 2 * i / petals + Math.PI / 8;
            AgentRender2D.circle(g, (float) Math.cos(a) * orbit, (float) Math.sin(a) * orbit, radius, c(LOGO));
        }
        for (int i = 0; i < petals; i++) {
            double a = Math.PI * 2 * i / petals + Math.PI / 8;
            AgentRender2D.circle(g, (float) Math.cos(a) * orbit, (float) Math.sin(a) * orbit, radius - stroke, c(MAIN));
        }
        AgentRender2D.circle(g, 0, 0, orbit, c(MAIN));
        AgentRender2D.line(g, -11 * scale, -7 * scale, -4 * scale, 0, stroke, c(LOGO));
        AgentRender2D.line(g, -4 * scale, 0, -11 * scale, 7 * scale, stroke, c(LOGO));
        AgentRender2D.line(g, 0, 8 * scale, 11 * scale, 8 * scale, stroke, c(LOGO));
    }

    // ---- cards grid (Home / Scripts / Tools / Backends) ---------------------------------------

    protected void drawViewCards(DrawContext g, float x, float w) {
        List<QuickCard> cards = buildCardsForView();
        int columns = w >= 780 ? 3 : 2;
        float cardW = (w - CARD_GAP * (columns - 1)) / columns;
        int rows = (cards.size() + columns - 1) / columns;
        float total = Math.max(0, rows * (CARD_H + CARD_GAP) - CARD_GAP);
        float area = CARDS_BOTTOM - CARDS_TOP;
        maxScroll = Math.max(0, total - area);
        targetScroll = Math.max(0, Math.min(targetScroll, maxScroll));

        if (cards.isEmpty()) {
            String empty = view == View.SCRIPTS ? "Workspace/scripts 中还没有 Java 脚本，可以在下方让 Agent 帮你写一个"
                    : "当前暂无项目";
            AgentUiFont.BODY.drawCentered(g, empty, x + w / 2, CARDS_TOP + 40, c(TEXT_MUTED));
            return;
        }

        pushClip(g, x - 8, CARDS_TOP - 8, w + 16, area + 16);
        long since = System.currentTimeMillis() - viewChangedAt;
        for (int i = 0; i < cards.size(); i++) {
            int row = i / columns, column = i % columns;
            float cardX = x + column * (cardW + CARD_GAP);
            float cardY = CARDS_TOP + row * (CARD_H + CARD_GAP) - scroll;
            if (cardY > CARDS_BOTTOM + 8 || cardY + CARD_H < CARDS_TOP - 8) continue;
            float appear = ease(Math.max(0, Math.min(1, (since - i * 45) / 260f)));
            drawQuickCard(g, cards.get(i), cardX, cardY + (1 - appear) * 14, cardW, appear, i);
        }
        popClip(g);

        if (maxScroll > 0) {
            float barH = Math.max(30, area * area / total);
            float barY = CARDS_TOP + (area - barH) * (scroll / maxScroll);
            AgentRender2D.roundedRect(g, x + w + 14, barY, 4, barH, 2, c(0x40FFFFFF));
        }
    }

    private List<QuickCard> buildCardsForView() {
        List<QuickCard> out = new ArrayList<>();
        if (view == View.HOME) {
            out.add(new QuickCard(AgentIcons.TERMINAL, "编写 Java 脚本",
                    "基于 Omix Java Script SDK 创建模块、指令或自定义工具", "Java SDK",
                    () -> prefillPrompt("帮我在 Workspace/scripts 下创建一个新的 Java 脚本，先用 script_list 和 script_reference 查看规范。")));
            out.add(new QuickCard(AgentIcons.EYE, "检查游戏状态",
                    "读取当前世界、玩家状态、背包容器和已启用的模块", "Game Bridge",
                    () -> prefillPrompt("检查当前游戏状态、玩家坐标与生命值，并汇总已启用的模块。")));
            out.add(new QuickCard(AgentIcons.BUG, "数据包抓包诊断",
                    "配置数据包日志并分析最近收发的 Minecraft 协议包", "Packet Log",
                    () -> prefillPrompt("帮我开启数据包日志抓取并分析最近的收发包情况。")));
            out.add(new QuickCard(AgentIcons.FOLDER, "工作区代码审计",
                    "检索、阅读并编辑 Omix Workspace 中的文件与脚本", "Workspace",
                    () -> prefillPrompt("列出当前工作区的文件结构，并说明已有脚本的职责。")));
            out.add(new QuickCard(AgentIcons.BLOCKS, "切换后端 / 前端",
                    "当前: " + backend().type().displayName() + " · 支持热切换任意组合", "3×2 架构",
                    () -> navigate(View.BACKENDS)));
            out.add(new QuickCard(AgentIcons.MESSAGE_CIRCLE, "进入对话流",
                    backend().statusDetail(), backend().state().name(),
                    () -> navigate(View.CHAT)));
            return out;
        }
        if (view == View.SCRIPTS) {
            for (ScriptEntry script : javaScripts()) {
                String statusText = script.loaded()
                        ? (script.changed() ? "已加载 (有修改)" : "已加载")
                        : "未加载";
                String desc = script.tools().isEmpty()
                        ? "Java 脚本 · 点击检视或热重载"
                        : "自定义工具: " + String.join(", ", script.tools());
                out.add(new QuickCard(AgentIcons.TERMINAL, script.id(), desc, statusText,
                        () -> inspectScript(script)));
            }
            return out;
        }
        if (view == View.TOOLS) {
            String filter = input.trim().toLowerCase(Locale.ROOT);
            for (String tool : backend().toolNames()) {
                if (!filter.isEmpty() && !filter.startsWith(".") && !tool.toLowerCase(Locale.ROOT).contains(filter)) {
                    continue;
                }
                String category = tool.startsWith("script_") ? "Java Script"
                        : tool.startsWith("custom_") ? "Custom Script"
                        : isLocalDevTool(tool) ? "Codex Dev" : "Minecraft Game";
                char icon = tool.startsWith("script_") ? AgentIcons.TERMINAL
                        : isLocalDevTool(tool) ? AgentIcons.FOLDER : AgentIcons.GLOBE;
                out.add(new QuickCard(icon, tool, category + " 工具 · 点击检视或在对话中调用", category,
                        () -> inspectTool(tool, category)));
            }
            return out;
        }
        if (view == View.BACKENDS) {
            out.add(new QuickCard(AgentIcons.GLOBE, "后端: DeepSeek Harness",
                    harnessBackend().statusDetail(),
                    hub.activeBackendType() == AgentBackendType.HARNESS ? "当前后端" : "点击切换",
                    () -> switchBackend(AgentBackendType.HARNESS)));
            out.add(new QuickCard(AgentIcons.TERMINAL, "后端: Codex Agent",
                    codexBackend().statusDetail(),
                    hub.activeBackendType() == AgentBackendType.CODEX ? "当前后端" : "点击切换",
                    () -> switchBackend(AgentBackendType.CODEX)));
            out.add(new QuickCard(AgentIcons.LAPTOP, "前端: DeepSeek Harness GUI",
                    "1:1 NanoVG 原生还原 DeepSeek Harness 界面与完整功能", "打开界面",
                    () -> switchFrontend(AgentFrontendType.HARNESS)));
            out.add(new QuickCard(AgentIcons.HOUSE, "前端: Codex GUI",
                    "1:1 桌面端原生渲染界面（当前窗口）", "当前界面",
                    () -> showToast("当前已在 Codex GUI 中")));
            out.add(new QuickCard(AgentIcons.BLOCKS, "前端: ZCode GUI",
                    "1:1 ZCode 极客桌面风格，支持项目树与快捷任务", "打开界面",
                    () -> switchFrontend(AgentFrontendType.ZCODE)));
            out.add(new QuickCard(AgentIcons.SETTINGS, "Codex API & 账号配置",
                    "配置 ChatGPT Codex OAuth 或 OpenAI/Anthropic/Gemini API", "双通道",
                    () -> accountOpen = true));
            return out;
        }
        return out;
    }

    private static boolean isLocalDevTool(String name) {
        return Set.of("list_files", "read_file", "write_file", "edit_file", "run_command",
                "update_plan", "grep_files", "web_fetch", "web_search").contains(name);
    }

    protected void drawQuickCard(DrawContext g, QuickCard card, float x, float y, float w, float appear, int idx) {
        boolean hovered = hover(x, y, w, CARD_H);
        boolean active = card.badge().equals("当前后端") || card.badge().equals("当前界面") || card.badge().startsWith("已加载");
        float t = anim("qcard" + view.name() + idx, hovered ? 1 : 0, 16);
        y -= 2 * t;
        AgentRender2D.shadow(g, x, y, w, CARD_H, 12, 6, 2, c(AgentRender2D.fade(0x30000000, appear)));
        AgentRender2D.shadow(g, x, y, w, CARD_H, 12, 26, 10, c(AgentRender2D.fade(0x60000000, t * appear)));
        AgentRender2D.roundedRect(g, x, y, w, CARD_H, 12,
                c(AgentRender2D.fade(AgentRender2D.mix(CARD, CARD_HOVER, t), appear)));
        AgentRender2D.roundedOutline(g, x, y, w, CARD_H, 12, 1,
                c(AgentRender2D.fade(active ? TAB_BORDER : AgentRender2D.mix(CARD_BORDER, CARD_BORDER_HOVER, t), appear)));

        AgentUiFont.ICON_M.icon(g, card.icon(), x + 26, y + 26, c(AgentRender2D.fade(ICON, appear)));
        float badgeW = card.badge().isEmpty() ? 0 : AgentUiFont.SMALL.width(card.badge()) + 14;
        AgentUiFont.SEMIBOLD.drawMiddle(g, AgentUiFont.SEMIBOLD.ellipsize(card.title(), w - 76 - badgeW),
                x + 46, y + 26, c(AgentRender2D.fade(TEXT, appear)));
        if (!card.badge().isEmpty()) {
            AgentRender2D.roundedRect(g, x + w - 14 - badgeW, y + 15, badgeW, 22, 6, c(AgentRender2D.fade(TAB, appear)));
            AgentUiFont.SMALL.drawCentered(g, card.badge(), x + w - 14 - badgeW / 2, y + 26,
                    c(AgentRender2D.fade(active ? 0xFF4ADE80 : TEXT_MUTED, appear)));
        }
        AgentUiFont.SMALL.drawMiddle(g, AgentUiFont.SMALL.ellipsize(card.subtitle(), w - 36), x + 18, y + 58,
                c(AgentRender2D.fade(TEXT_MUTED, appear)));

        AgentRender2D.circle(g, x + 22, y + 84, 3.5f, c(AgentRender2D.fade(active ? 0xFF4ADE80 : ORANGE, appear)));
        AgentUiFont.SMALL.drawMiddle(g, active ? "已激活" : "点击打开", x + 32, y + 84,
                c(AgentRender2D.fade(active ? TEXT_SIDEBAR : TEXT_MUTED, appear)));

        hit(x, y, w, CARD_H, card.action(), card.action());
    }

    // ---- chat stream --------------------------------------------------------------------------

    protected void drawChat(DrawContext g, float x, float w, float top, float bottom) {
        AgentBackend active = backend();
        List<AgentMessage> chat = active.messages();
        AgentBackendState st = active.state();

        if (chat.isEmpty()) {
            maxScroll = 0;
            float cy = (top + bottom) / 2;
            if (st == AgentBackendState.UNCONFIGURED) {
                AgentUiFont.TITLE.drawCentered(g, "连接你的 " + active.type().displayName(), x + w / 2, cy - 46, c(TEXT));
                if (active.type() == AgentBackendType.CODEX) {
                    AgentUiFont.BODY.drawCentered(g, "登录任意兼容 API，或导入 ChatGPT Codex 账号后开始对话",
                            x + w / 2, cy - 10, c(TEXT_MUTED));
                    AgentUiFont.SMALL.drawCentered(g, "支持 OpenAI Chat / Responses、Anthropic、Gemini 与兼容中转，完整接入 Java 脚本工具",
                            x + w / 2, cy + 16, c(TEXT_MUTED));
                    drawCodexLoginButtons(g, x + w / 2, cy + 58);
                } else {
                    AgentUiFont.BODY.drawCentered(g, active.statusDetail(), x + w / 2, cy - 10, c(TEXT_MUTED));
                    AgentUiFont.SMALL.drawCentered(g, "可用 .ai apikey 配置模型，或点下方按钮启动 / 切换到 Codex 后端",
                            x + w / 2, cy + 16, c(TEXT_MUTED));
                    drawHarnessActionButtons(g, x + w / 2, cy + 58);
                }
            } else if (st == AgentBackendState.STARTING) {
                float pulse = 0.55f + 0.35f * (float) Math.sin(System.currentTimeMillis() / 240.0);
                AgentUiFont.TITLE.drawCentered(g, "正在启动 " + active.type().displayName() + "…",
                        x + w / 2, cy - 22, c(AgentRender2D.fade(TEXT, pulse)));
                AgentUiFont.BODY.drawCentered(g, active.statusDetail(), x + w / 2, cy + 14, c(TEXT_MUTED));
            } else if (st == AgentBackendState.FAILED) {
                AgentUiFont.TITLE.drawCentered(g, active.type().displayName() + " 启动失败", x + w / 2, cy - 38, c(0xFFFF6F61));
                AgentUiFont.BODY.drawCentered(g, AgentUiFont.BODY.ellipsize(active.statusDetail(), w - 80),
                        x + w / 2, cy - 4, c(TEXT_MUTED));
                drawHarnessActionButtons(g, x + w / 2, cy + 44);
            } else {
                AgentUiFont.BODY.drawCentered(g, "已连接 " + active.type().displayName() + " · 在下方输入开始对话",
                        x + w / 2, cy, c(TEXT_MUTED));
            }
            return;
        }

        if (st == AgentBackendState.UNCONFIGURED || st == AgentBackendState.FAILED || st == AgentBackendState.STARTING) {
            drawBackendBanner(g, x, w, top, active);
            top += 52;
        }

        float textW = Math.min(640, w - 48);
        List<List<String>> lines = new ArrayList<>();
        List<Float> heights = new ArrayList<>();
        float total = 0;
        for (int i = 0; i < chat.size(); i++) {
            AgentMessage message = chat.get(i);
            List<String> wrapped = List.of("");
            float height;
            if (message.role() == AgentMessage.Role.THINKING) {
                if (expandedThinking.contains(i)) {
                    wrapped = wrapRich(AgentUiFont.SMALL, message.text(), textW - 40);
                    if (wrapped.size() > 60) {
                        wrapped = new ArrayList<>(wrapped.subList(0, 60));
                        wrapped.add("…（已截断）");
                    }
                }
                height = 30 + (expandedThinking.contains(i) ? wrapped.size() * 16 + 8 : 0);
            } else if (message.role() == AgentMessage.Role.USER) {
                wrapped = message.text().isEmpty() ? List.of("") : wrapRich(AgentUiFont.BODY, message.text(), textW - 36);
                height = wrapped.size() * 24 + 24;
            } else if (message.role() == AgentMessage.Role.CALL) {
                List<String> plan = planSteps(message);
                if (plan != null) {
                    height = 36 + Math.min(plan.size(), 8) * 22 + 10;
                } else {
                    wrapped = wrapRich(AgentUiFont.SMALL, message.text(), textW - 44);
                    height = wrapped.size() * 18 + 14;
                }
            } else {
                wrapped = message.text().isEmpty() ? List.of("") : wrapRich(AgentUiFont.BODY, message.text(), textW - 36);
                height = wrapped.size() * 24 + 4;
            }
            lines.add(wrapped);
            heights.add(height);
            total += height + 18;
        }
        total = Math.max(0, total - 18);
        maxScroll = Math.max(0, total - (bottom - top));
        if (chatFollow) targetScroll = maxScroll;
        targetScroll = Math.max(0, Math.min(targetScroll, maxScroll));

        pushClip(g, x - 10, top, w + 20, bottom - top);
        float y = top - scroll;
        for (int i = 0; i < chat.size(); i++) {
            float height = heights.get(i);
            if (y + height >= top - 24 && y <= bottom + 24) {
                drawChatMessage(g, chat.get(i), lines.get(i), x, w, y, textW, height, i, i == chat.size() - 1);
            }
            y += height + 18;
        }
        popClip(g);

        if (maxScroll > 0) {
            float area = bottom - top;
            float barH = Math.max(30, area * area / total);
            float barY = top + (area - barH) * (scroll / maxScroll);
            AgentRender2D.roundedRect(g, x + w + 14, barY, 4, barH, 2, c(0x40FFFFFF));
        }
    }

    protected void drawCodexLoginButtons(DrawContext g, float cx, float cy) {
        float bw = 176, bh = 44, gap = 12;
        drawActionButton(g, cx - bw - gap / 2, cy - bh / 2, bw, bh, "API 登录", this::openApiSettings);
        drawActionButton(g, cx + gap / 2, cy - bh / 2, bw, bh, "导入 Codex", () -> accountOpen = true);
    }

    protected void drawHarnessActionButtons(DrawContext g, float cx, float cy) {
        float bw = 186, bh = 44, gap = 12;
        drawActionButton(g, cx - bw - gap / 2, cy - bh / 2, bw, bh, "启动 / 重启 Harness", () -> {
            harnessBackend().restart();
            showToast("正在重启 DeepSeek Harness 后端…");
        });
        drawActionButton(g, cx + gap / 2, cy - bh / 2, bw, bh, "切换到 Codex 后端",
                () -> switchBackend(AgentBackendType.CODEX));
    }

    protected void drawActionButton(DrawContext g, float bx, float by, float bw, float bh,
                                    String label, Runnable action) {
        boolean btnHover = hover(bx, by, bw, bh);
        float t = anim("actBtn" + label + bx, btnHover ? 1 : 0, 16);
        AgentRender2D.roundedRect(g, bx, by, bw, bh, 12, c(AgentRender2D.mix(TAB, ITEM_ACTIVE, t)));
        AgentRender2D.roundedOutline(g, bx, by, bw, bh, 12, 1, c(AgentRender2D.mix(CARD_BORDER, CARD_BORDER_HOVER, t)));
        AgentUiFont.SEMIBOLD.drawCentered(g, label, bx + bw / 2, by + bh / 2, c(TEXT));
        hit(bx, by, bw, bh, action, null);
    }

    protected void openApiSettings() {
        if (client != null) {
            client.setScreen(new CodexApiSettingsScreen(this, codexBackend()));
        }
    }

    protected void drawBackendBanner(DrawContext g, float x, float w, float by, AgentBackend active) {
        float bw = Math.min(640, w - 48), bx = x + (w - bw) / 2;
        AgentRender2D.roundedRect(g, bx, by, bw, 40, 10, c(CARD));
        AgentRender2D.roundedOutline(g, bx, by, bw, 40, 10, 1, c(CARD_BORDER));
        AgentUiFont.ICON_S.icon(g, AgentIcons.CIRCLE_ALERT, bx + 22, by + 20,
                c(active.state() == AgentBackendState.FAILED ? 0xFFFF6F61 : ORANGE));
        AgentUiFont.SEMIBOLD.drawMiddle(g, AgentUiFont.SEMIBOLD.ellipsize(active.statusDetail(), bw - 160),
                bx + 40, by + 20, c(TEXT));
        float pw = 92, px = bx + bw - pw - 14, py = by + 8;
        boolean btnHover = hover(px, py, pw, 24);
        float t = anim("bannerBtn", btnHover ? 1 : 0, 14);
        AgentRender2D.roundedRect(g, px, py, pw, 24, 12, c(AgentRender2D.mix(TAB, ITEM_ACTIVE, t)));
        String actionLabel = active.type() == AgentBackendType.CODEX ? "配置" : "重启";
        AgentUiFont.SMALL.drawCentered(g, actionLabel, px + pw / 2, py + 12, c(TEXT));
        hit(px, py, pw, 24, () -> {
            if (active.type() == AgentBackendType.CODEX) openApiSettings();
            else {
                harnessBackend().restart();
                showToast("正在重启 DeepSeek Harness…");
            }
        }, null);
    }

    protected void drawChatMessage(DrawContext g, AgentMessage message, List<String> lines,
                                   float x, float w, float y, float textW, float height, int index, boolean last) {
        if (message.role() == AgentMessage.Role.CALL) {
            List<String> plan = planSteps(message);
            if (plan != null) {
                drawPlanCard(g, plan, x + 18, y);
                return;
            }
            boolean hovered = hover(x + 10, y, textW, height);
            if (hovered) {
                AgentRender2D.roundedRect(g, x + 10, y, textW, height, 8, c(AgentRender2D.fade(ITEM_HOVER, 0.7f)));
            }
            AgentUiFont.ICON_S.icon(g, AgentIcons.TERMINAL, x + 22, y + 14,
                    c(message.error() ? 0xFFFF6F61 : ICON));
            for (int i = 0; i < lines.size(); i++) {
                AgentUiFont.SMALL.drawMiddle(g, lines.get(i), x + 42, y + 14 + i * 18,
                        c(message.error() ? 0xFFFF6F61 : TEXT_MUTED));
            }
            hit(x + 10, y, textW, height, () -> inspectCall(message), null);
            return;
        }
        if (message.role() == AgentMessage.Role.THINKING) {
            boolean streaming = message.meta() == null;
            boolean expanded = expandedThinking.contains(index);
            float pulse = 0.45f + 0.35f * (float) Math.sin(System.currentTimeMillis() / 240.0);
            String label = streaming ? "思考中…" : "已思考 " + message.meta() + " 秒";
            AgentUiFont.SEMIBOLD.drawMiddle(g, label, x + 22, y + 13,
                    streaming ? c(AgentRender2D.fade(TEXT_MUTED, pulse)) : c(TEXT_MUTED));
            AgentUiFont.ICON_S.icon(g, expanded ? AgentIcons.CHEVRON_DOWN : AgentIcons.CHEVRON_RIGHT,
                    x + 8, y + 13, c(ICON));
            hit(x + 2, y - 2, 240, 28, () -> {
                if (!expandedThinking.remove(index)) expandedThinking.add(index);
            }, null);
            for (int i = 0; i < lines.size(); i++) {
                AgentUiFont.SMALL.drawMiddle(g, lines.get(i), x + 22, y + 30 + i * 16, c(TEXT_MUTED));
            }
            return;
        }
        if (message.role() == AgentMessage.Role.USER) {
            float width = 0;
            for (String line : lines) width = Math.max(width, AgentUiFont.BODY.width(line));
            float bubbleW = Math.min(textW, width + 36);
            float bubbleH = lines.size() * 24 + 24;
            float bubbleX = x + w - bubbleW;
            AgentRender2D.shadow(g, bubbleX, y, bubbleW, bubbleH, 16, 18, 6, c(0x30000000));
            AgentRender2D.roundedRect(g, bubbleX, y, bubbleW, bubbleH, 16, c(CARD_HOVER));
            AgentRender2D.roundedOutline(g, bubbleX, y, bubbleW, bubbleH, 16, 1, c(CARD_BORDER));
            for (int i = 0; i < lines.size(); i++) {
                AgentUiFont.BODY.drawMiddle(g, lines.get(i), bubbleX + 18, y + 24 + i * 24, c(TEXT));
            }
            return;
        }
        boolean thinking = last && backend().isThinkingCurrent() && message.role() == AgentMessage.Role.ASSISTANT;
        float textX = x + 2;
        if (message.text().isEmpty()) {
            float pulse = 0.45f + 0.35f * (float) Math.sin(System.currentTimeMillis() / 240.0);
            AgentUiFont.BODY.drawMiddle(g, "思考中…", textX, y + 14, c(AgentRender2D.fade(TEXT_MUTED, pulse)));
            return;
        }
        for (int i = 0; i < lines.size(); i++) {
            AgentUiFont.BODY.drawMiddle(g, lines.get(i), textX, y + 14 + i * 24,
                    c(message.error() ? 0xFFFF6F61 : TEXT));
        }
        if (thinking) {
            float caretX = textX + AgentUiFont.BODY.width(lines.getLast()) + 4;
            float caretY = y + 14 + (lines.size() - 1) * 24;
            float blink = 0.5f + 0.5f * (float) Math.cos(System.currentTimeMillis() / 530.0);
            AgentRender2D.rect(g, caretX, caretY - 9, 1.5f, 19, c(AgentRender2D.fade(TEXT, blink)));
        }
    }

    protected static List<String> planSteps(AgentMessage message) {
        if (message.meta() == null) return null;
        if (!"update_plan".equals(message.callName()) && !message.text().startsWith("update_plan(")) return null;
        try {
            JsonObject args = JsonParser.parseString(message.meta()).getAsJsonObject();
            if (!args.has("plan") || !args.get("plan").isJsonArray()) return null;
            List<String> out = new ArrayList<>();
            for (JsonElement element : args.getAsJsonArray("plan")) {
                if (!element.isJsonObject()) continue;
                JsonObject item = element.getAsJsonObject();
                String status = item.has("status") && item.get("status").isJsonPrimitive()
                        ? item.get("status").getAsString() : "pending";
                String step = item.has("step") && item.get("step").isJsonPrimitive()
                        ? item.get("step").getAsString() : "";
                if (!step.isBlank()) out.add(status + "|" + step);
            }
            return out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    protected void drawPlanCard(DrawContext g, List<String> plan, float x, float y) {
        float cardW = Math.min(560, PANEL_RIGHT - x - 24);
        float cardH = 36 + Math.min(plan.size(), 8) * 22 + 10;
        AgentRender2D.roundedRect(g, x, y, cardW, cardH, 12, c(CARD));
        AgentRender2D.roundedOutline(g, x, y, cardW, cardH, 12, 1, c(CARD_BORDER));
        AgentUiFont.SEMIBOLD.drawMiddle(g, "计划", x + 36, y + 18, c(TEXT));
        AgentUiFont.ICON_S.icon(g, AgentIcons.SLIDERS, x + 16, y + 18, c(ICON));
        float rowY = y + 36;
        int shown = 0;
        for (String entry : plan) {
            if (shown++ >= 8) break;
            int sep = entry.indexOf('|');
            String status = entry.substring(0, sep);
            String step = entry.substring(sep + 1);
            boolean done = "completed".equals(status);
            boolean active = "in_progress".equals(status);
            AgentUiFont.ICON_S.icon(g, done ? AgentIcons.CIRCLE_CHECK : active ? AgentIcons.CHEVRON_RIGHT : AgentIcons.SQUARE,
                    x + 18, rowY + 9, c(done ? 0xFF4ADE80 : active ? ORANGE : ICON));
            AgentUiFont.SMALL.drawMiddle(g, step, x + 40, rowY + 9, c(done ? TEXT_MUTED : TEXT_SIDEBAR));
            rowY += 22;
        }
    }

    // ---- right inspector pane -----------------------------------------------------------------

    protected void drawPane(DrawContext g, float x, float open) {
        if (inspected != null) paneCache = inspected;
        InspectItem item = paneCache;
        if (item == null) return;
        float w = PANEL_RIGHT - x;

        AgentRender2D.shadow(g, x, 120, w, PANEL_BOTTOM - 120, 0, 40, 0, c(AgentRender2D.fade(0x70000000, open)));
        pushClip(g, x, 120, w, PANEL_BOTTOM - 120);
        AgentRender2D.roundedRect(g, x, 120, w, PANEL_BOTTOM - 120, 14, c(SIDEBAR));
        AgentRender2D.rect(g, x, 120, w, 20, c(SIDEBAR));
        AgentRender2D.rect(g, x, 120, 20, PANEL_BOTTOM - 120, c(SIDEBAR));
        AgentRender2D.rect(g, x, 120, 1, PANEL_BOTTOM - 120, c(SIDEBAR_DIVIDER));

        drawInspectorBody(g, item, x + 24, 146, PANE_W - 48, PANEL_BOTTOM - 20, open, CARD, CARD_BORDER, TAB, TEXT, TEXT_SIDEBAR, TEXT_MUTED);
        popClip(g);
    }

    protected void drawInspectorBody(DrawContext g, InspectItem item, float px, float topY, float pw, float bottomY,
                                     float fade, int cardBg, int cardBorder, int tileBg,
                                     int textCol, int bodyCol, int mutedCol) {
        AgentRender2D.roundedRect(g, px, topY, 40, 40, 10, c(AgentRender2D.fade(tileBg, fade)));
        AgentUiFont.ICON_L.icon(g, item.icon(), px + 20, topY + 20,
                c(AgentRender2D.fade(item.error() ? 0xFFFF6F61 : textCol, fade)));
        AgentUiFont.TITLE.drawMiddle(g, AgentUiFont.TITLE.ellipsize(item.title(), pw - 96),
                px + 54, topY + 9, c(AgentRender2D.fade(textCol, fade)));
        AgentUiFont.SMALL.drawMiddle(g, AgentUiFont.SMALL.ellipsize(item.subtitle(), pw - 96),
                px + 55, topY + 34, c(AgentRender2D.fade(mutedCol, fade)));
        iconButton(g, AgentIcons.X, px + pw - 10, topY + 20, 32, ICON, () -> inspected = null);

        float contentTop = topY + 58;
        float actionBarH = (item.primaryAction() != null || item.secondaryAction() != null || item.copyPayload() != null) ? 54 : 0;
        float scrollBottom = bottomY - actionBarH - 8;

        // Scrollable section cards
        pushClip(g, px - 4, contentTop, pw + 8, Math.max(40, scrollBottom - contentTop));
        float y = contentTop - inspectorScroll;
        float startY = y;
        for (String[] sec : item.sections()) {
            String heading = sec[0];
            String body = sec[1] == null ? "" : sec[1];
            List<String> lines = wrapRich(AgentUiFont.SMALL, body, pw - 28);
            if (lines.size() > 45) {
                lines = new ArrayList<>(lines.subList(0, 45));
                lines.add("…（已截断，点底部按钮可复制全文）");
            }
            float boxH = 34 + Math.max(1, lines.size()) * 18 + 10;
            AgentRender2D.roundedRect(g, px, y, pw, boxH, 12, c(AgentRender2D.fade(cardBg, fade)));
            AgentRender2D.roundedOutline(g, px, y, pw, boxH, 12, 1, c(AgentRender2D.fade(cardBorder, fade)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, heading, px + 14, y + 18, c(AgentRender2D.fade(textCol, fade)));
            float ly = y + 40;
            for (String line : lines) {
                AgentUiFont.SMALL.drawMiddle(g, line, px + 14, ly, c(AgentRender2D.fade(bodyCol, fade)));
                ly += 18;
            }
            y += boxH + 12;
        }
        popClip(g);
        inspectorMax = Math.max(0, (y - startY) - (scrollBottom - contentTop));
        inspectorTarget = Math.max(0, Math.min(inspectorTarget, inspectorMax));

        if (actionBarH > 0) {
            float btnY = bottomY - 44;
            float bx = px;
            if (item.primaryAction() != null && item.primaryLabel() != null) {
                float bw = Math.min(168, AgentUiFont.SEMIBOLD.width(item.primaryLabel()) + 28);
                drawActionButton(g, bx, btnY, bw, 38, item.primaryLabel(), item.primaryAction());
                bx += bw + 10;
            }
            if (item.secondaryAction() != null && item.secondaryLabel() != null) {
                float bw = Math.min(148, AgentUiFont.SEMIBOLD.width(item.secondaryLabel()) + 28);
                drawActionButton(g, bx, btnY, bw, 38, item.secondaryLabel(), item.secondaryAction());
                bx += bw + 10;
            }
            if (item.copyPayload() != null && !item.copyPayload().isEmpty()) {
                float bw = Math.max(84, pw - (bx - px));
                if (bw >= 72) {
                    drawActionButton(g, bx, btnY, Math.min(110, bw), 38, "复制", () -> {
                        if (client != null) client.keyboard.setClipboard(item.copyPayload());
                        showToast("已复制到剪贴板");
                    });
                }
            }
        }
    }

    protected void inspectCall(AgentMessage msg) {
        String name = msg.callName() != null ? msg.callName() : "tool_call";
        List<String[]> secs = new ArrayList<>();
        secs.add(new String[]{"参数 (JSON)", msg.callArgs() != null ? msg.callArgs() : "{}"});
        secs.add(new String[]{"返回结果", msg.callResult() != null ? msg.callResult() : "（执行中或无输出）"});
        inspected = new InspectItem(
                "CALL", AgentIcons.TERMINAL, name,
                msg.error() ? "工具调用出错" : "工具调用详情",
                msg.error() ? "ERROR" : "OK", msg.error(),
                secs,
                msg.callResult() != null ? msg.callResult() : msg.callArgs(),
                null, null, null, null
        );
        inspectorScroll = inspectorTarget = 0;
    }

    protected void inspectScript(ScriptEntry script) {
        List<String[]> secs = new ArrayList<>();
        secs.add(new String[]{"运行状态", (script.loaded() ? "已加载" : "未加载")
                + (script.changed() ? " · 磁盘有未重载修改" : "")
                + (script.jobState() != null ? "\n最近任务: " + script.jobState() : "")});
        secs.add(new String[]{"注册的自定义工具", script.tools().isEmpty()
                ? "此脚本未注册自定义 Agent 工具" : String.join("\n", script.tools())});
        inspected = new InspectItem(
                "SCRIPT", AgentIcons.TERMINAL, script.id(), "Omix Java Script",
                script.loaded() ? "LOADED" : "IDLE", false,
                secs, script.id(),
                script.loaded() ? "重载脚本" : "加载脚本", () -> runScriptAction(script.id(), script.loaded() ? "reload" : "load"),
                script.loaded() ? "卸载脚本" : "让 Agent 编辑", () -> {
                    if (script.loaded()) runScriptAction(script.id(), "unload");
                    else prefillPrompt("请阅读并优化 Workspace/scripts/" + script.id() + " 脚本。");
                }
        );
        inspectorScroll = inspectorTarget = 0;
    }

    protected void inspectTool(String name, String category) {
        List<String[]> secs = new ArrayList<>();
        secs.add(new String[]{"工具归属", category + " · 由 " + backend().type().displayName() + " 暴露"});
        secs.add(new String[]{"用法提示", "可以直接在对话中要求 Agent 调用 `" + name + "` 完成任务。"});
        inspected = new InspectItem(
                "TOOL", AgentIcons.SLIDERS, name, category + " Tool",
                "TOOL", false, secs, name,
                "在对话中调用", () -> prefillPrompt("请调用 " + name + " 工具并汇报结果。"),
                null, null
        );
        inspectorScroll = inspectorTarget = 0;
    }

    protected void inspectBackend(AgentBackend b) {
        List<String[]> secs = new ArrayList<>();
        secs.add(new String[]{"状态与通道", b.statusDetail() + "\nProvider: " + b.providerDetail()});
        secs.add(new String[]{"模型与推理", b.selectedModelDisplay() + " · 推理力度: " + AgentBackend.effortLabel(b.effort())});
        secs.add(new String[]{"已接入工具 (" + b.toolNames().size() + ")",
                b.toolNames().isEmpty() ? "（启动后自动同步）" : String.join(", ", b.toolNames())});
        inspected = new InspectItem(
                "BACKEND", AgentIcons.BLOCKS, b.type().displayName(), "Agent 后端检视",
                b.state().name(), b.state() == AgentBackendState.FAILED,
                secs, b.statusDetail(),
                "切换另一后端", () -> switchBackend(b.type() == AgentBackendType.CODEX
                        ? AgentBackendType.HARNESS : AgentBackendType.CODEX),
                b.type() == AgentBackendType.CODEX ? "API 设置" : "重启 Harness",
                () -> {
                    if (b.type() == AgentBackendType.CODEX) openApiSettings();
                    else {
                        harnessBackend().restart();
                        showToast("正在重启 DeepSeek Harness…");
                    }
                }
        );
        inspectorScroll = inspectorTarget = 0;
    }

    private void runScriptAction(String scriptId, String action) {
        ScriptManager mgr = Client.instance != null ? Client.instance.getScriptManager() : null;
        if (mgr == null) {
            showToastError("Java 脚本管理器未就绪");
            return;
        }
        try {
            if ("unload".equals(action)) {
                mgr.unload(scriptId);
                showToast("已卸载脚本 " + scriptId);
            } else {
                mgr.submit(scriptId, action);
                showToast("已提交" + ("reload".equals(action) ? "重载" : "加载") + "任务: " + scriptId);
            }
            scriptsFetchedAt = 0;
            inspected = null;
        } catch (Exception e) {
            showToastError("操作失败: " + e.getMessage());
        }
    }

    // ---- composer -----------------------------------------------------------------------------

    protected void drawComposer(DrawContext g, float x, float y, float w, float h) {
        float barX = x + 17, barW = w - 34;
        AgentRender2D.roundedRect(g, barX, 920, barW, 64, 12, c(CHIP_BAR));

        // Chip 1: Workspace
        AgentUiFont.ICON_S.icon(g, AgentIcons.FOLDER, x + 43, 944, c(0xFFE0E0DC));
        AgentUiFont.BODY.drawMiddle(g, "Workspace", x + 60, 944, c(TEXT));

        // Chip 2: Clickable Backend Switcher Pill
        float chip2 = x + 60 + AgentUiFont.BODY.width("Workspace") + 28;
        String backendChip = backend().type().displayName();
        float bChipW = 24 + AgentUiFont.SEMIBOLD.width(backendChip) + 22;
        boolean bHover = hover(chip2 - 8, 930, bChipW, 28);
        AgentRender2D.roundedRect(g, chip2 - 8, 930, bChipW, 28, 7,
                c(AgentRender2D.fade(ITEM_ACTIVE, bHover ? 0.9f : 0.45f)));
        AgentUiFont.ICON_S.icon(g, AgentIcons.LAPTOP, chip2 + 4, 944, c(0xFFE0E0DC));
        AgentUiFont.SEMIBOLD.drawMiddle(g, backendChip, chip2 + 20, 944, c(TEXT));
        AgentUiFont.Z_ICON_XS.icon(g, AgentIcons.CHEVRON_DOWN, chip2 + 20 + AgentUiFont.SEMIBOLD.width(backendChip) + 10,
                944, c(ICON));
        hit(chip2 - 8, 930, bChipW, 28, this::toggleBackend, null);

        // Chip 3: Clickable Frontend Switcher Pill
        float chip3 = chip2 + bChipW + 10;
        String feChip = "UI: Codex";
        float fChipW = 22 + AgentUiFont.SMALL.width(feChip) + 14;
        boolean fHover = hover(chip3 - 6, 930, fChipW, 28);
        AgentRender2D.roundedRect(g, chip3 - 6, 930, fChipW, 28, 7,
                c(AgentRender2D.fade(ITEM_ACTIVE, fHover ? 0.85f : 0.3f)));
        AgentUiFont.ICON_S.icon(g, AgentIcons.BLOCKS, chip3 + 4, 944, c(ICON));
        AgentUiFont.SMALL.drawMiddle(g, feChip, chip3 + 18, 944, c(TEXT_SIDEBAR));
        hit(chip3 - 6, 930, fChipW, 28, this::cycleFrontend, null);

        iconButton(g, AgentIcons.SETTINGS, x + w - 39, 944, 26, ICON, () -> {
            if (hub.activeBackendType() == AgentBackendType.CODEX) openApiSettings();
            else accountOpen = true;
        });

        boolean focused = !input.isEmpty() || !accountFieldFocused;
        float typing = anim("typing", System.currentTimeMillis() - typedAt < 600 ? 1 : 0, 10);
        AgentRender2D.shadow(g, x, y, w, h, 20, 32, 12, c(0x60000000));
        AgentRender2D.roundedRect(g, x, y, w, h, 20, c(COMPOSER));
        AgentRender2D.roundedOutline(g, x, y, w, h, 20, 1, c(AgentRender2D.mix(COMPOSER_BORDER, COMPOSER_FOCUS, typing)));

        // Input line with softly blinking caret.
        float textX = x + 16, textY = 998;
        float placeholder = anim("placeholder", input.isEmpty() ? 1 : 0, 20);
        if (placeholder > 0.01f) {
            String hint = renamePendingSessionId != null
                    ? "输入新的对话标题，回车保存…"
                    : backend().state() == AgentBackendState.UNCONFIGURED
                    ? "点击左下角头像或顶部配置连接 " + backend().type().displayName()
                    : "向 " + backend().type().displayName() + " 发送消息，或输入 . 执行客户端指令…";
            AgentUiFont.SEMIBOLD.drawMiddle(g, hint, textX + (1 - placeholder) * 6, textY,
                    c(AgentRender2D.fade(PLACEHOLDER, placeholder)));
        }
        String shown = fitLine(input, "", w - 40, AgentUiFont.BODY);
        AgentUiFont.BODY.drawMiddle(g, shown, textX, textY, c(TEXT));
        float afterInput = textX + AgentUiFont.BODY.width(shown);
        if (focused && !accountFieldFocused) {
            double phase = (System.currentTimeMillis() - Math.max(openedAt, typedAt)) / 1060.0 * Math.PI * 2;
            float blink = System.currentTimeMillis() - typedAt < 500 ? 1 : (float) (0.5 + 0.5 * Math.cos(phase));
            AgentRender2D.rect(g, afterInput + 1, textY - 9, 1.5f, 19, c(AgentRender2D.fade(TEXT, blink)));
        }

        // Bottom row: add, live backend status, model/effort trigger, send/stop.
        float rowY = 1062;
        iconButton(g, AgentIcons.PLUS, x + 28, rowY, 30, TEXT_SIDEBAR, () -> {
            input = ".";
            typedAt = System.currentTimeMillis();
            updateCompletions();
        });
        AgentBackendState st = backend().state();
        int statusColor = st == AgentBackendState.IDLE || st == AgentBackendState.THINKING ? ORANGE
                : st == AgentBackendState.FAILED ? 0xFFFF6F61 : TEXT_MUTED;
        AgentUiFont.ICON_S.icon(g, st == AgentBackendState.IDLE ? AgentIcons.CIRCLE_CHECK : AgentIcons.CIRCLE_ALERT,
                x + 69, rowY + 1, c(statusColor));
        String statusBadge = backend().type().modeName() + " · " + backend().toolNames().size() + " 工具";
        AgentUiFont.SEMIBOLD.drawMiddle(g, statusBadge, x + 85, rowY, c(statusColor));
        hit(x + 56, rowY - 14, AgentUiFont.SEMIBOLD.width(statusBadge) + 34, 28,
                () -> inspectBackend(backend()), null);

        drawEffortTrigger(g, x + w - 94, rowY, AgentUiFont.SEMIBOLD, AgentUiFont.ICON_S, 10, 32, 8, TEXT, ICON, ITEM_ACTIVE);
        effortAnchorRight = x + w;
        effortAnchorBottom = rowY - 22;
        AgentUiFont.ICON_M.icon(g, AgentIcons.MIC, x + w - 72, rowY, c(TEXT_SIDEBAR));

        float sendX = x + w - 28, sendY = rowY;
        boolean busy = backend().isThinkingCurrent();
        float hov = anim("send", hover(sendX - 18, sendY - 18, 36, 36) ? 1 : 0, 20);
        float busyT = anim("sendBusy", busy ? 1 : 0, 16);
        AgentRender2D.circle(g, sendX, sendY, 17.5f + hov, c(AgentRender2D.mix(SEND, CLOSE_HOVER, busyT)));
        if (busyT > 0.5f) {
            AgentUiFont.ICON_M.icon(g, AgentIcons.SQUARE, sendX, sendY, c(0xFFFFFFFF));
        } else {
            float arrow = anim("sendArrow", input.isBlank() ? 0 : 1, 16);
            AgentUiFont.ICON_M.icon(g, AgentIcons.AUDIO_LINES, sendX, sendY - arrow * 6,
                    c(AgentRender2D.fade(SEND_GLYPH, 1 - arrow)));
            AgentUiFont.ICON_M.icon(g, AgentIcons.ARROW_UP, sendX, sendY + (1 - arrow) * 6,
                    c(AgentRender2D.fade(SEND_GLYPH, arrow)));
        }
        hit(sendX - 18, sendY - 18, 36, 36, busy ? () -> backend().cancel() : this::submit, null);
        drawCompletions(g, barX, 912, barW);
    }

    protected void drawCompletions(DrawContext g, float x, float bottom, float w) {
        float shown = anim("completions", completions.isEmpty() ? 0 : 1, 18);
        if (shown < 0.01f || completions.isEmpty()) return;
        int count = Math.min(6, completions.size());
        float rowH = 34, h = count * rowH + 12, y = bottom - h + (1 - shown) * 10;
        g.createNewRootLayer();
        AgentRender2D.shadow(g, x, y, w, h, 12, 30, 12, c(AgentRender2D.fade(0x90000000, shown)));
        AgentRender2D.roundedRect(g, x, y, w, h, 12, c(AgentRender2D.fade(POPUP, shown)));
        AgentRender2D.roundedOutline(g, x, y, w, h, 12, 1, c(AgentRender2D.fade(POPUP_BORDER, shown)));
        int first = Math.max(0, Math.min(completionIndex - count + 1, completions.size() - count));
        float highlight = anim("completionY", y + 6 + (completionIndex - first) * rowH, 24);
        AgentRender2D.roundedRect(g, x + 6, highlight, w - 12, rowH, 8, c(AgentRender2D.fade(ITEM_ACTIVE, shown)));
        for (int i = 0; i < count; i++) {
            int index = first + i;
            float ry = y + 6 + i * rowH;
            AgentUiFont.ICON_S.icon(g, AgentIcons.TERMINAL, x + 26, ry + rowH / 2, c(AgentRender2D.fade(ICON, shown)));
            AgentUiFont.BODY.drawMiddle(g, completions.get(index), x + 44, ry + rowH / 2,
                    c(AgentRender2D.fade(index == completionIndex ? TEXT : TEXT_SIDEBAR, shown)));
            final int target = index;
            hit(x + 6, ry, w - 12, rowH, () -> {
                completionIndex = target;
                applyCompletion();
            }, null);
        }
    }

    // ---- toast overlay ------------------------------------------------------------------------

    protected void drawToast(DrawContext g, float cx) {
        String finished = backend().pollFinishedNotice();
        if (finished != null) showToast(finished);
        long age = System.currentTimeMillis() - toastAt;
        if (toast.isEmpty() || age > 2800) return;
        float in = ease(Math.min(1, age / 220f));
        float out = age > 2400 ? 1 - (age - 2400) / 400f : 1;
        float t = in * out;
        float w = AgentUiFont.BODY.width(toast) + 56, h = 38;
        float y = 136 - (1 - in) * 12;
        g.createNewRootLayer();
        AgentRender2D.shadow(g, cx - w / 2, y, w, h, 19, 24, 8, c(AgentRender2D.fade(0x80000000, t)));
        AgentRender2D.roundedRect(g, cx - w / 2, y, w, h, 19, c(AgentRender2D.fade(POPUP, t)));
        AgentRender2D.roundedOutline(g, cx - w / 2, y, w, h, 19, 1, c(AgentRender2D.fade(POPUP_BORDER, t)));
        AgentUiFont.ICON_S.icon(g, toastError ? AgentIcons.CIRCLE_ALERT : AgentIcons.CIRCLE_CHECK,
                cx - w / 2 + 22, y + h / 2, c(AgentRender2D.fade(toastError ? 0xFFE5544B : 0xFF4ADE80, t)));
        AgentUiFont.BODY.drawMiddle(g, toast, cx - w / 2 + 38, y + h / 2, c(AgentRender2D.fade(TEXT, t)));
    }

    // ---- account & backend popup --------------------------------------------------------------

    protected void drawAccountPopup(DrawContext g) {
        float shown = anim("account", accountOpen ? 1 : 0, 20);
        if (shown < 0.01f) return;
        g.createNewRootLayer();
        clips.clear();
        clipX0 = -1e9f;
        clipY0 = -1e9f;
        clipX1 = 1e9f;
        clipY1 = 1e9f;
        AgentRender2D.rect(g, 0, 0, W, H, c(AgentRender2D.fade(0xA0000000, shown)));
        float x = accountPanelX, y = accountPanelY + (1 - shown) * 12, w = ACCOUNT_PANEL_W, h = ACCOUNT_PANEL_H;
        AgentRender2D.shadow(g, x, y, w, h, 16, 40, 16, c(AgentRender2D.fade(0xB0000000, shown)));
        AgentRender2D.roundedRect(g, x, y, w, h, 16, c(AgentRender2D.fade(POPUP, shown)));
        AgentRender2D.roundedOutline(g, x, y, w, h, 16, 1, c(AgentRender2D.fade(POPUP_BORDER, shown)));
        hit(x, y, w, h, () -> accountFieldFocused = false, null);

        AgentUiFont.TITLE.drawMiddle(g, "后端与账号", x + 28, y + 42, c(AgentRender2D.fade(TEXT, shown)));

        // Backend switcher pills in popup header
        drawBackendTab(g, x + 178, y + 26, 146, 32, "DeepSeek Harness",
                hub.activeBackendType() == AgentBackendType.HARNESS, shown,
                () -> switchBackend(AgentBackendType.HARNESS));
        drawBackendTab(g, x + 332, y + 26, 128, 32, "Codex Agent",
                hub.activeBackendType() == AgentBackendType.CODEX, shown,
                () -> switchBackend(AgentBackendType.CODEX));

        iconButton(g, AgentIcons.SETTINGS, x + w - 84, y + 42, 32, ICON, this::openApiSettings);
        iconButton(g, AgentIcons.X, x + w - 42, y + 42, 32, ICON, () -> {
            accountOpen = false;
            accountFieldFocused = false;
        });
        AgentRender2D.rect(g, x + 24, y + 68, w - 48, 1, c(AgentRender2D.fade(HEADER_DIVIDER, shown)));

        float rowY = y + 96;
        if (hub.activeBackendType() == AgentBackendType.HARNESS) {
            drawHarnessAccountTab(g, x, y, w, h, rowY, shown);
            return;
        }

        // Codex Agent Backend channel view (exact 1:1 layout from CodexClickgui)
        CodexAgentBackend codex = codexBackend();
        CodexAccount acc = codex.account();
        if (acc == null && codex.genericConfigured()) {
            AgentRender2D.circle(g, x + 34, rowY, 4, c(AgentRender2D.fade(0xFF4ADE80, shown)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, "Codex API 通道已连接", x + 48, rowY, c(AgentRender2D.fade(TEXT, shown)));
            AgentUiFont.SMALL.drawMiddle(g, codex.providerDetail(), x + 48, rowY + 22,
                    c(AgentRender2D.fade(TEXT_MUTED, shown)));

            float cardY = rowY + 52;
            AgentRender2D.roundedRect(g, x + 28, cardY, w - 56, 128, 12, c(AgentRender2D.fade(CARD, shown)));
            AgentRender2D.roundedOutline(g, x + 28, cardY, w - 56, 128, 12, 1, c(AgentRender2D.fade(CARD_BORDER, shown)));
            AgentUiFont.SMALL.drawMiddle(g, "协议", x + 48, cardY + 28, c(AgentRender2D.fade(TEXT_SECTION, shown)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, codex.providerName(), x + 130, cardY + 28, c(AgentRender2D.fade(TEXT, shown)));
            AgentUiFont.SMALL.drawMiddle(g, "当前模型", x + 48, cardY + 58, c(AgentRender2D.fade(TEXT_SECTION, shown)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, codex.selectedModelDisplay(), x + 130, cardY + 58, c(AgentRender2D.fade(TEXT, shown)));
            AgentUiFont.SMALL.drawMiddle(g, "接入工具", x + 48, cardY + 88, c(AgentRender2D.fade(TEXT_SECTION, shown)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, "本地开发 + Java 脚本 + 游戏桥接 (" + codex.toolNames().size() + ")",
                    x + 130, cardY + 88, c(AgentRender2D.fade(TEXT_SIDEBAR, shown)));

            float btnY = y + h - 74, btnH = 46;
            drawActionButton(g, x + 28, btnY, 170, btnH, "API 设置", this::openApiSettings);
            drawActionButton(g, x + 214, btnY, 150, btnH, "清空对话", this::clearChatAction);
            drawActionButton(g, x + 380, btnY, 190, btnH, "打开 Harness 界面", () -> switchFrontend(AgentFrontendType.HARNESS));
            return;
        }
        if (acc == null) {
            AgentRender2D.circle(g, x + 34, rowY, 4, c(AgentRender2D.fade(0xFF5E6068, shown)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, "未配置 Codex Agent（支持 OAuth 导入或 API 登录）",
                    x + 48, rowY, c(AgentRender2D.fade(TEXT_SIDEBAR, shown)));

            float fieldX = x + 28, fieldY = rowY + 30, fieldW = w - 56, fieldH = 176;
            AgentRender2D.roundedRect(g, fieldX, fieldY, fieldW, fieldH, 12,
                    c(AgentRender2D.fade(accountFieldFocused ? CARD_HOVER : CARD, shown)));
            AgentRender2D.roundedOutline(g, fieldX, fieldY, fieldW, fieldH, 12, 1,
                    c(AgentRender2D.fade(accountFieldFocused ? COMPOSER_FOCUS : CARD_BORDER, shown)));
            if (accountInput != accountFieldCache) {
                accountFieldCache = accountInput;
                List<String> lines = accountInput.isEmpty() ? List.of()
                        : wrapRich(AgentUiFont.BODY, accountInput, fieldW - 32);
                if (lines.size() > 7) {
                    lines = new ArrayList<>(lines.subList(0, 7));
                    lines.add("…（共 " + accountInput.length() + " 字符）");
                }
                accountFieldLines = lines;
            }
            if (accountInput.isEmpty()) {
                AgentUiFont.BODY.drawMiddle(g, "把账号 JSON 内容直接粘贴到这里，或输入它的完整路径",
                        fieldX + 16, fieldY + 22, c(AgentRender2D.fade(PLACEHOLDER, shown)));
                AgentUiFont.SMALL.drawMiddle(g, "支持官方 ~/.codex/auth.json 与 sub2api 导出格式（SafeStorage 加密存储）",
                        fieldX + 16, fieldY + 46, c(AgentRender2D.fade(PLACEHOLDER, shown)));
            } else {
                for (int i = 0; i < accountFieldLines.size(); i++) {
                    AgentUiFont.BODY.draw(g, accountFieldLines.get(i), fieldX + 16, fieldY + 12 + i * 20, c(TEXT));
                }
                if (accountFieldFocused) {
                    String last = accountFieldLines.isEmpty() ? "" : accountFieldLines.getLast();
                    float caretX = fieldX + 16 + AgentUiFont.BODY.width(last);
                    int lastLine = Math.max(0, accountFieldLines.size() - 1);
                    double phase = (System.currentTimeMillis() % 2120) / 2120.0 * Math.PI * 2;
                    float blink = (float) (0.5 + 0.5 * Math.cos(phase));
                    AgentRender2D.rect(g, caretX + 1, fieldY + 12 + lastLine * 20, 1.5f, 18,
                            c(AgentRender2D.fade(TEXT, blink)));
                }
            }
            hit(fieldX, fieldY, fieldW, fieldH, () -> accountFieldFocused = true, null);

            float btnY = fieldY + fieldH + 20, btnH = 46;
            drawPopupBtn(g, fieldX, btnY, 146, btnH, "从剪贴板粘贴", CARD_HOVER, shown, this::pasteClipboard);
            drawPopupBtn(g, fieldX + 158, btnY, 118, btnH, "导入", 0xFF4ADE80, shown, () -> importAccountText(accountInput));
            drawPopupBtn(g, fieldX + 288, btnY, 118, btnH, "清空输入", CARD_HOVER, shown, this::clearAccountInput);
            drawPopupBtn(g, fieldX + 418, btnY, 140, btnH, "API 登录", 0xFF4ADE80, shown, this::openApiSettings);

            float hintY = btnY + btnH + 22;
            String hint = "导入后令牌会使用 SafeStorage 加密保存于 Omix/ai/codex 目录，支持与任意前端（Harness / Codex / ZCode）互通。";
            for (String line : wrap(AgentUiFont.SMALL, hint, w - 56, 3)) {
                AgentUiFont.SMALL.drawMiddle(g, line, x + 28, hintY, c(AgentRender2D.fade(TEXT_MUTED, shown)));
                hintY += 20;
            }
            return;
        }

        // OAuth Account connected
        AgentRender2D.circle(g, x + 34, rowY, 4, c(AgentRender2D.fade(0xFF4ADE80, shown)));
        AgentUiFont.SEMIBOLD.drawMiddle(g, acc.email() == null ? "已导入 Codex 账号" : acc.email(),
                x + 48, rowY, c(AgentRender2D.fade(TEXT, shown)));
        long expiresAt = acc.expiresAt();
        String detail = (acc.plan() == null ? "codex" : acc.plan());
        if (expiresAt > 0) {
            detail += expiresAt < System.currentTimeMillis() / 1000 ? " · 已过期，重新导入可刷新"
                    : " · " + Instant.ofEpochSecond(expiresAt).atZone(ZoneId.systemDefault()).toLocalDate() + " 到期";
        }
        AgentUiFont.SMALL.drawMiddle(g, detail, x + 48, rowY + 22, c(AgentRender2D.fade(TEXT_MUTED, shown)));

        float cardY = rowY + 48;
        AgentRender2D.roundedRect(g, x + 28, cardY, w - 56, 94, 12, c(AgentRender2D.fade(CARD, shown)));
        AgentRender2D.roundedOutline(g, x + 28, cardY, w - 56, 94, 12, 1, c(AgentRender2D.fade(CARD_BORDER, shown)));
        AgentUsage usage = codex.usage();
        AgentUiFont.SMALL.drawMiddle(g, "当前模型", x + 48, cardY + 28, c(AgentRender2D.fade(TEXT_SECTION, shown)));
        AgentUiFont.SEMIBOLD.drawMiddle(g, codex.selectedModelDisplay(), x + 130, cardY + 28, c(AgentRender2D.fade(TEXT, shown)));
        AgentUiFont.SMALL.drawMiddle(g, "推理力度", x + 48, cardY + 60, c(AgentRender2D.fade(TEXT_SECTION, shown)));
        AgentUiFont.SEMIBOLD.drawMiddle(g, AgentBackend.effortLabel(codex.effort()), x + 130, cardY + 60, c(AgentRender2D.fade(TEXT, shown)));
        if (usage != null) {
            AgentUiFont.SMALL.drawMiddle(g, "本窗口额度", x + 310, cardY + 28, c(AgentRender2D.fade(TEXT_SECTION, shown)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, usage.primaryUsedPercent() + "%", x + 400, cardY + 28, c(AgentRender2D.fade(TEXT, shown)));
            AgentUiFont.SMALL.drawMiddle(g, "套餐", x + 310, cardY + 60, c(AgentRender2D.fade(TEXT_SECTION, shown)));
            AgentUiFont.SEMIBOLD.drawMiddle(g, String.valueOf(usage.plan()), x + 400, cardY + 60, c(AgentRender2D.fade(TEXT, shown)));
        }

        float btnY = y + h - 74, btnH = 46;
        drawPopupBtn(g, x + 28, btnY, 160, btnH, "API 登录", 0xFF4ADE80, shown, this::openApiSettings);
        drawPopupBtn(g, x + 202, btnY, 140, btnH, "清空对话", CARD_HOVER, shown, this::clearChatAction);
        drawPopupBtn(g, x + w - 188, btnY, 160, btnH, "退出登录", 0xFFE5544B, shown, () -> {
            codex.logoutOAuth();
            accountOpen = false;
            showToast("已退出 Codex 账号");
        });
    }

    private void drawHarnessAccountTab(DrawContext g, float x, float y, float w, float h, float rowY, float shown) {
        HarnessAgentBackend harness = harnessBackend();
        AgentBackendState st = harness.state();
        int dotColor = st == AgentBackendState.IDLE || st == AgentBackendState.THINKING ? 0xFF4ADE80
                : st == AgentBackendState.FAILED ? 0xFFFF6F61 : ORANGE;
        AgentRender2D.circle(g, x + 34, rowY, 4, c(AgentRender2D.fade(dotColor, shown)));
        AgentUiFont.SEMIBOLD.drawMiddle(g, "DeepSeek Harness 后端 · " + st.name(), x + 48, rowY,
                c(AgentRender2D.fade(TEXT, shown)));
        AgentUiFont.SMALL.drawMiddle(g, harness.statusDetail(), x + 48, rowY + 22,
                c(AgentRender2D.fade(TEXT_MUTED, shown)));

        float cardY = rowY + 52;
        AgentRender2D.roundedRect(g, x + 28, cardY, w - 56, 164, 12, c(AgentRender2D.fade(CARD, shown)));
        AgentRender2D.roundedOutline(g, x + 28, cardY, w - 56, 164, 12, 1, c(AgentRender2D.fade(CARD_BORDER, shown)));
        AgentUiFont.SMALL.drawMiddle(g, "运行时", x + 48, cardY + 28, c(AgentRender2D.fade(TEXT_SECTION, shown)));
        AgentUiFont.SEMIBOLD.drawMiddle(g, harness.providerDetail(), x + 136, cardY + 28, c(AgentRender2D.fade(TEXT, shown)));
        AgentUiFont.SMALL.drawMiddle(g, "当前模型", x + 48, cardY + 60, c(AgentRender2D.fade(TEXT_SECTION, shown)));
        AgentUiFont.SEMIBOLD.drawMiddle(g, harness.selectedModelDisplay(), x + 136, cardY + 60, c(AgentRender2D.fade(TEXT, shown)));
        AgentUiFont.SMALL.drawMiddle(g, "接入工具", x + 48, cardY + 92, c(AgentRender2D.fade(TEXT_SECTION, shown)));
        AgentUiFont.SEMIBOLD.drawMiddle(g, harness.toolNames().size() + " 个（含游戏桥接 + Java 脚本系统 + 文件工具）",
                x + 136, cardY + 92, c(AgentRender2D.fade(TEXT_SIDEBAR, shown)));
        AgentUiFont.SMALL.drawMiddle(g, "配置提示：使用 .ai apikey <provider> <key> 或在 Harness 界面的「设置 · 模型」页管理凭证。",
                x + 48, cardY + 132, c(AgentRender2D.fade(TEXT_MUTED, shown)));

        float btnY = y + h - 74, btnH = 46;
        drawPopupBtn(g, x + 28, btnY, 174, btnH, "打开 Harness 界面", 0xFF4ADE80, shown,
                () -> switchFrontend(AgentFrontendType.HARNESS));
        drawPopupBtn(g, x + 216, btnY, 150, btnH, "重启 Harness", CARD_HOVER, shown, () -> {
            harness.restart();
            showToast("正在重启 DeepSeek Harness…");
        });
        drawPopupBtn(g, x + 380, btnY, 130, btnH, "刷新状态", CARD_HOVER, shown, () -> {
            harness.refresh();
            showToast("已刷新 Harness 状态");
        });
    }

    private void drawBackendTab(DrawContext g, float x, float y, float w, float h, String label,
                                boolean active, float shown, Runnable action) {
        boolean hovered = hover(x, y, w, h);
        float t = active ? 1 : hovered ? 0.5f : 0;
        AgentRender2D.roundedRect(g, x, y, w, h, 8, c(AgentRender2D.fade(AgentRender2D.mix(BUTTON, ITEM_ACTIVE, t), shown)));
        AgentRender2D.roundedOutline(g, x, y, w, h, 8, 1,
                c(AgentRender2D.fade(active ? TAB_BORDER : POPUP_BORDER, shown)));
        AgentUiFont.SMALL.drawCentered(g, label, x + w / 2, y + h / 2,
                c(AgentRender2D.fade(active ? TEXT : TEXT_MUTED, shown)));
        hit(x, y, w, h, action, null);
    }

    private void drawPopupBtn(DrawContext g, float x, float y, float w, float h, String label,
                              int hoverColor, float shown, Runnable action) {
        boolean hovered = hover(x, y, w, h);
        float t = anim("popBtn" + label + x, hovered ? 1 : 0, 14);
        AgentRender2D.roundedRect(g, x, y, w, h, 10,
                c(AgentRender2D.fade(AgentRender2D.mix(BUTTON, hoverColor, t), shown)));
        AgentRender2D.roundedOutline(g, x, y, w, h, 10, 1,
                c(AgentRender2D.fade(AgentRender2D.mix(POPUP_BORDER, TEXT_SIDEBAR, t), shown)));
        AgentUiFont.SEMIBOLD.drawCentered(g, label, x + w / 2, y + h / 2, c(AgentRender2D.fade(TEXT, shown)));
        hit(x, y, w, h, action, null);
    }

    // ---- model & reasoning effort slider (1:1 Codex Ultra slider) -----------------------------

    private static final int EFFORT_BLUE = 0xFF3988F6, EFFORT_BLUE_TEXT = 0xFF4A95F0;
    private static final int ULTRA_PURPLE = 0xFFA96BF0, ULTRA_BOLT = 0xFF9B48EB, ULTRA_SPARK = 0xFFA56BE9;
    private static final int[] ULTRA_STOPS = {0xFF3065DE, 0xFF7757EE, 0xFFB052F1, 0xFF7D42E7, 0xFF5631D0};
    private static final float[] ULTRA_AT = {0, 0.32f, 0.53f, 0.76f, 1};
    private static final int[][] SPARK_SEEDS = {{17, 15}, {20, 12}, {28, 18}, {48, 21}, {69, 23}, {95, 15}, {112, 20},
            {134, 15}, {138, 24}, {150, 9}, {165, 20}, {177, 10}, {190, 22}, {198, 26}, {217, 15},
            {237, 18}, {254, 12}, {275, 24}, {290, 14}, {315, 20}};
    private static final String ULTRA_WARNING = "更快消耗使用额度";

    protected record EffortStyle(float k, AgentUiFont heading, AgentUiFont caption, AgentUiFont option,
                                 AgentUiFont icon, AgentUiFont smallIcon,
                                 int background, int border, int text, int secondary, int muted,
                                 int hoverBg, int rail, int knob) {
    }

    protected static boolean fastMode;
    protected boolean effortModels, effortDragging;
    protected int effortPreview = -1;
    protected long ultraEnteredAt;
    protected float effortAnchorRight, effortAnchorBottom;
    protected float effortPopupX, effortPopupY, effortPopupW, effortPopupH;
    protected float effortTriggerX, effortTriggerY, effortTriggerW, effortTriggerH;
    private float effortRailX, effortRailY, effortRailW, effortK = 1;
    private float sparkSpeed, sparkFrom, sparkTarget, sparkTravel;
    private long sparkChangedAt;
    private Runnable effortTooltip;

    protected EffortStyle effortStyle() {
        return new EffortStyle(1.2f, AgentUiFont.SEMIBOLD, AgentUiFont.SMALL, AgentUiFont.SMALL,
                AgentUiFont.ICON_S, AgentUiFont.Z_ICON_XS,
                POPUP, POPUP_BORDER, TEXT, 0xFFB4B5BA, ICON, ITEM_ACTIVE, 0xFF454752, 0xFFF2F2F4);
    }

    private List<String> currentEfforts() {
        List<String> efforts = backend().supportedEfforts();
        return efforts.isEmpty() ? List.of("default") : efforts;
    }

    private boolean isUltraIndex(List<String> efforts, int idx) {
        if (efforts.size() <= 1 || idx != efforts.size() - 1) return false;
        String id = efforts.get(idx).toLowerCase(Locale.ROOT);
        return id.equals("max") || id.equals("ultra") || id.equals("xhigh") || efforts.size() >= 4;
    }

    protected void drawEffortTrigger(DrawContext g, float right, float cy, AgentUiFont font, AgentUiFont icon,
                                     float padX, float height, float radius, int text, int muted, int hoverBg) {
        AgentBackend active = backend();
        boolean linked = active.state() != AgentBackendState.UNCONFIGURED && !active.models().isEmpty();
        List<String> efforts = currentEfforts();
        int idx = Math.max(0, Math.min(efforts.size() - 1, active.effortIndex()));
        String model = linked ? active.selectedModelDisplay() : active.type().modeName() + " 未就绪";
        String effort = linked ? " " + AgentBackend.effortLabel(efforts.get(idx)) : "";
        boolean ultra = linked && isUltraIndex(efforts, idx);
        float iconW = icon.size();
        float boltW = linked && fastMode ? iconW + 3 : 0;
        float w = padX + boltW + font.width(model) + font.width(effort) + 5 + iconW + padX * 0.6f;
        float x = right - w, y = cy - height / 2;
        float t = anim("effortTrigger", linked && (hover(x, y, w, height) || modelOpen) ? 1 : 0, 18);
        AgentRender2D.roundedRect(g, x, y, w, height, radius, c(AgentRender2D.fade(hoverBg, t)));
        float tx = x + padX;
        if (boltW > 0) {
            drawBolt(g, tx + iconW / 2, cy, iconW * 0.82f, c(text), true);
            tx += boltW;
        }
        font.drawMiddle(g, model, tx, cy, c(linked ? text : muted));
        tx += font.width(model);
        font.drawMiddle(g, effort, tx, cy, c(ultra ? ULTRA_PURPLE : muted));
        tx += font.width(effort) + 5;
        float turn = ease(anim("effortChevron", modelOpen ? 1 : 0, 16));
        float chevronX = tx + iconW / 2;
        g.getMatrices().pushMatrix();
        g.getMatrices().translate(chevronX, cy);
        g.getMatrices().rotate((float) Math.PI * turn);
        g.getMatrices().translate(-chevronX, -cy);
        icon.icon(g, AgentIcons.CHEVRON_DOWN, chevronX, cy, c(muted));
        g.getMatrices().popMatrix();
        effortTriggerX = x;
        effortTriggerY = y;
        effortTriggerW = w;
        effortTriggerH = height;
        if (linked) {
            hit(x, y, w, height, () -> {
                if (modelOpen) closeEffortPopup();
                else {
                    modelOpen = true;
                    effortModels = false;
                }
            }, null);
        } else {
            hit(x, y, w, height, () -> accountOpen = true, null);
        }
    }

    protected void drawBolt(DrawContext g, float cx, float cy, float size, int color, boolean filled) {
        float u = size / 24f, ox = cx - 12 * u, oy = cy - 12 * u;
        if (filled) {
            AgentRender2D.quad(g, ox + 4 * u, oy + 14 * u, ox + 13.6f * u, oy + 2.2f * u,
                    ox + 11.6f * u, oy + 10 * u, ox + 12.4f * u, oy + 14 * u, color, color, color, color);
            AgentRender2D.quad(g, ox + 11.6f * u, oy + 10 * u, ox + 20 * u, oy + 10 * u,
                    ox + 10.4f * u, oy + 21.8f * u, ox + 12.4f * u, oy + 14 * u, color, color, color, color);
        }
        float scale = size / AgentUiFont.ICON_S.size();
        g.getMatrices().pushMatrix();
        g.getMatrices().translate(cx, cy);
        g.getMatrices().scale(scale, scale);
        AgentUiFont.ICON_S.icon(g, AgentIcons.ZAP, 0, 0, color);
        g.getMatrices().popMatrix();
    }

    protected void closeEffortPopup() {
        if (effortDragging) commitEffort();
        modelOpen = false;
    }

    protected boolean insideEffortPopup(float px, float py) {
        boolean card = effortPopupW > 0 && px >= effortPopupX && px < effortPopupX + effortPopupW
                && py >= effortPopupY && py < effortPopupY + effortPopupH;
        boolean trigger = px >= effortTriggerX && px < effortTriggerX + effortTriggerW
                && py >= effortTriggerY && py < effortTriggerY + effortTriggerH;
        return card || trigger;
    }

    private void setEffortPreview(int level) {
        List<String> efforts = currentEfforts();
        int max = Math.max(0, efforts.size() - 1);
        int clamped = Math.max(0, Math.min(max, level));
        int before = effortPreview >= 0 ? effortPreview : backend().effortIndex();
        effortPreview = clamped;
        if (isUltraIndex(efforts, clamped) && !isUltraIndex(efforts, before)) ultraEnteredAt = System.currentTimeMillis();
        else if (!isUltraIndex(efforts, clamped)) ultraEnteredAt = 0;
    }

    protected void commitEffort() {
        List<String> efforts = currentEfforts();
        if (effortPreview >= 0 && effortPreview < efforts.size() && effortPreview != backend().effortIndex()) {
            backend().setEffort(efforts.get(effortPreview));
        }
        effortPreview = -1;
        effortDragging = false;
    }

    private int nearestEffort() {
        List<String> efforts = currentEfforts();
        if (efforts.size() <= 1) return 0;
        float travel = Math.max(1, effortRailW - 30 * effortK);
        float f = Math.max(0, Math.min(1, (mouseX - effortRailX - 15 * effortK) / travel));
        return Math.round(f * (efforts.size() - 1));
    }

    protected void drawEffortPopup(DrawContext g, EffortStyle st) {
        float shown = anim("effortPopup", modelOpen ? 1 : 0, 20);
        if (shown < 0.01f) {
            effortPopupW = 0;
            ultraEnteredAt = 0;
            return;
        }
        float k = st.k();
        effortK = k;
        List<String> efforts = currentEfforts();
        if (effortDragging) setEffortPreview(nearestEffort());
        int index = Math.max(0, Math.min(efforts.size() - 1,
                effortPreview >= 0 ? effortPreview : backend().effortIndex()));
        boolean ultra = isUltraIndex(efforts, index);

        List<AgentModelOption> modelList = backend().models();
        int visibleModels = Math.min(10, Math.max(1, modelList.size()));
        float models = ease(anim("effortModels", effortModels ? 1 : 0, 16));
        float mainH = 104 * k, modelsH = (5 + 24 + visibleModels * 30 + 5) * k;
        float h = mainH + (modelsH - mainH) * models, w = 272 * k;
        float x = Math.round(Math.max(8, Math.min(W - 8 - w, effortAnchorRight - w)));
        float bottom = effortAnchorBottom + (1 - shown) * 5 * k, y = bottom - h;
        effortPopupX = x;
        effortPopupY = effortAnchorBottom - h;
        effortPopupW = w;
        effortPopupH = h;

        g.createNewRootLayer();
        AgentRender2D.shadow(g, x, y, w, h, 14 * k, 34 * k, 10 * k, c(AgentRender2D.fade(0x8C000000, shown)));
        AgentRender2D.roundedRect(g, x, y, w, h, 14 * k, c(AgentRender2D.fade(st.background(), shown)));
        AgentRender2D.roundedOutline(g, x, y, w, h, 14 * k, 1, c(AgentRender2D.fade(st.border(), shown)));
        hit(x, y, w, h, () -> {}, null);
        effortTooltip = null;
        pushClip(g, x, y, w, h);
        if (models < 0.99f) {
            drawEffortMain(g, x, bottom - mainH + models * 5 * k, w, st, shown * (1 - models),
                    efforts, index, ultra, modelOpen && !effortModels);
        }
        if (models > 0.01f) {
            drawEffortModels(g, x, bottom - modelsH + (1 - models) * 5 * k, w, st, shown * models,
                    modelList, visibleModels, modelOpen && effortModels);
        }
        popClip(g);
        if (models < 0.5f) drawUltraBurst(g, k, shown);
        if (effortTooltip != null) effortTooltip.run();
    }

    private void drawEffortMain(DrawContext g, float x, float y, float w, EffortStyle st, float fade,
                                List<String> efforts, int index, boolean ultra, boolean live) {
        float k = st.k();
        long now = System.currentTimeMillis();
        boolean message = ultraEnteredAt > 0 && now - ultraEnteredAt < 1800;
        float messageT = anim("effortMessage", message ? 1 : 0, 14);
        float toolFade = fade * (1 - messageT);

        // Fast bolt, top-left.
        float ts = 28 * k, fx = x + 7 * k, fy = y + 7 * k;
        boolean fastHover = live && !message && hover(fx, fy, ts, ts);
        float fh = anim("effortFastHover", fastHover ? 1 : 0, 20);
        AgentRender2D.roundedRect(g, fx, fy, ts, ts, 8 * k, c(AgentRender2D.fade(st.hoverBg(), fh * toolFade)));
        int fastColor = fastMode ? (ultra ? ULTRA_BOLT : EFFORT_BLUE) : st.muted();
        drawBolt(g, fx + ts / 2, fy + ts / 2, 16 * k, c(AgentRender2D.fade(fastColor, toolFade)), fastMode);
        if (live && !message) {
            hit(fx, fy, ts, ts, () -> fastMode = !fastMode, null);
            if (fastHover) {
                effortTooltip = () -> drawEffortTooltip(g, st, fx + ts / 2, fy - 4 * k, false,
                        "1.5倍速", "视觉特效模式");
            }
        }

        // Reset, top-right.
        float rx = x + w - 7 * k - ts;
        boolean resetHover = live && !message && hover(rx, fy, ts, ts);
        float rh = anim("effortResetHover", resetHover ? 1 : 0, 20);
        AgentRender2D.roundedRect(g, rx, fy, ts, ts, 8 * k, c(AgentRender2D.fade(st.hoverBg(), rh * toolFade)));
        st.icon().icon(g, AgentIcons.ROTATE_CCW, rx + ts / 2, fy + ts / 2, c(AgentRender2D.fade(st.muted(), toolFade)));
        if (live && !message) {
            hit(rx, fy, ts, ts, () -> {
                effortPreview = -1;
                ultraEnteredAt = 0;
                backend().setEffort(backend().defaultEffort());
            }, null);
            if (resetHover) {
                effortTooltip = () -> drawEffortTooltip(g, st, rx + ts + 15 * k, fy - 4 * k, true, "重置为默认", null);
            }
        }

        // Middle model & effort link.
        float lx = x + 43 * k, lw = w - 86 * k, ly = y + 8 * k, lh = 42 * k;
        boolean linkHover = live && !message && hover(lx, ly, lw, lh);
        float linkT = anim("effortLinkHover", linkHover ? 1 : 0, 20);
        AgentRender2D.roundedRect(g, lx, ly, lw, lh, 5 * k, c(AgentRender2D.fade(st.hoverBg(), linkT * toolFade)));
        String label = AgentBackend.effortLabel(efforts.get(index));
        float chevron = st.smallIcon().size();
        float headingW = st.heading().width(label) + 3 * k + chevron;
        float headingX = x + w / 2 - headingW / 2, headingY = ly + 12 * k;
        st.heading().drawMiddle(g, label, headingX, headingY,
                c(AgentRender2D.fade(ultra ? ULTRA_PURPLE : EFFORT_BLUE_TEXT, toolFade)));
        st.smallIcon().icon(g, AgentIcons.CHEVRON_RIGHT, headingX + headingW - chevron / 2, headingY + k,
                c(AgentRender2D.fade(st.muted(), toolFade)));
        String model = st.caption().ellipsize(backend().selectedModelDisplay(), lw - 8 * k);
        st.caption().drawCentered(g, model, x + w / 2, ly + 31 * k, c(AgentRender2D.fade(st.secondary(), toolFade)));
        if (live && !message) hit(lx, ly, lw, lh, () -> effortModels = true, null);

        if (messageT > 0.01f) drawUltraWarning(g, st, x + w / 2, y + 29 * k, fade * messageT, now);

        // Rail.
        float railX = x + 12 * k, railY = y + 65 * k, railW = w - 24 * k, railH = 26 * k, radius = 13 * k;
        effortRailX = railX;
        effortRailY = railY;
        effortRailW = railW;
        int levels = efforts.size();
        float travel = railW - 30 * k;
        float targetPos = levels <= 1 ? 1.0f : index / (float) (levels - 1);
        float pos = anim("effortPos", targetPos, 20);
        float fillW = travel * pos + 15 * k;
        AgentRender2D.roundedRect(g, railX, railY, railW, railH, radius, c(AgentRender2D.fade(st.rail(), fade)));

        float ultraT = anim("effortUltra", ultra ? 1 : 0, ultra ? 2.2f : 3.2f);
        float slide = ease(anim("effortUltraSlide", ultra ? 1 : 0, 2.6f));
        double clock = (now - openedAt) / 1000.0;
        float glowW = fillW + 48 * k, glowX = railX - 24 * k + glowW * 0.42f * (1 - slide);
        double swing = (clock % 9.0) / 4.5;
        swing = swing > 1 ? 2 - swing : swing;
        swing = swing * swing * (3 - 2 * swing);
        float shineW = fillW + 80 * k, shineX = railX - 40 * k + shineW * (float) (-0.45 + 0.9 * swing);
        AgentRender2D.gradientBar(g, railX, railY, fillW, railH, radius, 0, px -> {
            int color = EFFORT_BLUE;
            if (ultraT > 0.001f) {
                float u = (px - glowX) / glowW;
                if (u >= 0 && u <= 1) {
                    float mask = u < 0.22f ? u / 0.22f : u > 0.78f ? (1 - u) / 0.22f : 1;
                    color = AgentRender2D.mix(color, ultraGradient(u), 0.9f * ultraT * mask);
                }
                float v = (px - shineX) / shineW;
                color = AgentRender2D.mix(color, 0xFFFFFFFF, ultraT * shimmer(v));
            }
            return c(AgentRender2D.fade(color, fade));
        });
        drawSparks(g, railX, railY, fillW, railH, k, fade, ultra, clock);

        int hovered = live && (effortDragging || hover(railX, railY - 4 * k, railW, railH + 8 * k)) ? nearestEffort() : -1;
        float dots = anim("effortDots", ultra ? 0 : 1, ultra ? 30 : 9);
        for (int i = 0; i < levels; i++) {
            float covered = anim("effortCovered" + i, fastMode && i < index ? 0 : 1, 14);
            float dotAlpha = dots * covered * fade;
            if (dotAlpha < 0.01f) continue;
            float grow = anim("effortDot" + i, hovered == i ? 1.75f : 1, 22);
            float cx = railX + 15 * k + (levels <= 1 ? travel : travel * i / (levels - 1));
            int color = i <= index ? 0x65FFFFFF : st.muted();
            AgentRender2D.circle(g, cx, railY + 13 * k, 2 * k * grow, c(AgentRender2D.fade(color, dotAlpha)));
        }

        // Knob.
        float knobX = railX + travel * pos, knobY = railY - 2 * k, size = 30 * k;
        boolean knobHover = live && (effortDragging || hover(knobX, knobY, size, size));
        float scale = anim("effortKnob", knobHover ? 1.08f : 1, 22);
        float r = size / 2 * scale, cx = knobX + size / 2, cy = knobY + size / 2;
        AgentRender2D.shadow(g, cx - r, cy - r, r * 2, r * 2, r, 10 * k, 2 * k, c(AgentRender2D.fade(0x70000000, fade)));
        AgentRender2D.circle(g, cx, cy, r, c(AgentRender2D.fade(st.knob(), fade)));
        AgentRender2D.circleOutline(g, cx, cy, r, 0.5f * k, c(AgentRender2D.fade(0x26000000, fade)));
        if (live && levels > 1) {
            hit(railX, knobY, railW, size, () -> {
                effortDragging = true;
                setEffortPreview(nearestEffort());
            }, null);
        }
    }

    private static int ultraGradient(float u) {
        for (int i = 1; i < ULTRA_AT.length; i++) {
            if (u <= ULTRA_AT[i]) {
                return AgentRender2D.mix(ULTRA_STOPS[i - 1], ULTRA_STOPS[i],
                        (u - ULTRA_AT[i - 1]) / (ULTRA_AT[i] - ULTRA_AT[i - 1]));
            }
        }
        return ULTRA_STOPS[ULTRA_STOPS.length - 1];
    }

    private static float shimmer(float v) {
        float[] at = {0.18f, 0.35f, 0.48f, 0.66f, 0.84f};
        float[] alphas = {0, 0.03f, 0.19f, 0.024f, 0};
        if (v <= at[0] || v >= at[4]) return 0;
        for (int i = 1; i < at.length; i++) {
            if (v <= at[i]) return alphas[i - 1] + (alphas[i] - alphas[i - 1]) * (v - at[i - 1]) / (at[i] - at[i - 1]);
        }
        return 0;
    }

    private void drawSparks(DrawContext g, float railX, float railY, float fillW, float railH, float k,
                            float fade, boolean ultra, double clock) {
        long now = System.currentTimeMillis();
        float target = ultra && fastMode ? 1 : 0;
        if (target != sparkTarget) {
            sparkFrom = sparkSpeed;
            sparkTarget = target;
            sparkChangedAt = now;
        }
        float p = Math.min(1, Math.max(0, (now - sparkChangedAt) / (target > 0 ? 600f : 750f)));
        sparkSpeed = sparkFrom + (sparkTarget - sparkFrom) * p * p * (3 - 2 * p);
        if (ultra) sparkTravel += dt * sparkSpeed;
        float shown = anim("effortSparks", ultra || fastMode ? 1 : 0, 10) * fade;
        if (shown < 0.01f) return;
        float speed = ultra ? sparkSpeed : 0;
        float width = effortRailW / k;
        pushClip(g, railX, railY, fillW, railH);
        for (int i = 0; i < SPARK_SEEDS.length; i++) {
            double phase = i * 2.39;
            double offset = ultra ? sparkTravel * (145 + i % 6 * 17) : 0;
            double sx = SPARK_SEEDS[i][0] / 346.0 * width - offset + Math.sin(clock * 9 + phase) * 0.7 * (1 - speed);
            sx = (sx % width + width) % width;
            double sy = (SPARK_SEEDS[i][1] + Math.cos(clock * 10 + phase) * 0.55 * (1 - speed)
                    + Math.sin(clock * 1.3 + phase) * 0.8 * speed) * 26 / 36;
            double idle = 0.55 + 0.3 * (0.5 + 0.5 * Math.sin(clock * 1.1 + phase));
            double moving = 0.3 + 0.45 * (0.5 + 0.5 * Math.sin(clock * 2.4 + phase));
            float radius = (i % 7 == 0 ? 2.1f : i % 4 == 0 ? 1.55f : 1.1f) * 26 / 36f;
            float a = (float) (idle + (moving - idle) * speed) * shown;
            AgentRender2D.circle(g, railX + (float) sx * k, railY + (float) sy * k, radius * k,
                    c(AgentRender2D.withAlpha(0xFFFFFF, Math.round(255 * a))));
        }
        popClip(g);
    }

    private void drawUltraBurst(DrawContext g, float k, float fade) {
        if (ultraEnteredAt == 0) return;
        float age = (System.currentTimeMillis() - ultraEnteredAt - 220) / 1000f;
        if (age < 0 || age >= 0.52f) return;
        float unit = 52f / 144f * k;
        float cx = effortRailX + effortRailW - 15 * k, cy = effortRailY + 13 * k;
        int color = AgentRender2D.withAlpha(ULTRA_SPARK, Math.round(255 * 0.7f * (1 - age / 0.52f) * fade));
        for (int i = 0; i < 22; i++) {
            double angle = i * 2.399 + 0.18;
            float px = cx + (float) (Math.cos(angle) * (43 + (48 + i % 5 * 12) * age * 2)) * unit;
            float py = cy + (float) (Math.sin(angle) * (43 + (48 + i % 4 * 10) * age * 2)) * unit;
            float radius = (i % 6 == 0 ? 2.3f : 1.35f) * 2 * (1 - age) * unit;
            AgentRender2D.circle(g, px, py, radius, c(color));
        }
    }

    private void drawUltraWarning(DrawContext g, EffortStyle st, float cx, float cy, float fade, long now) {
        AgentUiFont font = st.heading();
        float total = font.width(ULTRA_WARNING);
        float p = Math.max(0, Math.min(1, (now - ultraEnteredAt - 200) / 1100f));
        float band = (-0.5f + 2 * p) * total, half = 0.24f * total;
        float left = cx - total / 2, x = left;
        for (int i = 0; i < ULTRA_WARNING.length(); i++) {
            String ch = String.valueOf(ULTRA_WARNING.charAt(i));
            float cw = font.width(ch);
            float d = Math.abs(x + cw / 2 - left - band) / half;
            int color = AgentRender2D.mix(ULTRA_PURPLE, 0xFFF0E2FF, Math.max(0, 1 - d));
            font.drawMiddle(g, ch, x, cy, c(AgentRender2D.fade(color, fade)));
            x += cw;
        }
    }

    private void drawEffortTooltip(DrawContext g, EffortStyle st, float anchorX, float bottom,
                                   boolean alignRight, String first, String second) {
        float k = st.k();
        AgentUiFont font = st.caption();
        float lineH = 18 * k;
        float w = Math.max(font.width(first), second == null ? 0 : font.width(second)) + 18 * k;
        float h = (second == null ? 1 : 2) * lineH + 12 * k;
        float x = alignRight ? anchorX - w : anchorX - w / 2, y = bottom - h;
        AgentRender2D.shadow(g, x, y, w, h, 8 * k, 18 * k, 4 * k, c(0x80000000));
        AgentRender2D.roundedRect(g, x, y, w, h, 8 * k, c(st.background()));
        AgentRender2D.roundedOutline(g, x, y, w, h, 8 * k, 1, c(st.border()));
        font.drawCentered(g, first, x + w / 2, y + 6 * k + lineH / 2, c(st.text()));
        if (second != null) font.drawCentered(g, second, x + w / 2, y + 6 * k + lineH * 1.5f, c(st.secondary()));
    }

    private void drawEffortModels(DrawContext g, float x, float y, float w, EffortStyle st, float fade,
                                  List<AgentModelOption> modelList, int limit, boolean live) {
        float k = st.k(), pad = 5 * k;
        float titleY = y + pad + 12 * k;
        st.caption().drawMiddle(g, "选择模型 (" + backend().type().modeName() + ")",
                x + pad + 8 * k, titleY, c(AgentRender2D.fade(st.muted(), fade)));
        float bs = 22 * k, bx = x + w - pad - 2 * k - bs, by = titleY - bs / 2;
        boolean backHover = live && hover(bx, by, bs, bs);
        float bh = anim("effortBack", backHover ? 1 : 0, 20);
        AgentRender2D.roundedRect(g, bx, by, bs, bs, 5 * k, c(AgentRender2D.fade(st.hoverBg(), bh * fade)));
        st.smallIcon().icon(g, AgentIcons.CHEVRON_LEFT, bx + bs / 2, by + bs / 2, c(AgentRender2D.fade(st.muted(), fade)));
        if (live) hit(bx, by, bs, bs, () -> effortModels = false, null);

        float rowY = y + pad + 24 * k, rowH = 30 * k;
        String currentKey = backend().selectedModelKey();
        int count = Math.min(limit, modelList.size());
        for (int i = 0; i < count; i++) {
            AgentModelOption candidate = modelList.get(i);
            boolean active = candidate.selectionKey().equals(currentKey) || candidate.id().equals(currentKey);
            boolean hovered = live && hover(x + pad, rowY, w - pad * 2, rowH);
            float t = anim("effortRow" + candidate.selectionKey(), hovered ? 1 : 0, 20);
            AgentRender2D.roundedRect(g, x + pad, rowY, w - pad * 2, rowH, 8 * k,
                    c(AgentRender2D.fade(st.hoverBg(), t * fade)));
            st.option().drawMiddle(g, st.option().ellipsize(candidate.displayName(), w - pad * 2 - 40 * k),
                    x + pad + 8 * k, rowY + rowH / 2, c(AgentRender2D.fade(st.text(), fade)));
            if (active) {
                st.icon().icon(g, AgentIcons.CHECK, x + w - pad - 8 * k - st.icon().size() / 2, rowY + rowH / 2,
                        c(AgentRender2D.fade(st.text(), fade)));
            }
            if (live) {
                hit(x + pad, rowY, w - pad * 2, rowH, () -> {
                    backend().selectModel(candidate.selectionKey());
                    effortModels = false;
                }, null);
            }
            rowY += rowH;
        }
    }

    // ---- usage & runtime popup ----------------------------------------------------------------

    protected void drawUsagePopup(DrawContext g) {
        float shown = anim("usagePopup", usageOpen ? 1 : 0, 20);
        if (shown < 0.01f) return;
        g.createNewRootLayer();
        float x = usagePopupX, y = usagePopupY + (1 - shown) * 10, w = USAGE_POPUP_W, h = USAGE_POPUP_H;
        AgentRender2D.shadow(g, x, y, w, h, 12, 30, 12, c(AgentRender2D.fade(0x90000000, shown)));
        AgentRender2D.roundedRect(g, x, y, w, h, 12, c(AgentRender2D.fade(POPUP, shown)));
        AgentRender2D.roundedOutline(g, x, y, w, h, 12, 1, c(AgentRender2D.fade(POPUP_BORDER, shown)));
        String heading = hub.activeBackendType() == AgentBackendType.CODEX ? "额度用量" : "Harness 状态";
        AgentUiFont.TITLE.drawMiddle(g, heading, x + 22, y + 30, c(AgentRender2D.fade(TEXT, shown)));
        iconButton(g, AgentIcons.ROTATE_CCW, x + w - 62, y + 30, 30, ICON, this::refreshUsage);
        iconButton(g, AgentIcons.X, x + w - 30, y + 30, 30, ICON, () -> usageOpen = false);

        if (hub.activeBackendType() == AgentBackendType.HARNESS) {
            HarnessAgentBackend harness = harnessBackend();
            float rowY = y + 78;
            AgentUiFont.SEMIBOLD.drawMiddle(g, "状态: " + harness.state().name(), x + 22, rowY, c(AgentRender2D.fade(TEXT, shown)));
            AgentUiFont.SMALL.drawMiddle(g, AgentUiFont.SMALL.ellipsize(harness.providerDetail(), w - 44),
                    x + 22, rowY + 26, c(AgentRender2D.fade(TEXT_MUTED, shown)));
            AgentUiFont.SMALL.drawMiddle(g, "模型: " + AgentUiFont.SMALL.ellipsize(harness.selectedModelDisplay(), w - 88),
                    x + 22, rowY + 56, c(AgentRender2D.fade(TEXT_SIDEBAR, shown)));
            AgentUiFont.SMALL.drawMiddle(g, "已接入工具: " + harness.toolNames().size() + " · 对话数: " + harness.sessions().size(),
                    x + 22, rowY + 84, c(AgentRender2D.fade(TEXT_SIDEBAR, shown)));
            AgentUiFont.SMALL.drawMiddle(g, "点右上角按钮可刷新模型目录与工具列表",
                    x + 22, y + h - 28, c(AgentRender2D.fade(TEXT_MUTED, shown)));
            return;
        }

        AgentUsage usage = codexBackend().usage();
        if (usage == null) {
            float hintY = y + 78;
            String hint = codexBackend().genericConfigured()
                    ? "当前使用自定义 API 通道 (" + codexBackend().providerName() + ")，额度以服务商控制台为准。"
                    : "还没有用量数据。发一条消息，或点右上角刷新（会发送一次极小的探测请求）。";
            for (String line : wrap(AgentUiFont.SMALL, hint, w - 44, 4)) {
                AgentUiFont.SMALL.drawMiddle(g, line, x + 22, hintY, c(AgentRender2D.fade(TEXT_MUTED, shown)));
                hintY += 20;
            }
            return;
        }

        float rowY = y + 76;
        String plan = planName(usage.plan() == null ? "codex" : usage.plan());
        float badgeW = AgentUiFont.SEMIBOLD.width(plan) + 24;
        AgentRender2D.roundedRect(g, x + 22, rowY - 14, badgeW, 28, 8, c(AgentRender2D.fade(TAB, shown)));
        AgentUiFont.SEMIBOLD.drawCentered(g, plan, x + 22 + badgeW / 2, rowY, c(AgentRender2D.fade(TEXT, shown)));

        rowY += 44;
        int used = usage.primaryUsedPercent();
        String windowLabel = usage.primaryWindowMinutes() >= 10000 ? "周限额" : "主窗口";
        AgentUiFont.SEMIBOLD.drawMiddle(g, windowLabel, x + 22, rowY, c(AgentRender2D.fade(TEXT, shown)));
        AgentUiFont.SEMIBOLD.drawRight(g, "已用 " + used + "%", x + w - 22, rowY,
                c(AgentRender2D.fade(used >= 90 ? 0xFFE5544B : PINK, shown)));
        float barY = rowY + 22;
        AgentRender2D.roundedRect(g, x + 22, barY - 2, w - 44, 4, 2, c(AgentRender2D.fade(TRACK, shown)));
        float fill = (w - 44) * Math.max(0, Math.min(100, used)) / 100f;
        if (fill > 1) AgentRender2D.roundedRect(g, x + 22, barY - 2, fill, 4, 2, c(AgentRender2D.fade(PINK, shown)));
        if (usage.primaryResetAt() > 0) {
            String reset = Instant.ofEpochSecond(usage.primaryResetAt())
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
            AgentUiFont.SMALL.drawMiddle(g, windowLabel + "重置于 " + reset, x + 22, barY + 22,
                    c(AgentRender2D.fade(TEXT_MUTED, shown)));
        }

        float bottomY = y + h - 30;
        if (usage.secondaryUsedPercent() > 0) {
            AgentUiFont.SMALL.drawMiddle(g, "短窗口已用 " + usage.secondaryUsedPercent() + "%", x + 22, bottomY - 24,
                    c(AgentRender2D.fade(TEXT_MUTED, shown)));
        }
        String credits = usage.hasCredits() ? usage.creditBalance() + " credits" : "无 credits";
        AgentUiFont.SMALL.drawMiddle(g, "Credits: " + credits, x + 22, bottomY, c(AgentRender2D.fade(TEXT_SIDEBAR, shown)));
    }

    protected void refreshUsage() {
        if (hub.activeBackendType() == AgentBackendType.HARNESS) {
            harnessBackend().refresh();
            showToast("正在刷新 DeepSeek Harness 状态…");
            return;
        }
        if (codexBackend().state() == AgentBackendState.THINKING) {
            showToast("回复结束后再刷新");
            return;
        }
        showToast("正在刷新用量…");
        codexBackend().probeUsage(() -> {
            if (codexBackend().usage() == null) showToastError("用量刷新失败");
            else showToast("用量已更新");
        });
    }

    protected static String planName(String plan) {
        return switch (plan) {
            case "plus" -> "Plus";
            case "prolite" -> "Pro Lite";
            case "pro" -> "Pro";
            case "free" -> "Free";
            case "business" -> "Business";
            case "team" -> "Team";
            default -> plan.isEmpty() ? "Codex" : plan.substring(0, 1).toUpperCase(Locale.ROOT) + plan.substring(1);
        };
    }

    // ---- menu dropdown ------------------------------------------------------------------------

    protected void drawMenuDropdown(DrawContext g) {
        float shown = anim("dropdown", openMenu >= 0 ? 1 : 0, 20);
        int menu = openMenu >= 0 ? openMenu : lastMenu;
        if (shown < 0.01f || menu < 0) return;
        lastMenu = menu;
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        switch (menu) {
            case 0 -> {
                labels.add("新建对话");
                actions.add(this::startNewChat);
                labels.add("打开 API 设置");
                actions.add(this::openApiSettings);
                labels.add("刷新当前后端");
                actions.add(() -> {
                    backend().refresh();
                    showToast("已刷新 " + backend().type().displayName());
                });
                labels.add("关闭");
                actions.add(this::close);
            }
            case 1 -> {
                labels.add("清空输入");
                actions.add(() -> {
                    input = "";
                    updateCompletions();
                });
                labels.add("插入指令前缀 .");
                actions.add(() -> {
                    input = ".";
                    updateCompletions();
                });
                labels.add("清空当前对话");
                actions.add(this::clearChatAction);
            }
            case 2 -> {
                labels.add(sidebarOpen ? "隐藏侧边栏" : "显示侧边栏");
                actions.add(() -> sidebarOpen = !sidebarOpen);
                labels.add("后端: 切换至 " + (hub.activeBackendType() == AgentBackendType.CODEX ? "Harness" : "Codex"));
                actions.add(this::toggleBackend);
                labels.add("切换到 ZCode GUI");
                actions.add(() -> switchFrontend(AgentFrontendType.ZCODE));
                labels.add("切换到 DeepSeek Harness");
                actions.add(() -> switchFrontend(AgentFrontendType.HARNESS));
            }
            default -> {
                labels.add("AI 指令帮助 (.ai help)");
                actions.add(() -> runCommand(".ai help"));
                labels.add("关于 Omix Agent 架构");
                actions.add(() -> showToast("多前端(Harness/Codex/ZCode) × 多后端(Harness/Codex)"));
            }
        }
        float x = MENU_X[menu] - 8, y = 44 - (1 - shown) * 8, w = 248, rowH = 34, h = labels.size() * rowH + 10;
        g.createNewRootLayer();
        AgentRender2D.shadow(g, x, y, w, h, 10, 30, 12, c(AgentRender2D.fade(0x90000000, shown)));
        AgentRender2D.roundedRect(g, x, y, w, h, 10, c(AgentRender2D.fade(POPUP, shown)));
        AgentRender2D.roundedOutline(g, x, y, w, h, 10, 1, c(AgentRender2D.fade(POPUP_BORDER, shown)));
        for (int i = 0; i < labels.size(); i++) {
            float ry = y + 5 + i * rowH;
            boolean hovered = hover(x + 5, ry, w - 10, rowH);
            float t = anim("dropRow" + menu + i, hovered ? 1 : 0, 22);
            AgentRender2D.roundedRect(g, x + 5, ry, w - 10, rowH, 7, c(AgentRender2D.fade(ITEM_ACTIVE, t * shown)));
            AgentUiFont.BODY.drawMiddle(g, labels.get(i), x + 18, ry + rowH / 2,
                    c(AgentRender2D.fade(TEXT_SIDEBAR, shown)));
            final Runnable action = actions.get(i);
            if (openMenu >= 0) {
                hit(x + 5, ry, w - 10, rowH, () -> {
                    openMenu = -1;
                    action.run();
                }, null);
            }
        }
    }

    // ---- actions & switching ------------------------------------------------------------------

    protected void startNewChat() {
        backend().newSession();
        renamePendingSessionId = null;
        expandedThinking.clear();
        view = View.CHAT;
        chatFollow = true;
        targetScroll = 0;
    }

    protected void switchBackend(AgentBackendType target) {
        if (target == null) return;
        hub.setActiveBackend(target);
        expandedThinking.clear();
        effortPreview = -1;
        effortModels = false;
        showToast("已切换后端至 " + target.displayName());
    }

    protected void toggleBackend() {
        switchBackend(hub.activeBackendType() == AgentBackendType.CODEX
                ? AgentBackendType.HARNESS : AgentBackendType.CODEX);
    }

    protected void switchFrontend(AgentFrontendType target) {
        if (target == null) return;
        hub.openFrontend(target);
    }

    protected void cycleFrontend() {
        AgentFrontendType next = switch (hub.activeFrontendType()) {
            case CODEX -> AgentFrontendType.ZCODE;
            case ZCODE -> AgentFrontendType.HARNESS;
            case HARNESS -> AgentFrontendType.CODEX;
        };
        hub.openFrontend(next);
    }

    protected void prefillPrompt(String prompt) {
        input = prompt;
        typedAt = System.currentTimeMillis();
        view = View.CHAT;
        updateCompletions();
        showToast("已填入提示词，按回车发送");
    }

    protected void navigate(View target) {
        if (target == view) return;
        back.push(view);
        forward.clear();
        setView(target);
    }

    protected void goBack() {
        if (back.isEmpty()) return;
        forward.push(view);
        setView(back.pop());
    }

    protected void goForward() {
        if (forward.isEmpty()) return;
        back.push(view);
        setView(forward.pop());
    }

    protected void setView(View target) {
        view = target;
        viewChangedAt = System.currentTimeMillis();
        targetScroll = 0;
    }

    protected void submit() {
        String text = input.trim();
        if (text.isEmpty()) return;
        if (renamePendingSessionId != null) {
            backend().renameSession(renamePendingSessionId, text);
            renamePendingSessionId = null;
            input = "";
            showToast("已重命名对话");
            updateCompletions();
            return;
        }
        if (text.startsWith(".")) {
            runCommand(text);
            input = "";
        } else {
            sendToActiveBackend(text);
        }
        updateCompletions();
    }

    protected void sendToActiveBackend(String text) {
        AgentBackend active = backend();
        active.ensureLoaded();
        if (active.state() == AgentBackendState.UNCONFIGURED) {
            accountOpen = true;
            showToast("请先配置 " + active.type().displayName() + " 再发送消息");
            return;
        }
        if (active.state() == AgentBackendState.STARTING) {
            showToast(active.type().displayName() + " 正在启动中，请稍候…");
            return;
        }
        if (active.state() == AgentBackendState.FAILED) {
            accountOpen = true;
            showToastError(active.type().displayName() + " 启动失败，请在面板中重启或切换后端");
            return;
        }
        if (active.state() == AgentBackendState.THINKING) {
            showToast(active.isThinkingCurrent() ? "正在回复中，可点发送键停止" : "后台任务进行中，完成后可发送");
            return;
        }
        input = "";
        chatFollow = true;
        view = View.CHAT;
        active.send(text);
    }

    protected void runCommand(String text) {
        if (Client.instance == null || Client.instance.getCommandManager() == null) {
            showToastError("指令管理器未就绪");
            return;
        }
        Client.instance.getCommandManager().executeClientCommand(text);
        showToast("已执行 " + text);
    }

    protected void showToast(String text) {
        toastError = false;
        toast = text;
        toastAt = System.currentTimeMillis();
    }

    protected void showToastError(String text) {
        toastError = true;
        toast = text;
        toastAt = System.currentTimeMillis();
    }

    protected void updateCompletions() {
        if (input.startsWith(".") && Client.instance != null && Client.instance.getCommandManager() != null) {
            completions = Client.instance.getCommandManager().getCompletions(input);
        } else {
            completions = List.of();
        }
        completionIndex = Math.min(completionIndex, Math.max(0, completions.size() - 1));
    }

    protected void applyCompletion() {
        if (completions.isEmpty()) return;
        String choice = completions.get(completionIndex);
        int space = input.lastIndexOf(' ');
        if (space < 0) {
            input = (choice.startsWith(".") ? choice : "." + choice) + " ";
        } else {
            input = input.substring(0, space + 1) + choice + " ";
        }
        completionIndex = 0;
        updateCompletions();
    }

    protected List<ScriptEntry> javaScripts() {
        long now = System.currentTimeMillis();
        if (now - scriptsFetchedAt < 750) return cachedScripts;
        scriptsFetchedAt = now;
        ScriptManager mgr = Client.instance != null ? Client.instance.getScriptManager() : null;
        if (mgr == null) return List.of();
        try {
            JsonObject status = mgr.status();
            List<ScriptEntry> list = new ArrayList<>();
            if (status.has("scripts") && status.get("scripts").isJsonArray()) {
                for (JsonElement el : status.getAsJsonArray("scripts")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject o = el.getAsJsonObject();
                    String id = o.has("id") ? o.get("id").getAsString() : "";
                    boolean loaded = o.has("loaded") && o.get("loaded").getAsBoolean();
                    boolean changed = o.has("changed") && o.get("changed").getAsBoolean();
                    String jobState = o.has("latestJobState") ? o.get("latestJobState").getAsString() : null;
                    List<String> tools = new ArrayList<>();
                    if (o.has("tools") && o.get("tools").isJsonArray()) {
                        JsonArray arr = o.getAsJsonArray("tools");
                        for (JsonElement t : arr) {
                            if (t.isJsonObject() && t.getAsJsonObject().has("name")) {
                                tools.add(t.getAsJsonObject().get("name").getAsString());
                            }
                        }
                    }
                    if (!id.isBlank()) list.add(new ScriptEntry(id, loaded, changed, List.copyOf(tools), jobState));
                }
            }
            cachedScripts = List.copyOf(list);
        } catch (Exception ignored) {
        }
        return cachedScripts;
    }

    // ---- input --------------------------------------------------------------------------------

    protected float toDesignX(double guiX) {
        int scale = client.getWindow().getScaleFactor();
        return (float) ((guiX * scale + scale / 2f - originX) / s);
    }

    protected float toDesignY(double guiY) {
        int scale = client.getWindow().getScaleFactor();
        return (float) ((guiY * scale + scale / 2f - originY) / s);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        float x = toDesignX(click.x()), y = toDesignY(click.y());
        mouseX = x;
        mouseY = y;
        boolean right = click.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
        if (accountOpen && (x < accountPanelX || x >= accountPanelX + ACCOUNT_PANEL_W
                || y < accountPanelY || y >= accountPanelY + ACCOUNT_PANEL_H)) {
            accountOpen = false;
            accountFieldFocused = false;
        }
        if (modelOpen && !insideEffortPopup(x, y)) closeEffortPopup();
        if (usageOpen && (x < usagePopupX || x >= usagePopupX + USAGE_POPUP_W
                || y < usagePopupY || y >= usagePopupY + USAGE_POPUP_H)) {
            usageOpen = false;
        }
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit hit = hits.get(i);
            if (!hit.contains(x, y)) continue;
            Runnable action = right ? hit.right : hit.left;
            if (action == null) continue;
            int menuBefore = openMenu;
            action.run();
            if (openMenu == menuBefore && menuBefore >= 0 && !isMenuHit(hit)) openMenu = -1;
            return true;
        }
        openMenu = -1;
        return true;
    }

    protected boolean isMenuHit(Hit hit) {
        return hit.y() < 46 && hit.x() < 420;
    }

    protected void pasteClipboard() {
        String clip = client != null ? client.keyboard.getClipboard() : "";
        if (clip == null || clip.isBlank()) {
            showToastError("剪贴板是空的，先复制账号 JSON 内容");
            return;
        }
        appendAccountInput(clip);
        showToast("已粘贴 " + clip.length() + " 个字符");
    }

    protected void clearAccountInput() {
        if (accountInput.isEmpty()) {
            showToast("输入框本来就是空的");
            return;
        }
        accountInput = "";
        accountFieldFocused = false;
        showToast("已清空输入");
    }

    protected void clearChatAction() {
        if (backend().messages().isEmpty()) {
            showToast("当前没有对话");
            return;
        }
        backend().clearCurrentSession();
        expandedThinking.clear();
        chatFollow = true;
        targetScroll = 0;
        showToast("对话已清空");
    }

    @Override
    public boolean mouseDragged(Click click, double dx, double dy) {
        mouseX = toDesignX(click.x());
        mouseY = toDesignY(click.y());
        if (effortDragging) {
            setEffortPreview(nearestEffort());
            return true;
        }
        return super.mouseDragged(click, dx, dy);
    }

    @Override
    public boolean mouseReleased(Click click) {
        mouseX = toDesignX(click.x());
        mouseY = toDesignY(click.y());
        if (effortDragging) {
            setEffortPreview(nearestEffort());
            commitEffort();
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        float dx = toDesignX(x);
        if (inspected != null && dx >= PANEL_RIGHT - PANE_W) {
            inspectorTarget = Math.max(0, Math.min(inspectorMax, inspectorTarget - (float) scrollY * 42));
            return true;
        }
        targetScroll = Math.max(0, Math.min(maxScroll, targetScroll - (float) scrollY * 48));
        chatFollow = targetScroll >= maxScroll - 4;
        return true;
    }

    @Override
    public boolean charTyped(CharInput event) {
        if (!event.isValidChar()) return false;
        typeInto(event.asString());
        return true;
    }

    protected void typeInto(String text) {
        if (accountFieldFocused) {
            appendAccountInput(text);
            return;
        }
        if (input.length() + text.length() > MAX_INPUT) {
            showToastError("内容过长：账号 JSON 请通过账号面板导入");
            return;
        }
        input += text;
        typedAt = System.currentTimeMillis();
        completionIndex = 0;
        updateCompletions();
    }

    protected void appendAccountInput(String text) {
        if (accountInput.length() + text.length() > 200_000) {
            showToastError("内容过长");
            return;
        }
        accountInput += text;
        typedAt = System.currentTimeMillis();
    }

    protected void deleteAccountChar(boolean wholeWord) {
        if (accountInput.isEmpty()) return;
        if (wholeWord) {
            accountInput = accountInput.stripTrailing();
            int space = accountInput.lastIndexOf(' ');
            accountInput = space < 0 ? "" : accountInput.substring(0, space + 1);
        } else {
            accountInput = accountInput.substring(0, accountInput.offsetByCodePoints(accountInput.length(), -1));
        }
        typedAt = System.currentTimeMillis();
    }

    @Override
    public boolean keyPressed(KeyInput event) {
        int key = event.key();
        boolean ctrl = (event.modifiers() & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0;
        if (accountFieldFocused) {
            switch (key) {
                case GLFW.GLFW_KEY_ESCAPE -> accountFieldFocused = false;
                case GLFW.GLFW_KEY_BACKSPACE -> deleteAccountChar(ctrl);
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> importAccountText(accountInput);
                case GLFW.GLFW_KEY_V -> {
                    if (ctrl && client != null) appendAccountInput(client.keyboard.getClipboard());
                }
                default -> {
                }
            }
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE -> {
                if (openMenu >= 0) openMenu = -1;
                else if (modelOpen || usageOpen) {
                    closeEffortPopup();
                    usageOpen = false;
                } else if (accountOpen) {
                    accountOpen = false;
                    accountFieldFocused = false;
                } else if (!input.isEmpty()) {
                    input = "";
                    updateCompletions();
                } else if (inspected != null) {
                    inspected = null;
                } else {
                    close();
                }
                return true;
            }
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (!input.isEmpty()) {
                    if (ctrl) {
                        String trimmed = input.stripTrailing();
                        int space = trimmed.lastIndexOf(' ');
                        input = space < 0 ? "" : trimmed.substring(0, space + 1);
                    } else {
                        input = input.substring(0, input.offsetByCodePoints(input.length(), -1));
                    }
                    typedAt = System.currentTimeMillis();
                    updateCompletions();
                }
                return true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                submit();
                return true;
            }
            case GLFW.GLFW_KEY_TAB -> {
                applyCompletion();
                return true;
            }
            case GLFW.GLFW_KEY_UP -> {
                if (!completions.isEmpty()) completionIndex = Math.floorMod(completionIndex - 1, completions.size());
                return true;
            }
            case GLFW.GLFW_KEY_DOWN -> {
                if (!completions.isEmpty()) completionIndex = Math.floorMod(completionIndex + 1, completions.size());
                return true;
            }
            case GLFW.GLFW_KEY_N -> {
                if (ctrl) {
                    startNewChat();
                    return true;
                }
            }
            case GLFW.GLFW_KEY_V -> {
                if (ctrl && client != null) {
                    String clipboard = client.keyboard.getClipboard().replaceAll("[\\r\\n]", " ");
                    if (input.length() + clipboard.length() > MAX_INPUT) {
                        showToastError("内容过长：账号 JSON 请通过账号面板导入");
                        return true;
                    }
                    input += clipboard;
                    typedAt = System.currentTimeMillis();
                    updateCompletions();
                    return true;
                }
            }
            default -> {
            }
        }
        return super.keyPressed(event);
    }

    // ---- helpers ------------------------------------------------------------------------------

    protected void importAccountText(String text) {
        if (text == null || text.isBlank()) {
            showToastError("先在输入框粘贴账号 JSON 内容或路径");
            return;
        }
        try {
            String email = codexBackend().importFromText(text);
            accountInput = "";
            accountFieldFocused = false;
            showToast("已导入 " + (email == null ? "Codex 账号" : email));
        } catch (Exception e) {
            showToastError("导入失败: " + e.getMessage());
        }
    }

    protected static List<String> wrapRich(AgentUiFont font, String text, float maxWidth) {
        String clean = text.replaceAll("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]", "");
        List<String> out = new ArrayList<>();
        for (String raw : clean.split("\n", -1)) {
            if (raw.isBlank()) out.add("");
            else out.addAll(wrap(font, raw, maxWidth, Integer.MAX_VALUE));
        }
        return out;
    }

    protected static List<String> wrap(AgentUiFont font, String text, float maxWidth, int maxLines) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            line.append(text.charAt(i));
            if (font.width(line.toString()) > maxWidth) {
                line.setLength(line.length() - 1);
                if (lines.size() == maxLines - 1) {
                    lines.add(font.ellipsize(line + text.substring(i), maxWidth));
                    return lines;
                }
                lines.add(line.toString());
                line.setLength(0);
                line.append(text.charAt(i));
            }
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }

    protected static String fitLine(String text, String suffix, float maxWidth, AgentUiFont font) {
        float total = font.width(text) + font.width(suffix);
        if (total <= maxWidth || text.length() <= 1) return text;
        float cut = total - maxWidth;
        float acc = 0;
        int i = 0;
        while (i < text.length() - 1 && acc <= cut) {
            acc += font.width(String.valueOf(text.charAt(i)));
            i++;
        }
        return text.substring(i);
    }

    protected int c(int color) {
        return AgentRender2D.fade(color, alpha);
    }

    protected boolean hover(float x, float y, float w, float h) {
        if (openMenu >= 0 && !(y < 46)) {
            float mx = MENU_X[openMenu] - 8;
            if (mouseX >= mx && mouseX < mx + 248 && mouseY >= 44 && mouseY < 220) return false;
        }
        return mouseX >= Math.max(x, clipX0) && mouseY >= Math.max(y, clipY0)
                && mouseX < Math.min(x + w, clipX1) && mouseY < Math.min(y + h, clipY1);
    }

    protected void hit(float x, float y, float w, float h, Runnable left, Runnable right) {
        float x0 = Math.max(x, clipX0), y0 = Math.max(y, clipY0);
        float x1 = Math.min(x + w, clipX1), y1 = Math.min(y + h, clipY1);
        if (x1 > x0 && y1 > y0) hits.add(new Hit(x0, y0, x1 - x0, y1 - y0, left, right));
    }

    protected void pushClip(DrawContext g, float x, float y, float w, float h) {
        clips.push(new float[]{clipX0, clipY0, clipX1, clipY1});
        clipX0 = Math.max(clipX0, x);
        clipY0 = Math.max(clipY0, y);
        clipX1 = Math.min(clipX1, x + w);
        clipY1 = Math.min(clipY1, y + h);
        g.enableScissor((int) Math.floor(clipX0), (int) Math.floor(clipY0),
                (int) Math.ceil(Math.max(clipX0, clipX1)), (int) Math.ceil(Math.max(clipY0, clipY1)));
    }

    protected void popClip(DrawContext g) {
        g.disableScissor();
        float[] previous = clips.pop();
        clipX0 = previous[0];
        clipY0 = previous[1];
        clipX1 = previous[2];
        clipY1 = previous[3];
    }

    protected float anim(String key, float target, float speed) {
        return anim(key, null, target, speed);
    }

    protected float anim(String name, Object owner, float target, float speed) {
        Object key = owner == null ? name : List.of(name, System.identityHashCode(owner));
        float[] state = animations.computeIfAbsent(key, k -> new float[]{target, -1});
        if (state[1] != frame) {
            state[1] = frame;
            float next = state[0] + (target - state[0]) * (1 - (float) Math.exp(-speed * dt));
            state[0] = Math.abs(next - target) < 0.001f ? target : next;
        }
        return state[0];
    }

    protected float approach(float current, float target, float speed) {
        float next = current + (target - current) * (1 - (float) Math.exp(-speed * dt));
        return Math.abs(next - target) < 0.001f ? target : next;
    }

    protected static float ease(float t) {
        float inv = 1 - Math.max(0, Math.min(1, t));
        return 1 - inv * inv * inv;
    }
}
