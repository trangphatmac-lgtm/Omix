package cn.omix.ui.agent;

import cn.omix.ui.agent.render.AgentIcons;
import cn.omix.ui.agent.render.AgentRender2D;
import cn.omix.ui.agent.render.AgentUiFont;
import cn.omix.util.ai.agent.AgentBackend;
import cn.omix.util.ai.agent.AgentBackendState;
import cn.omix.util.ai.agent.AgentBackendType;
import cn.omix.util.ai.agent.AgentFrontendType;
import cn.omix.util.ai.agent.AgentHub;
import cn.omix.util.ai.agent.AgentSessionInfo;
import cn.omix.util.ai.agent.AgentUsage;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 1:1 visual replica of CodexClickgui's ZCode desktop home screen ({@code 1568x802}, authored in
 * 1960x1003 @ 125% coordinates scaled by {@link #p}), re-architected purely as an AI Agent
 * frontend connected to Omix's {@link AgentHub} and active {@link AgentBackend}.
 */
public class ZCodeAgentScreen extends CodexAgentScreen {
    // Exact ZCode palette sampled from reference screenshot.
    private static final int WINDOW = 0xFF2B2B2B, WINDOW_EDGE = 0xFF4A4A4A, CONTENT = 0xFF161616;
    private static final int DIVIDER = 0xFF363636, ROW_HOVER = 0xFF333333, ROW_ACTIVE = 0xFF383838;
    private static final int Z_TEXT = 0xFFD4D4D4, Z_MUTED = 0xFF909090, Z_DIM = 0xFF5E5E5E, Z_ARROW = 0xFF7F7F7F;
    private static final int Z_ORANGE = 0xFFFF8A30;
    private static final int COMPOSER_TOP = 0xFF222222, COMPOSER_BOX = 0xFF2B2B2B, COMPOSER_EDGE = 0xFF4B4B4B;
    private static final int CHIP_EDGE = 0xFF2E2E2E, CHIP_TEXT = 0xFF9C9C9C, RING = 0xFF454545, Z_SEND = 0xFF959595;
    private static final int Z_POPUP = 0xFF262626, Z_POPUP_EDGE = 0xFF3A3A3A;

    private static final String CHATS = "对话";
    private static final String ARCHIVED = "已归档";
    private static final String SCRIPTS = "Java 脚本";
    private static final String TOOLS = "可用工具";
    private static final int CHILDREN_SHOWN = 5;
    private static final float CONTENT_X = 366, CONTENT_Y = 9, CONTENT_R = 1951, CONTENT_B = 994;
    private static final float Z_PANE_W = 470;
    private static final float PROJECTS_TOP = 312, PROJECTS_BOTTOM = 932;

    private static final String[][] CHIPS = {
            {"Java Script", "帮我在 Workspace/scripts 编写并检查一个新的 Java 脚本"},
            {"Error Fix", "帮我排查最近一次脚本或运行报错日志并给出修复建议"},
            {"Game Inspect", "检查当前游戏状态、玩家坐标与生命值，并列出已加载的 Java 脚本"},
            {"Packet Debug", "开启数据包日志抓取并分析最近的 Minecraft 协议收发包"},
    };
    private static final char[] CHIP_ICONS = {
            AgentIcons.ALARM_CLOCK_CHECK, AgentIcons.BUG, AgentIcons.PRESENTATION, AgentIcons.MOON
    };

    private static final Set<String> OPEN = new HashSet<>(Set.of(CHATS, SCRIPTS));
    private static final Set<String> SHOW_ALL = new HashSet<>();
    private static boolean filterLoadedOnly;

    private float sidebarScroll, sidebarTarget, sidebarMax;

    public ZCodeAgentScreen(AgentHub hub) {
        super(hub, 1568, 802);
        usagePopupX = p(24);
        usagePopupY = p(930) - 252;
    }

    /** Reference screenshot pixels (125%) -> logical pixels. */
    private static float p(float v) {
        return v * 0.8f;
    }

    @Override
    protected EffortStyle effortStyle() {
        return new EffortStyle(1.0f, AgentUiFont.Z_MEDIUM, AgentUiFont.Z_SMALL, AgentUiFont.SMALL,
                AgentUiFont.Z_ICON, AgentUiFont.Z_ICON_XS,
                Z_POPUP, Z_POPUP_EDGE, Z_TEXT, 0xFFA8A8A8, Z_MUTED, ROW_ACTIVE, 0xFF3C3C3C, 0xFFEDEDED);
    }

    // ---- frame --------------------------------------------------------------------------------

    @Override
    protected void drawWindow(DrawContext g) {
        AgentRender2D.shadow(g, 0, 0, W, H, 8, 56, 18, c(0x90000000));
        AgentRender2D.shadow(g, 0, 0, W, H, 8, 8, 2, c(0x60000000));
        AgentRender2D.roundedRect(g, 0, 0, W, H, 8, c(WINDOW));

        drawZSidebar(g);

        float cx0 = p(CONTENT_X), cy0 = p(CONTENT_Y);
        AgentRender2D.roundedRect(g, cx0, cy0, p(CONTENT_R) - cx0, p(CONTENT_B) - cy0, p(10), c(CONTENT));
        drawZMain(g);
        drawTopRight(g);

        AgentRender2D.roundedOutline(g, 0, 0, W, H, 8, 1, c(WINDOW_EDGE));
        drawAccountPopup(g);
        drawEffortPopup(g, effortStyle());
        drawUsagePopup(g);
    }

    // ---- sidebar ------------------------------------------------------------------------------

    private void drawZSidebar(DrawContext g) {
        // ZCode mark: black tile with white Z.
        AgentRender2D.roundedRect(g, p(24), p(25), p(26), p(26), p(5), c(0xFF050505));
        AgentRender2D.roundedOutline(g, p(24), p(25), p(26), p(26), p(5), 1, c(0xFF3C3E3E));
        AgentUiFont.Z_BOLD.drawCentered(g, "Z", p(37), p(38), c(0xFFFFFFFF));
        navArrow(g, AgentIcons.ARROW_LEFT, 75, !back.isEmpty(), this::goBack);
        navArrow(g, AgentIcons.ARROW_RIGHT, 115, !forward.isEmpty(), this::goForward);

        menuRow(g, 95, AgentIcons.MESSAGE_CIRCLE_PLUS, "New task", "Ctrl+N",
                view == View.CHAT && backend().messages().isEmpty(), this::newTask, null);
        menuRow(g, 140, AgentIcons.CALENDAR_CLOCK, "Backend · " + backend().type().modeName(),
                hub.activeBackendType() == AgentBackendType.CODEX ? "→ Harness" : "→ Codex",
                false, this::toggleBackend, () -> accountOpen = true);
        menuRow(g, 185, AgentIcons.BLOCKS, "Switch UI", "Codex / Harness", false,
                () -> switchFrontend(AgentFrontendType.CODEX),
                () -> switchFrontend(AgentFrontendType.HARNESS));
        AgentRender2D.rect(g, p(1), p(220), p(364), 1, c(DIVIDER));

        AgentUiFont.SMALL.drawMiddle(g, "Task list", p(24), p(251), c(Z_MUTED));
        smallIconButton(g, AgentIcons.SEARCH, 298, 251, () -> {
            input = "";
            updateCompletions();
            showToast("直接输入即可过滤任务/脚本/工具");
        });
        smallIconButton(g, AgentIcons.LIST_FILTER, 334, 251, () -> {
            filterLoadedOnly = !filterLoadedOnly;
            showToast(filterLoadedOnly ? "仅显示已加载的 Java 脚本" : "显示全部 Java 脚本");
        });
        AgentUiFont.SMALL.drawMiddle(g, "Workspace", p(24), p(293), c(Z_DIM));

        drawProjects(g);
        drawProfile(g);
    }

    private void navArrow(DrawContext g, char icon, float cx, boolean enabled, Runnable action) {
        float size = p(30), x = p(cx) - size / 2, y = p(38) - size / 2;
        float t = anim("zArrow" + icon, enabled && hover(x, y, size, size) ? 1 : 0, 18);
        AgentRender2D.roundedRect(g, x, y, size, size, p(6), c(AgentRender2D.fade(ROW_HOVER, t)));
        AgentUiFont.Z_ICON.icon(g, icon, p(cx), p(38), c(enabled ? AgentRender2D.mix(0xFFB0B0B0, Z_TEXT, t) : Z_ARROW));
        if (enabled) hit(x, y, size, size, action, null);
    }

    private void smallIconButton(DrawContext g, char icon, float cx, float cy, Runnable action) {
        float size = p(28), x = p(cx) - size / 2, y = p(cy) - size / 2;
        float t = anim("zSmall" + icon + cx, hover(x, y, size, size) ? 1 : 0, 18);
        AgentRender2D.roundedRect(g, x, y, size, size, p(6), c(AgentRender2D.fade(ROW_HOVER, t)));
        AgentUiFont.Z_ICON.icon(g, icon, p(cx), p(cy), c(AgentRender2D.mix(Z_MUTED, Z_TEXT, t)));
        hit(x, y, size, size, action, null);
    }

    private void menuRow(DrawContext g, float cy, char icon, String label, String trailing, boolean active,
                         Runnable left, Runnable right) {
        float x = p(12), w = p(342), h = p(38), y = p(cy) - h / 2;
        float t = anim("zMenu" + label, active ? 1 : hover(x, y, w, h) ? 0.7f : 0, 18);
        AgentRender2D.roundedRect(g, x, y, w, h, p(8), c(AgentRender2D.fade(active ? ROW_ACTIVE : ROW_HOVER, t)));
        AgentUiFont.Z_ICON.icon(g, icon, p(34), p(cy), c(Z_TEXT));
        AgentUiFont.SMALL.drawMiddle(g, label, p(54), p(cy), c(Z_TEXT));
        if (trailing != null) AgentUiFont.Z_SMALL.drawRight(g, trailing, p(336), p(cy), c(Z_DIM));
        hit(x, y, w, h, left, right);
    }

    private record Task(String label, String trailing, boolean bright, Runnable left, Runnable right, Object key) {
    }

    private record Project(String name, char icon, List<Task> tasks) {
    }

    private boolean isFilteringTree() {
        return !input.isBlank() && !input.startsWith(".") && view != View.CHAT;
    }

    private List<Project> projects() {
        String query = isFilteringTree() ? input.trim().toLowerCase(Locale.ROOT) : null;
        List<Project> out = new ArrayList<>();
        AgentBackend active = backend();

        // 1. Active sessions
        List<Task> chats = new ArrayList<>();
        for (AgentSessionInfo session : active.sessions()) {
            if (query != null && !session.title().toLowerCase(Locale.ROOT).contains(query)) continue;
            String id = session.id();
            chats.add(new Task(session.title(), session.running() ? "run" : age(session.updatedAt()),
                    id.equals(active.currentSessionId()) && view == View.CHAT,
                    () -> {
                        renamePendingSessionId = null;
                        active.openSession(id);
                        view = View.CHAT;
                        chatFollow = true;
                    },
                    () -> {
                        renamePendingSessionId = id;
                        input = "";
                        updateCompletions();
                        showToast("在下方输入新标题，回车确认");
                    }, "chat:" + id));
        }
        if (query == null || !chats.isEmpty()) out.add(new Project(CHATS, AgentIcons.MESSAGE_CIRCLE, chats));

        // 2. Archived sessions
        List<Task> archivedTasks = new ArrayList<>();
        for (AgentSessionInfo session : active.archivedSessions()) {
            if (query != null && !session.title().toLowerCase(Locale.ROOT).contains(query)) continue;
            String id = session.id();
            archivedTasks.add(new Task(session.title(), "restore", false, () -> {
                String res = active.unarchiveSession(id);
                showToast(res);
                if (res.startsWith("已恢复")) {
                    active.openSession(id);
                    view = View.CHAT;
                    chatFollow = true;
                }
            }, null, "arch:" + id));
        }
        if (!archivedTasks.isEmpty() || query == null) {
            out.add(new Project(ARCHIVED, AgentIcons.FOLDER, archivedTasks));
        }

        // 3. Java Scripts
        List<Task> scriptTasks = new ArrayList<>();
        for (ScriptEntry script : javaScripts()) {
            if (filterLoadedOnly && !script.loaded()) continue;
            if (query != null && !script.id().toLowerCase(Locale.ROOT).contains(query)) continue;
            String trailing = script.loaded() ? (script.changed() ? "mod" : "on") : null;
            scriptTasks.add(new Task(script.id(), trailing,
                    inspected != null && "SCRIPT".equals(inspected.kind()) && script.id().equals(inspected.title()),
                    () -> inspectScript(script),
                    () -> prefillPrompt("请检查并说明 Workspace/scripts/" + script.id() + " 脚本的逻辑。"),
                    "script:" + script.id()));
        }
        if (query == null || !scriptTasks.isEmpty()) out.add(new Project(SCRIPTS, AgentIcons.TERMINAL, scriptTasks));

        // 4. Available Agent Tools
        List<Task> toolTasks = new ArrayList<>();
        for (String tool : active.toolNames()) {
            if (query != null && !tool.toLowerCase(Locale.ROOT).contains(query)) continue;
            String cat = tool.startsWith("script_") ? "script"
                    : tool.startsWith("custom_") ? "custom" : "tool";
            toolTasks.add(new Task(tool, cat,
                    inspected != null && "TOOL".equals(inspected.kind()) && tool.equals(inspected.title()),
                    () -> inspectTool(tool, cat),
                    () -> prefillPrompt("请调用 " + tool + " 工具并汇报结果。"),
                    "tool:" + tool));
        }
        if (query == null || !toolTasks.isEmpty()) out.add(new Project(TOOLS, AgentIcons.SLIDERS, toolTasks));

        return out;
    }

    private static String age(long millis) {
        long minutes = Math.max(0, (System.currentTimeMillis() - millis) / 60_000);
        if (minutes < 1) return "now";
        if (minutes < 60) return minutes + "m";
        if (minutes < 60 * 24) return minutes / 60 + "h";
        return minutes / (60 * 24) + "d";
    }

    private void drawProjects(DrawContext g) {
        boolean searching = isFilteringTree();
        float top = p(PROJECTS_TOP), bottom = p(PROJECTS_BOTTOM);
        sidebarScroll = approach(sidebarScroll, sidebarTarget, 18);
        pushClip(g, 0, top, p(CONTENT_X), bottom - top);
        float y = p(331) - sidebarScroll;
        float start = y;
        for (Project project : projects()) {
            boolean isOpen = searching || OPEN.contains(project.name());
            boolean empty = project.tasks().isEmpty();
            char icon = isOpen && !empty ? AgentIcons.FOLDER_OPEN : project.icon();
            int color = empty ? Z_DIM : Z_MUTED;
            String name = project.name();
            sidebarItem(g, y, p(34), icon, color, p(54), name, color,
                    empty ? null : String.valueOf(project.tasks().size()), false, "proj:" + name, () -> {
                        if (!OPEN.remove(name)) OPEN.add(name);
                    }, null);
            y += p(40);
            if (!isOpen) continue;
            List<Task> tasks = project.tasks();
            boolean all = searching || SHOW_ALL.contains(name);
            int count = all ? tasks.size() : Math.min(CHILDREN_SHOWN, tasks.size());
            if (tasks.isEmpty() && CHATS.equals(name)) {
                AgentUiFont.SMALL.drawMiddle(g, "No tasks yet", p(53), y + p(5), c(Z_DIM));
                y += p(42.5f);
            }
            for (int i = 0; i < count; i++) {
                Task task = tasks.get(i);
                String label = AgentUiFont.SMALL.ellipsize(task.label(), p(235));
                sidebarItem(g, y + p(5), 0, (char) 0, 0, p(53), label, Z_TEXT, task.trailing(), task.bright(),
                        task.key(), task.left(), task.right());
                y += p(42.5f);
            }
            if (tasks.size() > CHILDREN_SHOWN && !searching) {
                String more = all ? "Show less" : "Show more (" + tasks.size() + ")";
                sidebarItem(g, y, 0, (char) 0, 0, p(54), more, Z_DIM, null, false, name + "#more", () -> {
                    if (!SHOW_ALL.remove(name)) SHOW_ALL.add(name);
                }, null);
                y += p(36);
            }
        }
        popClip(g);
        sidebarMax = Math.max(0, (y + sidebarScroll - start) - (bottom - top) + p(20));
        sidebarTarget = Math.max(0, Math.min(sidebarTarget, sidebarMax));
    }

    private void sidebarItem(DrawContext g, float cy, float iconX, char icon, int iconColor, float textX,
                             String label, int textColor, String trailing, boolean active, Object key,
                             Runnable left, Runnable right) {
        float x = p(12), w = p(342), h = p(38), y = cy - h / 2;
        float t = anim("zItem", key, active ? 1 : hover(x, y, w, h) ? 0.7f : 0, 18);
        AgentRender2D.roundedRect(g, x, y, w, h, p(8), c(AgentRender2D.fade(active ? ROW_ACTIVE : ROW_HOVER, t)));
        if (icon != 0) AgentUiFont.Z_ICON.icon(g, icon, iconX, cy, c(iconColor));
        AgentUiFont.SMALL.drawMiddle(g, label, textX, cy, c(textColor));
        if (trailing != null) AgentUiFont.Z_SMALL.drawRight(g, trailing, p(334), cy, c(Z_MUTED));
        hit(x, y, w, h, left, right);
    }

    private void drawProfile(DrawContext g) {
        String name = client != null && client.getSession() != null ? client.getSession().getUsername() : "Omix";
        String initials = name.length() >= 2 ? name.substring(0, 2).toUpperCase(Locale.ROOT) : "OM";
        float cx = p(40), cy = p(963), r = p(19);
        AgentRender2D.circle(g, cx, cy, r, c(0xFFFDE3ED));
        AgentRender2D.circleOutline(g, cx, cy, r, 1, c(0x40FFFFFF));
        AgentUiFont.Z_SMALL.drawCentered(g, initials, cx, cy, c(0xFF7C4756));
        AgentUiFont.Z_BOLD.drawMiddle(g, AgentUiFont.Z_BOLD.ellipsize(name, p(175)), p(71), cy, c(Z_TEXT));
        hit(p(18), p(940), p(200), p(46), () -> accountOpen = !accountOpen, null);
        smallIconButton(g, AgentIcons.TABLET, 276, 963, () -> {
            usageOpen = !usageOpen;
            if (usageOpen) refreshUsage();
        });
        smallIconButton(g, AgentIcons.SETTINGS, 324, 963, () -> accountOpen = !accountOpen);
    }

    // ---- top-right controls -------------------------------------------------------------------

    private void drawTopRight(DrawContext g) {
        topIcon(g, AgentIcons.CIRCLE_HELP, 1737, () -> runCommand(".ai help"));
        topIcon(g, AgentIcons.SQUARE_TERMINAL, 1774, () -> {
            input = ".";
            typedAt = System.currentTimeMillis();
            updateCompletions();
        });
        topIcon(g, AgentIcons.PANEL_RIGHT, 1812, () -> {
            if (inspected != null) inspected = null;
            else inspectBackend(backend());
        });
        topIcon(g, AgentIcons.MINUS, 1849, this::close);
        topIcon(g, AgentIcons.SQUARE, 1887, () -> switchFrontend(AgentFrontendType.HARNESS));
        float x = p(1924) - p(18), y = p(38) - p(18), size = p(36);
        float t = anim("zClose", hover(x, y, size, size) ? 1 : 0, 20);
        AgentRender2D.roundedRect(g, x, y, size, size, p(6), c(AgentRender2D.fade(CodexTheme.CLOSE_HOVER, t)));
        AgentUiFont.Z_ICON.icon(g, AgentIcons.X, p(1924), p(38), c(AgentRender2D.mix(Z_TEXT, 0xFFFFFFFF, t)));
        hit(x, y, size, size, this::close, null);
    }

    private void topIcon(DrawContext g, char icon, float cx, Runnable action) {
        float size = p(34), x = p(cx) - size / 2, y = p(38) - size / 2;
        float t = anim("zTop" + icon, hover(x, y, size, size) ? 1 : 0, 18);
        AgentRender2D.roundedRect(g, x, y, size, size, p(6), c(AgentRender2D.fade(ROW_HOVER, t)));
        AgentUiFont.Z_ICON.icon(g, icon, p(cx), p(38), c(Z_TEXT));
        hit(x, y, size, size, action, null);
    }

    // ---- main area ----------------------------------------------------------------------------

    private void drawZMain(DrawContext g) {
        float pane = ease(anim("zPane", inspected != null ? 1 : 0, 13));
        float right = p(CONTENT_R) - p(Z_PANE_W) * pane;
        float cx = (p(CONTENT_X) + right) / 2;
        float composerW = Math.min(p(840), right - p(CONTENT_X) - p(60));
        float composerX = cx - composerW / 2;
        boolean chat = view == View.CHAT;
        float chatT = ease(anim("zChat", chat ? 1 : 0, 12));

        if (chatT < 0.99f) {
            float fade = 1 - chatT;
            drawMark(g, cx, fade);
            AgentUiFont.Z_HERO.drawCentered(g, greeting(), cx, p(381), c(AgentRender2D.fade(Z_TEXT, fade)));
        }
        float composerY = p(459) + (p(CONTENT_B - 30 - 182) - p(459)) * chatT;
        if (chatT > 0.01f) {
            pushClip(g, p(CONTENT_X), p(60), right - p(CONTENT_X), composerY - p(70));
            drawChat(g, composerX, composerW, p(80), composerY - p(16));
            popClip(g);
        }
        drawZComposer(g, composerX, composerY, composerW);
        if (chatT < 0.99f) drawChips(g, cx, composerY + p(212), 1 - chatT);
        if (pane > 0.002f) drawZPane(g, right, pane);
        drawToast(g, cx);
    }

    private static String greeting() {
        int hour = LocalTime.now().getHour();
        String part = hour < 5 ? "evening" : hour < 12 ? "morning" : hour < 18 ? "afternoon" : "evening";
        return "Good " + part + "! Leave the rest to me.";
    }

    /** Exact geometric faint Z watermark behind the greeting. */
    private void drawMark(DrawContext g, float cx, float fade) {
        float dx = cx - p(1158.5f);
        int top = AgentRender2D.fade(0xFF1D1D1D, fade), edge = AgentRender2D.fade(0xFF262626, fade);
        int clear = AgentRender2D.withAlpha(CONTENT, 0);
        float[] bar = {1005, 154, 1168, 154, 1158, 172, 1140, 189, 1118, 200, 1090, 206, 964, 206};
        fillConvex(g, bar, dx, 154, 206, top, AgentRender2D.mix(top, CONTENT, 0.25f));
        outline(g, bar, dx, edge);
        float[] stroke = {1210, 154, 1377, 154, 1235, 345, 1068, 345};
        float[] ys = {154, 200, 250, 300, 345};
        for (int i = 0; i < ys.length - 1; i++) {
            float y0 = ys[i], y1 = ys[i + 1];
            float l0 = 1210 - (y0 - 154) * 0.743f, r0 = 1377 - (y0 - 154) * 0.743f;
            float l1 = 1210 - (y1 - 154) * 0.743f, r1 = 1377 - (y1 - 154) * 0.743f;
            float f0 = (y0 - 154) / 191f, f1 = (y1 - 154) / 191f;
            int c0 = c(AgentRender2D.mix(top, CONTENT, f0)), c1 = c(AgentRender2D.mix(top, CONTENT, f1));
            AgentRender2D.quad(g, p(l0) + dx, p(y0), p(r0) + dx, p(y0), p(r1) + dx, p(y1), p(l1) + dx, p(y1), c0, c0, c1, c1);
            int e0 = c(AgentRender2D.mix(edge, clear, f0));
            AgentRender2D.line(g, p(l0) + dx, p(y0), p(l1) + dx, p(y1), 1, e0);
            AgentRender2D.line(g, p(r0) + dx, p(y0), p(r1) + dx, p(y1), 1, e0);
        }
        AgentRender2D.line(g, p(stroke[0]) + dx, p(154), p(stroke[2]) + dx, p(154), 1, c(edge));
    }

    private void fillConvex(DrawContext g, float[] pts, float dx, float y0, float y1, int top, int bottom) {
        int n = pts.length / 2;
        for (int i = 1; i < n - 1; i++) {
            int a = c(AgentRender2D.mix(top, bottom, (pts[1] - y0) / (y1 - y0)));
            int b = c(AgentRender2D.mix(top, bottom, (pts[i * 2 + 1] - y0) / (y1 - y0)));
            int d = c(AgentRender2D.mix(top, bottom, (pts[i * 2 + 3] - y0) / (y1 - y0)));
            AgentRender2D.quad(g, p(pts[0]) + dx, p(pts[1]), p(pts[i * 2]) + dx, p(pts[i * 2 + 1]),
                    p(pts[i * 2 + 2]) + dx, p(pts[i * 2 + 3]), p(pts[i * 2 + 2]) + dx, p(pts[i * 2 + 3]), a, b, d, d);
        }
    }

    private void outline(DrawContext g, float[] pts, float dx, int color) {
        int n = pts.length / 2;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            AgentRender2D.line(g, p(pts[i * 2]) + dx, p(pts[i * 2 + 1]), p(pts[j * 2]) + dx, p(pts[j * 2 + 1]), 1, c(color));
        }
    }

    // ---- composer -----------------------------------------------------------------------------

    private void drawZComposer(DrawContext g, float x, float y, float w) {
        float r = p(18), boxY = y + p(50), boxH = p(132);
        AgentRender2D.roundedRect(g, x, y, w, p(182), r, c(COMPOSER_TOP));

        // Top band: Backend switcher chip + quick "." command button
        float chipY = y + p(25);
        String backendLabel = backend().type().displayName();
        float chipX = x + p(33);
        float chipW = p(24) + AgentUiFont.SMALL.width(backendLabel) + p(26);
        float ct = anim("zBackendChip", hover(chipX - p(10), chipY - p(14), chipW, p(28)) ? 1 : 0, 18);
        AgentRender2D.roundedRect(g, chipX - p(10), chipY - p(14), chipW, p(28), p(6), c(AgentRender2D.fade(ROW_HOVER, ct)));
        AgentUiFont.Z_ICON.icon(g, AgentIcons.FOLDER, chipX, chipY, c(0xFF8C8C8C));
        AgentUiFont.SMALL.drawMiddle(g, backendLabel, chipX + p(16), chipY, c(Z_TEXT));
        float chevronX = chipX + p(16) + AgentUiFont.SMALL.width(backendLabel) + p(12);
        AgentUiFont.Z_ICON_XS.icon(g, AgentIcons.CHEVRON_DOWN, chevronX, chipY, c(0xFF8C8C8C));
        hit(chipX - p(10), chipY - p(14), chipW, p(28), this::toggleBackend, () -> accountOpen = true);
        smallIconButton(g, AgentIcons.PLUS, (chevronX + p(34)) / 0.8f, chipY / 0.8f, () -> {
            input = ".";
            typedAt = System.currentTimeMillis();
            updateCompletions();
        });

        float typing = anim("typing", System.currentTimeMillis() - typedAt < 600 ? 1 : 0, 10);
        AgentRender2D.roundedRect(g, x, boxY, w, boxH, r, c(COMPOSER_BOX));
        AgentRender2D.roundedOutline(g, x, boxY, w, boxH, r, 1, c(AgentRender2D.mix(COMPOSER_EDGE, 0xFF5E5E5E, typing)));

        // Input line.
        float textX = x + p(16), textY = boxY + p(28);
        float placeholder = anim("placeholder", input.isEmpty() ? 1 : 0, 20);
        if (placeholder > 0.01f) {
            String hint = renamePendingSessionId != null
                    ? "Type a new title for this task, Enter to save"
                    : backend().state() == AgentBackendState.UNCONFIGURED
                    ? "Open Backend & Account from the bottom-left avatar to connect " + backend().type().modeName()
                    : "Ask " + backend().type().displayName() + " anything, or type . for commands";
            AgentUiFont.SMALL.drawMiddle(g, hint, textX + (1 - placeholder) * 6, textY,
                    c(AgentRender2D.fade(Z_DIM, placeholder)));
        }
        String shown = fitLine(input, "", w - p(40), AgentUiFont.SMALL);
        AgentUiFont.SMALL.drawMiddle(g, shown, textX, textY, c(Z_TEXT));
        float afterInput = textX + AgentUiFont.SMALL.width(shown);
        if (!accountFieldFocused) {
            double phase = (System.currentTimeMillis() - Math.max(openedAt, typedAt)) / 1060.0 * Math.PI * 2;
            float blink = System.currentTimeMillis() - typedAt < 500 ? 1 : (float) (0.5 + 0.5 * Math.cos(phase));
            AgentRender2D.rect(g, afterInput + 1, textY - 8, 1.5f, 17, c(AgentRender2D.fade(Z_TEXT, blink)));
        }

        // Bottom row: add, orange status badge, usage ring, model/effort slider trigger, send/stop.
        float rowY = boxY + p(98);
        smallIconButton(g, AgentIcons.PLUS, (x + p(34)) / 0.8f, rowY / 0.8f, () -> {
            input = ".";
            typedAt = System.currentTimeMillis();
            updateCompletions();
        });
        String badge = backend().type().modeName() + " · " + backend().toolNames().size() + " tools";
        float badgeX = x + p(68), badgeW = p(22) + AgentUiFont.SMALL.width(badge) + p(24);
        float bt = anim("zBadge", hover(badgeX - p(8), rowY - p(15), badgeW, p(30)) ? 1 : 0, 18);
        AgentRender2D.roundedRect(g, badgeX - p(8), rowY - p(15), badgeW, p(30), p(6),
                c(AgentRender2D.fade(0x1FFF8A30, bt)));
        AgentUiFont.Z_ICON.icon(g, AgentIcons.SHIELD_ALERT, badgeX + p(9), rowY, c(Z_ORANGE));
        AgentUiFont.SMALL.drawMiddle(g, badge, badgeX + p(24), rowY, c(Z_ORANGE));
        AgentUiFont.Z_ICON_XS.icon(g, AgentIcons.CHEVRON_DOWN, badgeX + p(24) + AgentUiFont.SMALL.width(badge) + p(12),
                rowY, c(Z_ORANGE));
        hit(badgeX - p(8), rowY - p(15), badgeW, p(30), () -> inspectBackend(backend()), this::toggleBackend);

        float sendX = x + w - p(34), sendR = p(15.5f);
        drawEffortTrigger(g, sendX - p(30), rowY, AgentUiFont.Z_MEDIUM, AgentUiFont.Z_ICON_XS, p(8), p(34), p(8),
                Z_TEXT, Z_MUTED, ROW_ACTIVE);
        effortAnchorRight = x + w;
        effortAnchorBottom = rowY - p(24);
        drawUsageRing(g, effortTriggerX - p(26), rowY);

        boolean busy = backend().isThinkingCurrent();
        float hov = anim("send", hover(sendX - sendR, rowY - sendR, sendR * 2, sendR * 2) ? 1 : 0, 20);
        float ready = anim("zSendReady", input.isBlank() ? 0 : 1, 16);
        float busyT = anim("sendBusy", busy ? 1 : 0, 16);
        int fill = AgentRender2D.mix(AgentRender2D.mix(Z_SEND, 0xFFE6E6E6, ready), CodexTheme.CLOSE_HOVER, busyT);
        AgentRender2D.circle(g, sendX, rowY, sendR + hov * 0.8f, c(fill));
        if (busyT > 0.5f) AgentUiFont.Z_ICON.icon(g, AgentIcons.SQUARE, sendX, rowY, c(0xFFFFFFFF));
        else AgentUiFont.Z_ICON.icon(g, AgentIcons.ARROW_UP, sendX, rowY, c(0xFF2B2B2B));
        hit(sendX - sendR, rowY - sendR, sendR * 2, sendR * 2, busy ? () -> backend().cancel() : this::submit, null);

        drawCompletions(g, x + p(17), y - p(8), w - p(34));
    }

    private void drawUsageRing(DrawContext g, float cx, float cy) {
        float r = p(9);
        AgentRender2D.circleOutline(g, cx, cy, r, p(2), c(RING));
        AgentUsage usage = backend().usage();
        if (usage != null && usage.primaryUsedPercent() > 0) {
            int steps = Math.max(1, Math.round(usage.primaryUsedPercent() * 0.6f));
            for (int i = 0; i <= steps; i++) {
                double a = -Math.PI / 2 + Math.PI * 2 * usage.primaryUsedPercent() / 100.0 * i / steps;
                AgentRender2D.circle(g, cx + (float) Math.cos(a) * (r - p(1)),
                        cy + (float) Math.sin(a) * (r - p(1)), p(1.1f), c(Z_MUTED));
            }
        }
        float t = anim("zRing", hover(cx - r - 4, cy - r - 4, r * 2 + 8, r * 2 + 8) ? 1 : 0, 18);
        if (t > 0.01f) AgentRender2D.circleOutline(g, cx, cy, r + p(4), 1, c(AgentRender2D.fade(ROW_ACTIVE, t)));
        hit(cx - r - 4, cy - r - 4, r * 2 + 8, r * 2 + 8, () -> {
            usageOpen = !usageOpen;
            if (usageOpen) refreshUsage();
        }, null);
    }

    private void drawChips(DrawContext g, float cx, float y, float fade) {
        float gap = p(20), h = p(40);
        float[] widths = new float[CHIPS.length];
        float total = -gap;
        for (int i = 0; i < CHIPS.length; i++) {
            widths[i] = p(43) + AgentUiFont.SMALL.width(CHIPS[i][0]) + p(17);
            total += widths[i] + gap;
        }
        float x = cx - total / 2;
        for (int i = 0; i < CHIPS.length; i++) {
            float w = widths[i];
            float t = anim("zChip" + i, hover(x, y, w, h) ? 1 : 0, 18);
            AgentRender2D.roundedRect(g, x, y, w, h, p(7),
                    c(AgentRender2D.fade(AgentRender2D.mix(CONTENT, 0xFF1F1F1F, t), fade)));
            AgentRender2D.roundedOutline(g, x, y, w, h, p(7), 1,
                    c(AgentRender2D.fade(AgentRender2D.mix(CHIP_EDGE, 0xFF3D3D3D, t), fade)));
            int color = AgentRender2D.mix(CHIP_TEXT, Z_TEXT, t);
            AgentUiFont.Z_ICON.icon(g, CHIP_ICONS[i], x + p(26), y + h / 2, c(AgentRender2D.fade(color, fade)));
            AgentUiFont.SMALL.drawMiddle(g, CHIPS[i][0], x + p(43), y + h / 2, c(AgentRender2D.fade(color, fade)));
            final String prompt = CHIPS[i][1];
            if (fade > 0.5f) {
                hit(x, y, w, h, () -> {
                    input = prompt;
                    typedAt = System.currentTimeMillis();
                    updateCompletions();
                }, null);
            }
            x += w + gap;
        }
    }

    // ---- ZCode dark inspector pane ------------------------------------------------------------

    private void drawZPane(DrawContext g, float x, float open) {
        if (inspected != null) paneCache = inspected;
        InspectItem item = paneCache;
        if (item == null) return;
        float top = p(66), bottom = p(CONTENT_B), w = p(CONTENT_R) - x;
        pushClip(g, x, top, w, bottom - top);
        AgentRender2D.shadow(g, x, top, w, bottom - top, 0, 40, 0, c(AgentRender2D.fade(0x70000000, open)));
        AgentRender2D.roundedRect(g, x, top, w + p(20), bottom - top, p(10), c(0xFF1B1B1B));
        AgentRender2D.rect(g, x, top, 1, bottom - top, c(CHIP_EDGE));

        drawInspectorBody(g, item, x + p(24), top + p(20), p(Z_PANE_W) - p(48), bottom - p(16),
                open, 0xFF222222, CHIP_EDGE, ROW_ACTIVE, Z_TEXT, 0xFFB8B8B8, Z_MUTED);
        popClip(g);
    }

    // ---- actions & input ----------------------------------------------------------------------

    private void newTask() {
        startNewChat();
        OPEN.add(CHATS);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        float dx = toDesignX(x);
        if (dx < p(CONTENT_X) && !accountOpen) {
            sidebarTarget = Math.max(0, Math.min(sidebarMax, sidebarTarget - (float) scrollY * 40));
            return true;
        }
        if (inspected != null && dx >= p(CONTENT_R) - p(Z_PANE_W)) {
            inspectorTarget = Math.max(0, Math.min(inspectorMax, inspectorTarget - (float) scrollY * 42));
            return true;
        }
        return super.mouseScrolled(x, y, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyInput event) {
        boolean ctrl = (event.modifiers() & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0;
        if (ctrl && event.key() == GLFW.GLFW_KEY_N && !accountFieldFocused) {
            newTask();
            return true;
        }
        if (event.key() == GLFW.GLFW_KEY_ESCAPE && !accountFieldFocused
                && !modelOpen && !usageOpen && !accountOpen && input.isEmpty() && inspected == null
                && view == View.CHAT) {
            view = View.HOME;
            return true;
        }
        return super.keyPressed(event);
    }
}
