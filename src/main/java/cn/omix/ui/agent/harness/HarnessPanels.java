package cn.omix.ui.agent.harness;

import cn.omix.Client;
import cn.omix.ui.agent.CodexApiSettingsScreen;
import cn.omix.ui.agent.HarnessAgentScreen;
import cn.omix.ui.agent.HarnessAgentScreen.MainPage;
import cn.omix.ui.agent.HarnessAgentScreen.RightTab;
import cn.omix.ui.agent.harness.HarnessMarkdown.TurnGroup;
import cn.omix.ui.agent.harness.HarnessPrefs.AccessMode;
import cn.omix.ui.agent.harness.HarnessPrefs.Appearance;
import cn.omix.ui.agent.harness.HarnessPrefs.AutomationTask;
import cn.omix.ui.agent.harness.HarnessPrefs.PresetMode;
import cn.omix.ui.agent.harness.HarnessWorkspaceModel.AutomationTemplate;
import cn.omix.ui.agent.harness.HarnessWorkspaceModel.FileNode;
import cn.omix.ui.agent.harness.HarnessWorkspaceModel.ScriptInfo;
import cn.omix.ui.agent.render.AgentIcons;
import cn.omix.util.ai.HarnessRuntime;
import cn.omix.util.ai.agent.AgentBackendType;
import cn.omix.util.ai.agent.AgentMessage;
import cn.omix.util.llm.GameLlmService;
import cn.omix.util.llm.LlmBuiltinProviders;
import cn.omix.util.llm.LlmConfigManager;
import cn.omix.util.llm.LlmCredentialStore;
import cn.omix.util.llm.LlmProtocol;
import cn.omix.util.llm.LlmProviderConfig;
import im.webui.WebUiRuntime;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full NanoVG implementation of secondary DeepSeek Harness views & dialogs:
 * <ul>
 *     <li>Trajectory ({@code 轨迹}) swimlane timeline & turn breakdown</li>
 *     <li>Plugins ({@code 插件}) management & experimental switches</li>
 *     <li>Automations ({@code 自动化任务}) status filters, empty state artwork & recommended templates</li>
 *     <li>Right DockKit Sidebar ({@code 开始} / {@code 文件} / {@code 脚本} / {@code 工具} / {@code 预览})</li>
 *     <li>Settings Modal ({@code 设置}: {@code 通用设置}, {@code 模型}, {@code 插件管理}, {@code Agent 预设}, {@code 后端与连接})</li>
 * </ul>
 */
public final class HarnessPanels {
    private HarnessPanels() {
    }

    // ===========================================================================================
    // 1. TRAJECTORY ("轨迹") SWIMLANE VIEW (Exact match to Screenshot 04c)
    // ===========================================================================================

    public static void drawTrajectoryView(HarnessAgentScreen s, float x, float y, float w, float h,
                                          List<TurnGroup> turns) {
        HarnessTheme t = s.theme();

        // Top Filter & Stats Strip
        float barH = 40f;
        HarnessNvg.rect(x, y, w, barH, t.bgBase);
        HarnessNvg.rect(x, y + barH - 1f, w, 1f, t.borderL2);

        int totalSecs = 0;
        int totalCalls = 0;
        for (TurnGroup tg : turns) {
            totalSecs += Math.max(1, tg.durationSeconds());
            for (AgentMessage st : tg.workSteps()) {
                if (st.role() == AgentMessage.Role.CALL) totalCalls++;
            }
        }

        float sx = x + 22f;
        sx = drawStatLabel(t, sx, y + 20f, AgentIcons.HISTORY, "时长 " + totalSecs + "s");
        sx = drawStatLabel(t, sx + 16f, y + 20f, AgentIcons.MESSAGE_CIRCLE, "轮次 " + turns.size());
        drawStatLabel(t, sx + 16f, y + 20f, AgentIcons.TERMINAL, "调用 " + totalCalls);

        // Search input on right of stats bar
        float searchW = Math.min(220f, w * 0.28f);
        float searchX = x + w - searchW - 20f;
        drawInlineSearchBox(s, searchX, y + 7f, searchW, 26f, "搜索");

        // Swimlane Plot Header ("输入 / 模型 / 工具")
        float laneH = 62f;
        float laneY = y + barH;
        HarnessNvg.rect(x, laneY, w, laneH, t.dark ? 0xFF18181B : 0xFFFAFAFC);
        HarnessNvg.rect(x, laneY + laneH - 1f, w, 1f, t.borderL2);

        HarnessNvg.textRight(HarnessNvg.regular(), "输入", x + 46f, laneY + 14f, 11f, t.textCaption);
        HarnessNvg.textRight(HarnessNvg.regular(), "模型", x + 46f, laneY + 31f, 11f, t.textCaption);
        HarnessNvg.textRight(HarnessNvg.regular(), "工具", x + 46f, laneY + 48f, 11f, t.textCaption);

        // Build chronological segments across all turns for swimlane bars
        List<int[]> segs = new ArrayList<>(); // [lane(0=in,1=model,2=tool), weight]
        for (TurnGroup tg : turns) {
            if (tg.userMessage() != null) segs.add(new int[]{0, 2});
            for (AgentMessage step : tg.workSteps()) {
                if (step.role() == AgentMessage.Role.THINKING) segs.add(new int[]{1, 3});
                else if (step.role() == AgentMessage.Role.CALL) {
                    segs.add(new int[]{2, 2});
                    segs.add(new int[]{1, 2});
                }
            }
            if (!tg.assistantMessages().isEmpty()) segs.add(new int[]{1, 3});
        }
        int totalWeight = 0;
        for (int[] seg : segs) totalWeight += seg[1];

        if (totalWeight > 0) {
            float barAreaX = x + 58f;
            float barAreaW = Math.max(80f, w - 78f);
            float cur = barAreaX;
            for (int[] seg : segs) {
                float sw = (barAreaW * seg[1]) / totalWeight;
                float ly = laneY + 10f + seg[0] * 17f;
                int col = seg[0] == 0 ? t.laneInput : seg[0] == 1 ? t.laneModel : t.laneTool;
                HarnessNvg.roundedRect(cur, ly, Math.max(4f, sw - 1.5f), 8f, 2f, col);
                cur += sw;
            }
        }

        // Scrollable Turn-by-Turn Event Rows
        float listTop = laneY + laneH;
        float listH = Math.max(40f, h - barH - laneH);
        s.pushClip(x, listTop, w, listH);

        float cy = listTop + 12f - s.pageScroll;
        float startY = cy;
        String q = s.secondarySearchQuery.trim().toLowerCase(Locale.ROOT);

        for (TurnGroup tg : turns) {
            float turnStartY = cy;
            HarnessNvg.text(HarnessNvg.medium(), "第 " + tg.turnNumber() + " 轮", x + 16f, cy + 14f, 11.5f, t.textCaption);

            if (tg.userMessage() != null) {
                String txt = tg.userMessage().text().replace('\n', ' ');
                if (q.isEmpty() || txt.toLowerCase(Locale.ROOT).contains(q)) {
                    cy = drawTrajectoryRow(s, x + 64f, cy, w - 84f, "用户", t.badgeUserBg, t.badgeUserText, txt, null, null);
                }
            }
            for (AgentMessage step : tg.workSteps()) {
                if (step.role() == AgentMessage.Role.THINKING) {
                    String txt = step.text().replace('\n', ' ');
                    if (q.isEmpty() || txt.toLowerCase(Locale.ROOT).contains(q)) {
                        cy = drawTrajectoryRow(s, x + 64f, cy, w - 84f, "助手", t.badgeAssistantBg, t.badgeAssistantText, txt, null, null);
                    }
                } else if (step.role() == AgentMessage.Role.CALL) {
                    String left = (step.callName() == null ? "tool" : step.callName()) + " "
                            + (step.callArgs() == null ? "{}" : step.callArgs().replace('\n', ' '));
                    String right = step.callResult() == null ? "…" : step.callResult().replace('\n', ' ');
                    if (q.isEmpty() || left.toLowerCase(Locale.ROOT).contains(q) || right.toLowerCase(Locale.ROOT).contains(q)) {
                        cy = drawTrajectoryRow(s, x + 64f, cy, w - 84f, "工具", t.badgeToolBg, t.badgeToolText, left, right, () -> {
                            s.workspaceModel.openCustomPreview(
                                    step.callName() != null ? step.callName() : "Tool Call",
                                    "轨迹节点详情",
                                    "json",
                                    "// Tool: " + step.callName() + "\n// Arguments:\n" + step.callArgs()
                                            + "\n\n// Result:\n" + step.callResult()
                            );
                            s.rightPanelOpen = true;
                            s.rightTab = RightTab.PREVIEW;
                        });
                    }
                }
            }
            for (AgentMessage rep : tg.assistantMessages()) {
                String txt = rep.text().replace('\n', ' ');
                if (q.isEmpty() || txt.toLowerCase(Locale.ROOT).contains(q)) {
                    cy = drawTrajectoryRow(s, x + 64f, cy, w - 84f, "助手", t.badgeAssistantBg, t.badgeAssistantText, txt, null, null);
                }
            }

            if (cy > turnStartY) {
                HarnessNvg.rect(x + 54f, turnStartY + 6f, 1f, Math.max(8f, cy - turnStartY - 12f), t.borderL2);
                HarnessNvg.circle(x + 54.5f, turnStartY + 14f, 2.5f, t.textCaption);
                HarnessNvg.rect(x, cy + 4f, w, 1f, t.borderL1);
                cy += 12f;
            }
        }

        s.pageMaxScroll = Math.max(0f, (cy - startY) + 20f - listH);
        s.popClip();
    }

    private static float drawStatLabel(HarnessTheme t, float x, float cy, char icon, String text) {
        HarnessNvg.drawIcon(icon, x + 6f, cy, 12.5f, t.textTertiary);
        HarnessNvg.text(HarnessNvg.regular(), text, x + 18f, cy, 12.5f, t.textTertiary);
        return x + 18f + HarnessNvg.textWidth(HarnessNvg.regular(), text, 12.5f);
    }

    private static float drawTrajectoryRow(HarnessAgentScreen s, float x, float y, float w,
                                           String badge, int badgeBg, int badgeFg,
                                           String primary, String resultTail, Runnable onClick) {
        HarnessTheme t = s.theme();
        float h = 30f;
        boolean hov = onClick != null && s.hover(x - 4f, y, w + 8f, h);
        if (hov) {
            HarnessNvg.roundedRect(x - 4f, y, w + 8f, h, 8f, t.sidebarHover);
        }
        HarnessNvg.roundedRect(x, y + 5f, 34f, 20f, 5f, badgeBg);
        HarnessNvg.textCentered(HarnessNvg.medium(), badge, x + 17f, y + 15f, 11f, badgeFg);

        if (resultTail != null) {
            float leftMax = Math.min(w * 0.42f, 280f);
            String leftFit = HarnessNvg.ellipsize(HarnessNvg.regular(), primary, 12.5f, leftMax);
            HarnessNvg.text(HarnessNvg.regular(), leftFit, x + 44f, y + 15f, 12.5f, t.textPrimary);
            String rightFit = "→ " + HarnessNvg.ellipsize(HarnessNvg.regular(), resultTail, 12f, w - 58f - leftMax);
            HarnessNvg.text(HarnessNvg.regular(), rightFit, x + 52f + leftMax, y + 15f, 12f, t.textTertiary);
        } else {
            String fit = HarnessNvg.ellipsize(HarnessNvg.regular(), primary, 12.5f, w - 52f);
            HarnessNvg.text(HarnessNvg.regular(), fit, x + 44f, y + 15f, 12.5f, t.textSecondary);
        }
        if (onClick != null) {
            s.hit(x - 4f, y, w + 8f, h, onClick, null);
        }
        return y + h + 2f;
    }

    // ===========================================================================================
    // 2. PLUGINS ("插件") PAGE (Matching Screenshot 08)
    // ===========================================================================================

    public static void drawPluginsPage(HarnessAgentScreen s, float x, float y, float w, float h) {
        HarnessTheme t = s.theme();
        float pad = Math.max(28f, (w - Math.min(w - 56f, 820f)) * 0.5f);
        float cw = w - pad * 2f;
        float cx = x + pad;

        // Top Header
        HarnessNvg.text(HarnessNvg.bold(), "插件", cx, y + 48f, 22f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(), "安装、启用和配置 DeepSeek Harness 与 Omix 客户端桥接插件",
                cx, y + 76f, 13f, t.textTertiary);

        // Action buttons (below top-right switcher bar)
        drawActionPill(s, cx + cw - 198f, y + 44f, 88f, 30f, AgentIcons.ROTATE_CCW, "刷新工具", false, () -> {
            s.backend().refresh();
            s.workspaceModel.invalidateTree();
            s.showToast("已同步插件与工具目录 (" + s.backend().toolNames().size() + " 项)");
        });
        drawActionPill(s, cx + cw - 102f, y + 44f, 102f, 30f, AgentIcons.SLIDERS, "配置模型", true,
                () -> s.openSettings(1));

        float listTop = y + 102f;
        float listH = h - 102f;
        s.pushClip(x, listTop, w, listH);

        float cy = listTop + 6f - s.pageScroll;
        float startY = cy;

        HarnessNvg.text(HarnessNvg.bold(), "内置插件配置", cx, cy + 12f, 13.5f, t.textSecondary);
        cy += 30f;

        cy = drawPluginCard(s, cx, cy, cw, AgentIcons.SWORDS, "Omix 游戏桥接工具 (omix-game-tools)",
                "提供实时玩家坐标、容器/背包操作、聊天捕获与 Minecraft 协议收发包抓包工具。",
                "已启用 · " + s.backend().toolNames().size() + " 工具", true, () -> {
                    s.rightPanelOpen = true;
                    s.rightTab = RightTab.TOOLS;
                });

        cy = drawPluginCard(s, cx, cy, cw, AgentIcons.TERMINAL, "Java 脚本工作室 (Script Studio)",
                "支持 Agent 在线编写、编译与热加载 Workspace/scripts 下的 Java 21 脚本及 custom_ 动态工具。",
                "已加载 " + s.workspaceModel.scripts().size() + " 脚本", true, () -> {
                    s.rightPanelOpen = true;
                    s.rightTab = RightTab.SCRIPTS;
                });

        cy = drawPluginCard(s, cx, cy, cw, AgentIcons.FOLDER_OPEN, "工作区文件系统 (omix-workspace)",
                "绑定游戏目录下的 Workspace 工作区，支持文件树浏览、代码检视与上下文快速引用。",
                "Workspace 就绪", true, () -> {
                    s.rightPanelOpen = true;
                    s.rightTab = RightTab.FILES;
                });

        cy = drawPluginCard(s, cx, cy, cw, AgentIcons.GLOBE, "多前后端路由桥 (omix-agent-router)",
                "解耦 Harness / Codex / ZCode 三套原生界面与 DeepSeek Harness / Codex 双后端。",
                "当前后端: " + s.hub.activeBackendType().modeName(), true, () -> s.openSettings(4));

        cy += 14f;
        HarnessNvg.text(HarnessNvg.bold(), "扩展与实验性能力", cx, cy + 12f, 13.5f, t.textSecondary);
        cy += 30f;

        cy = drawPluginToggleCard(s, cx, cy, cw, AgentIcons.USER, "子智能体与团队协作",
                "允许模型将复杂游戏脚本与调试任务拆分为并行子任务协同推进。",
                s.prefs.teamCollab(), () -> s.prefs.setTeamCollab(!s.prefs.teamCollab()));

        cy = drawPluginToggleCard(s, cx, cy, cw, AgentIcons.SHIELD_ALERT, "自动授权工作区内修改",
                "默认以「工作区内修改」权限运行会话，免去 Workspace 脚本读写确认。",
                s.prefs.accessMode() == AccessMode.WORKSPACE_EDIT, () -> s.prefs.setAccessMode(
                        s.prefs.accessMode() == AccessMode.WORKSPACE_EDIT ? AccessMode.READ_ONLY : AccessMode.WORKSPACE_EDIT));

        cy = drawPluginToggleCard(s, cx, cy, cw, AgentIcons.EYE, "详细工具调用展示",
                "展开工作步骤时默认显示每个工具调用的完整输入参数与返回 JSON。",
                s.prefs.detailedSteps(), () -> s.prefs.setDetailedSteps(!s.prefs.detailedSteps()));

        s.pageMaxScroll = Math.max(0f, (cy - startY) + 28f - listH);
        s.popClip();
    }

    private static float drawPluginCard(HarnessAgentScreen s, float x, float y, float w,
                                        char icon, String title, String desc, String status,
                                        boolean active, Runnable onManage) {
        HarnessTheme t = s.theme();
        float h = 74f;
        boolean hov = s.hover(x, y, w, h);
        HarnessNvg.roundedRect(x, y, w, h, 14f, hov ? t.layer3 : t.layer2);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 14f, 1f, t.borderL2);

        HarnessNvg.roundedRect(x + 16f, y + 17f, 40f, 40f, 11f, t.dark ? 0xFF232428 : 0xFFF1F3F5);
        HarnessNvg.drawIcon(icon, x + 36f, y + 37f, 18f, t.accent);

        HarnessNvg.text(HarnessNvg.bold(), title, x + 70f, y + 26f, 14f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(),
                HarnessNvg.ellipsize(HarnessNvg.regular(), desc, 12.5f, w - 210f),
                x + 70f, y + 48f, 12.5f, t.textTertiary);

        float badgeW = HarnessNvg.textWidth(HarnessNvg.medium(), status, 11.5f) + 26f;
        float bx = x + w - badgeW - 16f;
        HarnessNvg.roundedRect(bx, y + 23f, badgeW, 28f, 9f, t.dark ? 0xFF222327 : 0xFFF3F4F6);
        HarnessNvg.strokeRoundedRect(bx, y + 23f, badgeW, 28f, 9f, 1f, t.borderL2);
        if (active) HarnessNvg.circle(bx + 11f, y + 37f, 3.2f, t.success);
        HarnessNvg.text(HarnessNvg.medium(), status, bx + 20f, y + 37f, 11.5f, t.textSecondary);

        s.hit(x, y, w, h, onManage, null);
        return y + h + 10f;
    }

    private static float drawPluginToggleCard(HarnessAgentScreen s, float x, float y, float w,
                                              char icon, String title, String desc,
                                              boolean enabled, Runnable onToggle) {
        HarnessTheme t = s.theme();
        float h = 68f;
        HarnessNvg.roundedRect(x, y, w, h, 14f, t.layer2);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 14f, 1f, t.borderL2);

        HarnessNvg.roundedRect(x + 16f, y + 14f, 40f, 40f, 11f, t.dark ? 0xFF232428 : 0xFFF1F3F5);
        HarnessNvg.drawIcon(icon, x + 36f, y + 34f, 17f, t.textSecondary);

        HarnessNvg.text(HarnessNvg.bold(), title, x + 70f, y + 24f, 13.5f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(),
                HarnessNvg.ellipsize(HarnessNvg.regular(), desc, 12.5f, w - 150f),
                x + 70f, y + 45f, 12.5f, t.textTertiary);

        drawSwitch(s, x + w - 58f, y + 23f, enabled, onToggle);
        return y + h + 10f;
    }

    // ===========================================================================================
    // 3. AUTOMATIONS ("自动化任务") PAGE (Exact match to Screenshot 08b)
    // ===========================================================================================

    public static void drawAutomationsPage(HarnessAgentScreen s, float x, float y, float w, float h) {
        HarnessTheme t = s.theme();
        float pad = Math.max(28f, (w - Math.min(w - 56f, 840f)) * 0.5f);
        float cw = w - pad * 2f;
        float cx = x + pad;

        HarnessNvg.text(HarnessNvg.bold(), "自动化任务", cx, y + 50f, 22f, t.textPrimary);

        // "+ 新建" white/primary pill button on right
        float nbX = cx + cw - 88f, nbY = y + 38f;
        boolean nbHov = s.hover(nbX, nbY, 88f, 30f);
        HarnessNvg.roundedRect(nbX, nbY, 88f, 30f, 10f, t.brandPrimary);
        HarnessNvg.textCentered(HarnessNvg.bold(), "+ 新建", nbX + 44f, nbY + 15f, 13f,
                nbHov ? t.accent : t.brandInverted);
        s.hit(nbX, nbY, 88f, 30f, () -> createCustomAutomationFromTemplate(s, HarnessWorkspaceModel.RECOMMENDED_AUTOMATIONS.getFirst()), null);

        // Status filter tabs: 已开启 | 已暂停 | 已结束 | 全部
        String[] filters = {"已开启", "已暂停", "已结束", "全部"};
        float fx = cx;
        float fy = y + 84f;
        for (int i = 0; i < filters.length; i++) {
            boolean act = s.automationFilter == i;
            float fw = HarnessNvg.textWidth(HarnessNvg.medium(), filters[i], 13f) + 22f;
            boolean hov = s.hover(fx, fy, fw, 28f);
            if (act || hov) {
                HarnessNvg.roundedRect(fx, fy, fw, 28f, 8f, act ? t.sidebarActive : t.sidebarHover);
            }
            HarnessNvg.textCentered(act ? HarnessNvg.bold() : HarnessNvg.regular(), filters[i],
                    fx + fw * 0.5f, fy + 14f, 13f, act ? t.textPrimary : t.textTertiary);
            final int idx = i;
            s.hit(fx, fy, fw, 28f, () -> s.automationFilter = idx, null);
            fx += fw + 8f;
        }

        // Search input bar
        drawInlineSearchBox(s, cx, y + 124f, cw, 34f, "搜索自动化任务");

        float listTop = y + 170f;
        float listH = h - 170f;
        s.pushClip(x, listTop, w, listH);

        float cy = listTop + 4f - s.pageScroll;
        float startY = cy;
        String q = s.secondarySearchQuery.trim().toLowerCase(Locale.ROOT);

        List<AutomationTask> visible = new ArrayList<>();
        for (AutomationTask task : s.prefs.automations()) {
            if (s.automationFilter == 0 && !task.enabled()) continue;
            if (s.automationFilter == 1 && task.enabled()) continue;
            if (s.automationFilter == 2) continue;
            if (!q.isEmpty() && !task.title().toLowerCase(Locale.ROOT).contains(q)
                    && !task.description().toLowerCase(Locale.ROOT).contains(q)) continue;
            visible.add(task);
        }

        if (visible.isEmpty()) {
            // Exact Empty State Card + Clock Vector Illustration from Screenshot 08b!
            float illCx = cx + cw * 0.5f;
            float illCy = cy + 68f;
            HarnessNvg.circle(illCx - 6f, illCy + 4f, 38f, t.dark ? 0xFF212226 : 0xFFF1F3F5);
            HarnessNvg.roundedRect(illCx - 26f, illCy - 30f, 46f, 54f, 8f, t.dark ? 0xFF3A3C42 : 0xFFE2E6EE);
            HarnessNvg.roundedRect(illCx - 16f, illCy - 18f, 24f, 3.5f, 1.7f, t.textCaption);
            HarnessNvg.roundedRect(illCx - 16f, illCy - 9f, 20f, 3.5f, 1.7f, t.textCaption);
            HarnessNvg.roundedRect(illCx - 16f, illCy, 14f, 3.5f, 1.7f, t.textCaption);
            HarnessNvg.circle(illCx + 16f, illCy + 14f, 16f, t.bgBase);
            HarnessNvg.circle(illCx + 16f, illCy + 14f, 13.5f, t.dark ? 0xFF4A4D55 : 0xFFCFD5E2);
            HarnessNvg.circle(illCx + 16f, illCy + 14f, 10.5f, t.dark ? 0xFF26272B : 0xFFFFFFFF);
            HarnessNvg.line(illCx + 16f, illCy + 14f, illCx + 16f, illCy + 8f, 1.8f, t.textSecondary);
            HarnessNvg.line(illCx + 16f, illCy + 14f, illCx + 21f, illCy + 16f, 1.8f, t.textSecondary);

            String emptyMsg = s.automationFilter == 1 ? "没有已暂停的自动化任务"
                    : s.automationFilter == 2 ? "没有已结束的自动化任务" : "没有已开启的自动化任务";
            HarnessNvg.textCentered(HarnessNvg.regular(), emptyMsg, illCx, cy + 138f, 13.5f, t.textTertiary);

            float btnW = 128f, btnX = illCx - btnW * 0.5f, btnY = cy + 162f;
            boolean bhov = s.hover(btnX, btnY, btnW, 34f);
            HarnessNvg.roundedRect(btnX, btnY, btnW, 34f, 10f, bhov ? t.layer3 : t.bgBase);
            HarnessNvg.strokeRoundedRect(btnX, btnY, btnW, 34f, 10f, 1f, t.borderL3);
            HarnessNvg.textCentered(HarnessNvg.medium(), "新建自动化任务", illCx, btnY + 17f, 13f, t.textPrimary);
            s.hit(btnX, btnY, btnW, 34f,
                    () -> createCustomAutomationFromTemplate(s, HarnessWorkspaceModel.RECOMMENDED_AUTOMATIONS.getFirst()), null);
            cy += 224f;
        } else {
            for (AutomationTask task : visible) {
                float cardH = 68f;
                HarnessNvg.roundedRect(cx, cy, cw, cardH, 14f, t.layer2);
                HarnessNvg.strokeRoundedRect(cx, cy, cw, cardH, 14f, 1f, t.borderL2);
                HarnessNvg.circle(cx + 20f, cy + 24f, 4f, task.enabled() ? t.success : t.textCaption);
                HarnessNvg.text(HarnessNvg.bold(), task.title(), cx + 32f, cy + 24f, 14f, t.textPrimary);
                HarnessNvg.text(HarnessNvg.regular(),
                        HarnessNvg.ellipsize(HarnessNvg.regular(), task.description(), 12.5f, cw - 240f),
                        cx + 32f, cy + 45f, 12.5f, t.textTertiary);

                drawActionPill(s, cx + cw - 178f, cy + 19f, 76f, 28f, AgentIcons.ZAP, "立即运行", true,
                        () -> s.submitPromptDirectly(task.prompt()));
                drawSwitch(s, cx + cw - 90f, cy + 22f, task.enabled(), () -> s.prefs.toggleAutomation(task.id()));
                s.iconBtn(cx + cw - 36f, cy + 21f, 26f, 26f, AgentIcons.X, 13f, t.textCaption,
                        () -> s.prefs.removeAutomation(task.id()));
                cy += cardH + 10f;
            }
            cy += 12f;
        }

        // "推荐" 2-Column Template Grid (Exact match to Screenshot 08b!)
        HarnessNvg.text(HarnessNvg.medium(), "推荐", cx, cy + 10f, 12.5f, t.textTertiary);
        cy += 28f;

        List<AutomationTemplate> templates = HarnessWorkspaceModel.RECOMMENDED_AUTOMATIONS;
        float gap = 16f;
        float colW = (cw - gap) * 0.5f;
        float cardH = 100f;
        for (int i = 0; i < templates.size(); i++) {
            AutomationTemplate tpl = templates.get(i);
            if (!q.isEmpty() && !tpl.title().toLowerCase(Locale.ROOT).contains(q)
                    && !tpl.description().toLowerCase(Locale.ROOT).contains(q)) continue;
            int col = i % 2;
            float tx = cx + col * (colW + gap);
            float ty = cy + (i / 2) * (cardH + 14f);

            boolean hov = s.hover(tx, ty, colW, cardH);
            if (hov) {
                HarnessNvg.roundedRect(tx, ty, colW, cardH, 14f, t.layer2);
            }
            HarnessNvg.roundedRect(tx + 8f, ty + 10f, 38f, 38f, 11f, t.previewBadgeBg);
            HarnessNvg.drawIcon(tpl.icon(), tx + 27f, ty + 29f, 16f, t.accent);

            HarnessNvg.text(HarnessNvg.bold(), tpl.title(), tx + 58f, ty + 20f, 14f, t.textPrimary);
            List<String> dLines = HarnessNvg.wrapLines(HarnessNvg.regular(), tpl.description(), 12.5f, colW - 68f);
            for (int li = 0; li < Math.min(2, dLines.size()); li++) {
                HarnessNvg.text(HarnessNvg.regular(), dLines.get(li), tx + 58f, ty + 41f + li * 18f, 12.5f, t.textTertiary);
            }
            HarnessNvg.drawIcon(AgentIcons.HISTORY, tx + 63f, ty + 84f, 11.5f, t.textCaption);
            HarnessNvg.text(HarnessNvg.regular(), tpl.schedule() + " · 左键添加 / 右键立即执行",
                    tx + 75f, ty + 84f, 11.5f, t.textCaption);

            s.hit(tx, ty, colW, cardH,
                    () -> createCustomAutomationFromTemplate(s, tpl),
                    () -> s.submitPromptDirectly(tpl.prompt()));
        }
        int rows = (templates.size() + 1) / 2;
        cy += rows * (cardH + 14f) + 20f;

        s.pageMaxScroll = Math.max(0f, (cy - startY) - listH);
        s.popClip();
    }

    private static void createCustomAutomationFromTemplate(HarnessAgentScreen s, AutomationTemplate tpl) {
        String id = "auto-" + Math.abs(tpl.title().hashCode());
        s.prefs.addAutomation(new AutomationTask(id, tpl.title(), tpl.description(), tpl.schedule(), tpl.prompt(), true));
        s.automationFilter = 0;
        s.showToast("已添加自动化任务: " + tpl.title());
    }

    // ===========================================================================================
    // 4. RIGHT DOCKKIT SIDEBAR ("开始 / 文件 / 脚本 / 工具 / 预览", Screenshots 05 & 05c)
    // ===========================================================================================

    public static void drawRightPanel(HarnessAgentScreen s, float x, float y, float w, float h) {
        HarnessTheme t = s.theme();

        // Top DockKit Tab Bar (below Omix switcher bar height so nothing collides: y+42)
        float topPad = 42f;
        float tabBarH = 34f;
        HarnessNvg.rect(x, y + topPad + tabBarH - 1f, w, 1f, t.borderL2);

        float tx = x + 12f;
        tx = drawRightTabPill(s, tx, y + topPad + 3f, AgentIcons.GLOBE, "开始", s.rightTab == RightTab.START,
                () -> { s.rightTab = RightTab.START; s.rightTargetScroll = 0f; });
        tx = drawRightTabPill(s, tx + 4f, y + topPad + 3f, AgentIcons.FOLDER, "文件", s.rightTab == RightTab.FILES,
                () -> { s.rightTab = RightTab.FILES; s.rightTargetScroll = 0f; });
        tx = drawRightTabPill(s, tx + 4f, y + topPad + 3f, AgentIcons.TERMINAL, "脚本", s.rightTab == RightTab.SCRIPTS,
                () -> { s.rightTab = RightTab.SCRIPTS; s.rightTargetScroll = 0f; });
        tx = drawRightTabPill(s, tx + 4f, y + topPad + 3f, AgentIcons.SLIDERS, "工具", s.rightTab == RightTab.TOOLS,
                () -> { s.rightTab = RightTab.TOOLS; s.rightTargetScroll = 0f; });
        if (s.workspaceModel.hasPreview()) {
            drawRightTabPill(s, tx + 4f, y + topPad + 3f, AgentIcons.EYE, "预览", s.rightTab == RightTab.PREVIEW,
                    () -> { s.rightTab = RightTab.PREVIEW; s.rightTargetScroll = 0f; });
        }

        float bodyY = y + topPad + tabBarH;
        float bodyH = h - topPad - tabBarH;

        switch (s.rightTab) {
            case START -> drawRightStartLauncher(s, x, bodyY, w, bodyH);
            case FILES -> drawRightFilesTree(s, x, bodyY, w, bodyH);
            case SCRIPTS -> drawRightScriptsList(s, x, bodyY, w, bodyH);
            case TOOLS -> drawRightToolsList(s, x, bodyY, w, bodyH);
            case PREVIEW -> drawRightPreview(s, x, bodyY, w, bodyH);
        }
    }

    private static float drawRightTabPill(HarnessAgentScreen s, float x, float y, char icon, String label,
                                          boolean active, Runnable action) {
        HarnessTheme t = s.theme();
        float lw = HarnessNvg.textWidth(HarnessNvg.medium(), label, 12f);
        float w = 24f + lw + 10f;
        float h = 26f;
        boolean hov = s.hover(x, y, w, h);
        if (active || hov) {
            HarnessNvg.roundedRect(x, y, w, h, 8f, active ? t.sidebarActive : t.sidebarHover);
        }
        HarnessNvg.drawIcon(icon, x + 12f, y + h * 0.5f, 12.5f, active ? t.warning : t.textTertiary);
        HarnessNvg.text(active ? HarnessNvg.bold() : HarnessNvg.medium(), label, x + 22f, y + h * 0.5f, 12f,
                active ? t.textPrimary : t.textTertiary);
        s.hit(x, y, w, h, action, null);
        return x + w;
    }

    /** Exact replica of Screenshot 05: Compass icon + 3 rounded launcher cards! */
    private static void drawRightStartLauncher(HarnessAgentScreen s, float x, float y, float w, float h) {
        HarnessTheme t = s.theme();
        float cx = x + w * 0.5f;
        float baseY = y + Math.max(80f, h * 0.24f);

        // Compass emblem
        HarnessNvg.strokeCircle(cx, baseY, 22f, 2.2f, t.borderL3);
        HarnessNvg.line(cx - 5f, baseY + 5f, cx + 6f, baseY - 6f, 2.8f, t.textTertiary);

        float cardX = x + 28f, cardW = w - 56f, cy = baseY + 52f;
        cy = drawLauncherCard(s, cardX, cy, cardW, AgentIcons.FOLDER_OPEN, 0xFFF5B04C,
                "工作区文件", "浏览会话工作区的文件", "⌘P", () -> s.rightTab = RightTab.FILES);
        cy = drawLauncherCard(s, cardX, cy, cardW, AgentIcons.TERMINAL, t.accent,
                "Java 脚本引擎", "查看已编译与热加载的游戏脚本", s.workspaceModel.scripts().size() + " 项",
                () -> s.rightTab = RightTab.SCRIPTS);
        drawLauncherCard(s, cardX, cy, cardW, AgentIcons.LAYOUT_GRID, t.textSecondary,
                "更多工具", "检视当前后端挂载的所有 Agent 工具", s.backend().toolNames().size() + " 项",
                () -> s.rightTab = RightTab.TOOLS);
    }

    private static float drawLauncherCard(HarnessAgentScreen s, float x, float y, float w,
                                          char icon, int iconColor, String title, String sub, String trail,
                                          Runnable action) {
        HarnessTheme t = s.theme();
        float h = sub == null ? 54f : 68f;
        boolean hov = s.hover(x, y, w, h);
        HarnessNvg.roundedRect(x, y, w, h, 16f, hov ? t.layer3 : t.layer2);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 16f, 1f, t.borderL2);
        HarnessNvg.drawIcon(icon, x + 26f, y + h * 0.5f, 18f, iconColor);
        HarnessNvg.text(HarnessNvg.bold(), title, x + 50f, y + (sub == null ? h * 0.5f : 25f), 14f, t.textPrimary);
        if (sub != null) {
            HarnessNvg.text(HarnessNvg.regular(), sub, x + 50f, y + 46f, 12f, t.textTertiary);
        }
        if (trail != null) {
            HarnessNvg.textRight(HarnessNvg.regular(), trail, x + w - 18f, y + h * 0.5f, 12f, t.textCaption);
        }
        s.hit(x, y, w, h, action, null);
        return y + h + 12f;
    }

    /** Exact replica of Screenshot 05c: Workspace path bar + expandable folder/file tree! */
    private static void drawRightFilesTree(HarnessAgentScreen s, float x, float y, float w, float h) {
        HarnessTheme t = s.theme();

        // Path & refresh toolbar
        HarnessNvg.rect(x, y + 34f, w, 1f, t.borderL1);
        HarnessNvg.text(HarnessNvg.regular(), s.workspaceModel.workspaceDisplayPath(), x + 14f, y + 17f, 11.5f, t.textTertiary);
        s.iconBtn(x + w - 36f, y + 4f, 26f, 26f, AgentIcons.ROTATE_CCW, 13f, t.textTertiary, () -> {
            s.workspaceModel.invalidateTree();
            s.showToast("已刷新工作区文件列表");
        });

        float listTop = y + 36f;
        float listH = Math.max(40f, h - 36f);
        s.pushClip(x, listTop, w, listH);

        float cy = listTop + 8f - s.rightScroll;
        float startY = cy;
        List<FileNode> nodes = s.workspaceModel.fileTree(null);

        if (nodes.isEmpty()) {
            HarnessNvg.textCentered(HarnessNvg.regular(), "Workspace 目录暂无文件", x + w * 0.5f, listTop + 60f, 13f, t.textCaption);
        } else {
            for (FileNode node : nodes) {
                float rx = x + 8f, rw = w - 16f, rh = 30f;
                boolean hov = s.hover(rx, cy, rw, rh);
                if (hov) HarnessNvg.roundedRect(rx, cy, rw, rh, 8f, t.sidebarHover);

                float indent = rx + 10f + node.depth() * 16f;
                if (node.directory()) {
                    boolean open = s.workspaceModel.isDirExpanded(node.relativePath());
                    HarnessNvg.drawIcon(open ? AgentIcons.FOLDER_OPEN : AgentIcons.FOLDER,
                            indent + 7f, cy + 15f, 14f, t.textSecondary);
                    HarnessNvg.text(HarnessNvg.medium(), node.name(), indent + 22f, cy + 15f, 13f, t.textPrimary);
                    s.hit(rx, cy, rw, rh, () -> s.workspaceModel.toggleDir(node.relativePath()), null);
                } else {
                    drawFileBadge(t, indent, cy + 7f, node.name());
                    String shown = HarnessNvg.ellipsize(HarnessNvg.regular(), node.name(), 13f, rw - (indent - rx) - 70f);
                    HarnessNvg.text(HarnessNvg.regular(), shown, indent + 22f, cy + 15f, 13f, t.textPrimary);
                    HarnessNvg.textRight(HarnessNvg.regular(), HarnessWorkspaceModel.formatBytes(node.sizeBytes()),
                            rx + rw - 10f, cy + 15f, 11f, t.textCaption);
                    s.hit(rx, cy, rw, rh, () -> {
                        s.workspaceModel.openFilePreview(node);
                        s.rightTab = RightTab.PREVIEW;
                        s.rightTargetScroll = 0f;
                    }, () -> {
                        s.prefillInput(s.input + (s.input.isEmpty() ? "" : " ") + "@Workspace/" + node.relativePath() + " ");
                        s.showToast("已引用 @Workspace/" + node.relativePath());
                    });
                }
                cy += 32f;
            }
        }

        s.rightMaxScroll = Math.max(0f, (cy - startY) + 16f - listH);
        s.popClip();
    }

    private static void drawFileBadge(HarnessTheme t, float x, float y, String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        int bg = t.layer3;
        int fg = t.textSecondary;
        String tag = "F";
        if (lower.endsWith(".java")) {
            bg = t.dark ? 0xFFE5E7EB : 0xFFDBEAFE;
            fg = 0xFF2563EB;
            tag = "J";
        } else if (lower.endsWith(".md")) {
            bg = 0xFF4F46E5;
            fg = 0xFFFFFFFF;
            tag = "M";
        } else if (lower.endsWith(".json") || lower.endsWith(".yml") || lower.endsWith(".yaml")) {
            bg = 0xFFD97706;
            fg = 0xFFFFFFFF;
            tag = "{}";
        }
        HarnessNvg.roundedRect(x, y, 16f, 16f, 4f, bg);
        HarnessNvg.textCentered(HarnessNvg.bold(), tag, x + 8f, y + 8.3f, 9.5f, fg);
    }

    private static void drawRightScriptsList(HarnessAgentScreen s, float x, float y, float w, float h) {
        HarnessTheme t = s.theme();
        s.pushClip(x, y, w, h);
        float cy = y + 12f - s.rightScroll;
        float startY = cy;

        List<ScriptInfo> scripts = s.workspaceModel.scripts();
        HarnessNvg.text(HarnessNvg.medium(), "Omix Java 脚本 (" + scripts.size() + ")", x + 16f, cy + 10f, 12.5f, t.textTertiary);
        cy += 28f;

        if (scripts.isEmpty()) {
            HarnessNvg.textCentered(HarnessNvg.regular(), "Workspace/scripts 暂无已发现的 Java 脚本",
                    x + w * 0.5f, cy + 46f, 13f, t.textCaption);
            drawActionPill(s, x + w * 0.5f - 78f, cy + 72f, 156f, 30f, AgentIcons.PLUS, "让 AI 创建示例脚本", true,
                    () -> s.prefillInput("帮我在 Workspace/scripts 编写并编译加载一个新 Java 脚本"));
            cy += 120f;
        } else {
            for (ScriptInfo sc : scripts) {
                float ch = 60f;
                boolean hov = s.hover(x + 12f, cy, w - 24f, ch);
                HarnessNvg.roundedRect(x + 12f, cy, w - 24f, ch, 12f, hov ? t.layer3 : t.layer2);
                HarnessNvg.strokeRoundedRect(x + 12f, cy, w - 24f, ch, 12f, 1f, t.borderL2);

                int dot = sc.loaded() ? (sc.changed() ? t.warning : t.success) : t.textCaption;
                HarnessNvg.circle(x + 26f, cy + 22f, 4f, dot);
                HarnessNvg.text(HarnessNvg.bold(), sc.id(), x + 38f, cy + 22f, 13.5f, t.textPrimary);

                String st = (sc.loaded() ? (sc.changed() ? "已修改待重载" : "已加载运行中") : "未加载")
                        + (sc.tools().isEmpty() ? "" : " · 注册工具: " + String.join(", ", sc.tools()));
                HarnessNvg.text(HarnessNvg.regular(),
                        HarnessNvg.ellipsize(HarnessNvg.regular(), st, 11.5f, w - 58f),
                        x + 38f, cy + 42f, 11.5f, t.textTertiary);

                s.hit(x + 12f, cy, w - 24f, ch, () -> {
                    var p = s.workspaceModel.workspaceRoot().resolve("scripts").resolve(sc.id());
                    if (Files.isRegularFile(p)) {
                        long sz = 0L;
                        try { sz = Files.size(p); } catch (Exception ignored) {}
                        s.workspaceModel.openFilePreview(new FileNode(sc.id(), "scripts/" + sc.id(), p, false, 1, sz));
                        s.rightTab = RightTab.PREVIEW;
                    } else {
                        s.prefillInput("请检查并说明 Workspace/scripts/" + sc.id() + " 的状态。");
                    }
                }, () -> s.prefillInput("请检查并编译重载 Workspace/scripts/" + sc.id()));
                cy += ch + 8f;
            }
        }

        s.rightMaxScroll = Math.max(0f, (cy - startY) + 16f - h);
        s.popClip();
    }

    private static void drawRightToolsList(HarnessAgentScreen s, float x, float y, float w, float h) {
        HarnessTheme t = s.theme();
        s.pushClip(x, y, w, h);
        float cy = y + 12f - s.rightScroll;
        float startY = cy;

        List<String> tools = s.backend().toolNames();
        HarnessNvg.text(HarnessNvg.medium(),
                s.backend().type().displayName() + " 可用工具 (" + tools.size() + ")",
                x + 16f, cy + 10f, 12.5f, t.textTertiary);
        cy += 28f;

        for (String tool : tools) {
            float rh = 34f;
            boolean hov = s.hover(x + 10f, cy, w - 20f, rh);
            HarnessNvg.roundedRect(x + 10f, cy, w - 20f, rh, 9f, hov ? t.layer3 : t.layer2);
            String cat = tool.startsWith("script_") ? "script"
                    : tool.startsWith("custom_") ? "custom" : "game/dev";
            HarnessNvg.text(HarnessNvg.medium(),
                    HarnessNvg.ellipsize(HarnessNvg.medium(), tool, 12.5f, w - 108f),
                    x + 22f, cy + 17f, 12.5f, t.textPrimary);
            HarnessNvg.textRight(HarnessNvg.regular(), cat, x + w - 22f, cy + 17f, 11f, t.accent);
            s.hit(x + 10f, cy, w - 20f, rh,
                    () -> s.prefillInput("请调用 " + tool + " 工具并汇报结果。"), null);
            cy += rh + 5f;
        }

        s.rightMaxScroll = Math.max(0f, (cy - startY) + 16f - h);
        s.popClip();
    }

    private static void drawRightPreview(HarnessAgentScreen s, float x, float y, float w, float h) {
        HarnessTheme t = s.theme();
        HarnessNvg.rect(x, y + 44f, w, 1f, t.borderL1);
        HarnessNvg.text(HarnessNvg.bold(),
                HarnessNvg.ellipsize(HarnessNvg.bold(), s.workspaceModel.previewTitle(), 13f, w - 160f),
                x + 14f, y + 15f, 13f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(),
                HarnessNvg.ellipsize(HarnessNvg.regular(), s.workspaceModel.previewSubtitle(), 11f, w - 160f),
                x + 14f, y + 32f, 11f, t.textCaption);

        drawActionPill(s, x + w - 142f, y + 9f, 62f, 26f, AgentIcons.SQUARE, "复制", false,
                () -> s.copyToClipboard(s.workspaceModel.previewContent(), "已复制预览内容"));
        drawActionPill(s, x + w - 74f, y + 9f, 64f, 26f, AgentIcons.MESSAGE_CIRCLE_PLUS, "提问", true,
                () -> s.prefillInput("请分析 `" + s.workspaceModel.previewTitle() + "` 的内容并给出建议。"));

        float bodyTop = y + 46f;
        float bodyH = Math.max(40f, h - 46f);
        s.pushClip(x, bodyTop, w, bodyH);
        float cy = bodyTop + 10f - s.rightScroll;
        float endY = s.drawCodeBlockCard(x + 10f, cy, w - 20f,
                s.workspaceModel.previewLang(), s.workspaceModel.previewContent());
        s.rightMaxScroll = Math.max(0f, (endY - cy) + 20f - bodyH);
        s.popClip();
    }

    // ===========================================================================================
    // 5. SETTINGS MODAL ("设置", Exact match to Screenshots 06, 07, 08c)
    // ===========================================================================================

    public static void drawSettingsModal(HarnessAgentScreen s) {
        HarnessTheme t = s.theme();

        // Full-window backdrop
        HarnessNvg.rect(0, 0, s.W, s.H, t.modalBackdrop);
        s.hit(0, 0, s.W, s.H, () -> s.settingsOpen = false, null);

        float mw = Math.min(s.W - 48f, 784f);
        float mh = Math.min(s.H - 48f, 556f);
        float mx = Math.round((s.W - mw) * 0.5f);
        float my = Math.round((s.H - mh) * 0.5f);

        HarnessNvg.dropShadow(mx, my, mw, mh, 24f, 34f, 12f, 0x77000000);
        HarnessNvg.roundedRect(mx, my, mw, mh, 24f, t.layer2);
        HarnessNvg.strokeRoundedRect(mx, my, mw, mh, 24f, 1f, t.borderL3);
        // Consume clicks inside modal box so they don't fall through to backdrop close
        s.hit(mx, my, mw, mh, () -> s.activeModalField = -1, null);

        // Left Category Rail (200px)
        float railW = 200f;
        HarnessNvg.text(HarnessNvg.bold(), "设置", mx + 24f, my + 30f, 15.5f, t.textPrimary);

        String[] cats = {"通用设置", "模型", "插件管理", "Agent 预设", "后端与连接"};
        char[] catIcons = {AgentIcons.SETTINGS, AgentIcons.SLIDERS, AgentIcons.BLOCKS, AgentIcons.USER, AgentIcons.TABLET};
        for (int i = 0; i < cats.length; i++) {
            float ry = my + 58f + i * 40f;
            boolean act = s.settingsCategory == i;
            boolean hov = s.hover(mx + 12f, ry, railW - 24f, 36f);
            if (act || hov) {
                HarnessNvg.roundedRect(mx + 12f, ry, railW - 24f, 36f, 10f,
                        act ? (t.dark ? 0xFF43454A : 0xFFEBEEF2) : t.sidebarHover);
            }
            HarnessNvg.drawIcon(catIcons[i], mx + 29f, ry + 18f, 15f, act ? t.textPrimary : t.textSecondary);
            HarnessNvg.text(act ? HarnessNvg.bold() : HarnessNvg.regular(), cats[i],
                    mx + 47f, ry + 18f, 13.5f, act ? t.textPrimary : t.textSecondary);
            final int idx = i;
            s.hit(mx + 12f, ry, railW - 24f, 36f, () -> {
                if (idx == 2) {
                    s.settingsOpen = false;
                    s.setMainPage(MainPage.PLUGINS);
                } else {
                    s.settingsCategory = idx;
                    s.settingsTargetScroll = 0f;
                    s.activeModalField = -1;
                }
            }, null);
        }

        // Top-right Modal Actions: "打开配置文件" + Close "×"
        float cfgBtnX = mx + mw - 138f, cfgBtnY = my + 16f;
        boolean cfgHov = s.hover(cfgBtnX, cfgBtnY, 92f, 28f);
        HarnessNvg.roundedRect(cfgBtnX, cfgBtnY, 92f, 28f, 8f, cfgHov ? t.layer3 : t.bgBase);
        HarnessNvg.strokeRoundedRect(cfgBtnX, cfgBtnY, 92f, 28f, 8f, 1f, t.borderL3);
        HarnessNvg.textCentered(HarnessNvg.medium(), "打开配置文件", cfgBtnX + 46f, cfgBtnY + 14f, 11.5f, t.textSecondary);
        s.hit(cfgBtnX, cfgBtnY, 92f, 28f, () -> {
            LlmConfigManager cfg = Client.instance != null ? Client.instance.getLlmConfigManager() : null;
            if (cfg != null && Files.isRegularFile(cfg.settingsFile())) {
                long sz = 0L;
                try { sz = Files.size(cfg.settingsFile()); } catch (Exception ignored) {}
                s.workspaceModel.openFilePreview(new FileNode("settings.yaml", "Omix/ai/home/settings.yaml",
                        cfg.settingsFile(), false, 0, sz));
            } else {
                s.workspaceModel.openCustomPreview("settings.yaml", "Omix/ai/home/settings.yaml", "yaml",
                        "# 尚未写入自定义配置，在「设置 · 模型」中保存后自动生成。");
            }
            s.settingsOpen = false;
            s.rightPanelOpen = true;
            s.rightTab = RightTab.PREVIEW;
        }, null);

        s.iconBtn(mx + mw - 38f, my + 16f, 28f, 28f, AgentIcons.X, 15f, t.textTertiary, () -> s.settingsOpen = false);

        // Right Content Viewport
        float cx = mx + railW + 18f;
        float cw = mw - railW - 42f;
        float cyTop = my + 52f;
        float ch = mh - 68f;

        s.pushClip(cx - 4f, cyTop, cw + 12f, ch);
        float cy = cyTop - s.settingsScroll;
        float startY = cy;

        cy = switch (s.settingsCategory) {
            case 1 -> drawSettingsModels(s, cx, cy, cw);
            case 3 -> drawSettingsPresets(s, cx, cy, cw);
            case 4 -> drawSettingsBackends(s, cx, cy, cw);
            default -> drawSettingsGeneral(s, cx, cy, cw);
        };

        s.settingsMaxScroll = Math.max(0f, (cy - startY) + 16f - ch);
        s.popClip();
    }

    /** Exact replica of Screenshot 06: 通用设置 (3-card Appearance selector + Font size + Session prefs) */
    private static float drawSettingsGeneral(HarnessAgentScreen s, float x, float y, float w) {
        HarnessTheme t = s.theme();
        HarnessNvg.text(HarnessNvg.bold(), "通用设置", x, y + 14f, 18f, t.textPrimary);
        y += 42f;

        HarnessNvg.text(HarnessNvg.bold(), "常规", x, y + 8f, 13f, t.textSecondary);
        y += 24f;

        // Card 1: 常规 (语言 / 外观 3卡片 / 字号大小)
        float c1H = 228f;
        HarnessNvg.roundedRect(x, y, w, c1H, 16f, t.layer2);
        HarnessNvg.strokeRoundedRect(x, y, w, c1H, 16f, 1f, t.borderL3);

        HarnessNvg.text(HarnessNvg.medium(), "语言", x + 18f, y + 28f, 13.5f, t.textPrimary);
        drawSettingSelectPill(s, x + w - 96f, y + 14f, 78f, "中文", () -> s.showToast("当前界面语言：简体中文"));
        HarnessNvg.rect(x + 18f, y + 54f, w - 36f, 1f, t.borderL1);

        HarnessNvg.text(HarnessNvg.medium(), "外观", x + 18f, y + 76f, 13.5f, t.textPrimary);
        Appearance[] modes = {Appearance.LIGHT, Appearance.DARK, Appearance.SYSTEM};
        char[] mIcons = {AgentIcons.EYE, AgentIcons.MOON, AgentIcons.LAPTOP};
        float gap = 10f;
        float cardW = (w - 36f - gap * 2f) / 3f;
        for (int i = 0; i < 3; i++) {
            Appearance ap = modes[i];
            float ax = x + 18f + i * (cardW + gap);
            float ay = y + 94f, ah = 68f;
            boolean sel = s.prefs.appearance() == ap;
            boolean hov = s.hover(ax, ay, cardW, ah);
            HarnessNvg.roundedRect(ax, ay, cardW, ah, 12f,
                    sel ? (t.dark ? 0xFF43464C : 0xFFE8EEF9) : (hov ? t.sidebarHover : (t.dark ? 0xFF35363A : 0xFFF5F6F8)));
            HarnessNvg.strokeRoundedRect(ax, ay, cardW, ah, 12f, sel ? 1.4f : 1f, sel ? t.borderL4 : t.borderL1);
            HarnessNvg.drawIcon(mIcons[i], ax + cardW * 0.5f, ay + 25f, 15f, sel ? t.textPrimary : t.textSecondary);
            HarnessNvg.textCentered(sel ? HarnessNvg.bold() : HarnessNvg.regular(), ap.label(),
                    ax + cardW * 0.5f, ay + 48f, 13f, sel ? t.textPrimary : t.textSecondary);
            s.hit(ax, ay, cardW, ah, () -> s.prefs.setAppearance(ap), null);
        }

        HarnessNvg.rect(x + 18f, y + 174f, w - 36f, 1f, t.borderL1);
        HarnessNvg.text(HarnessNvg.medium(), "字号大小", x + 18f, y + 194f, 13.5f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(), "仅影响会话内容的字号", x + 18f, y + 212f, 11.5f, t.textCaption);
        drawSettingSelectPill(s, x + w - 102f, y + 187f, 84f, s.prefs.chatFontSize() + " px", () -> {
            int next = s.prefs.chatFontSize() >= 17 ? 12 : s.prefs.chatFontSize() + 1;
            s.prefs.setChatFontSize(next);
        });
        y += c1H + 22f;

        // Card 2: 会话偏好
        HarnessNvg.text(HarnessNvg.bold(), "会话偏好", x, y + 8f, 13f, t.textSecondary);
        y += 24f;

        float c2H = 224f;
        HarnessNvg.roundedRect(x, y, w, c2H, 16f, t.layer2);
        HarnessNvg.strokeRoundedRect(x, y, w, c2H, 16f, 1f, t.borderL3);

        drawPrefRow(s, x, y + 8f, w, "会话默认权限", "选择新会话的默认权限模式", s.prefs.accessMode().label(), () -> {
            AccessMode[] vals = AccessMode.values();
            s.prefs.setAccessMode(vals[(s.prefs.accessMode().ordinal() + 1) % vals.length]);
        }, true);
        drawPrefRow(s, x, y + 62f, w, "工作步骤展示", "选择希望看到多少工具调用细节",
                s.prefs.detailedSteps() ? "详细" : "精简",
                () -> s.prefs.setDetailedSteps(!s.prefs.detailedSteps()), true);
        drawPrefRow(s, x, y + 116f, w, "工作步骤收起时机", "选择何时自动收起工作步骤",
                s.prefs.autoCollapseSteps() ? "回答结束后" : "保持展开",
                () -> s.prefs.setAutoCollapseSteps(!s.prefs.autoCollapseSteps()), true);
        drawPrefRow(s, x, y + 170f, w, "代码块自动换行", "超出卡片宽度时自动折行显示代码",
                s.prefs.codeWrap() ? "已开启" : "已关闭",
                () -> s.prefs.setCodeWrap(!s.prefs.codeWrap()), false);

        return y + c2H + 16f;
    }

    private static void drawPrefRow(HarnessAgentScreen s, float x, float y, float w,
                                    String title, String sub, String pillText, Runnable action, boolean divider) {
        HarnessTheme t = s.theme();
        HarnessNvg.text(HarnessNvg.medium(), title, x + 18f, y + 16f, 13.5f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(), sub, x + 18f, y + 35f, 11.5f, t.textCaption);
        float pw = Math.max(76f, HarnessNvg.textWidth(HarnessNvg.medium(), pillText, 12.5f) + 34f);
        drawSettingSelectPill(s, x + w - pw - 18f, y + 11f, pw, pillText, action);
        if (divider) {
            HarnessNvg.rect(x + 18f, y + 52f, w - 36f, 1f, t.borderL1);
        }
    }

    private static void drawSettingSelectPill(HarnessAgentScreen s, float x, float y, float w, String label, Runnable action) {
        HarnessTheme t = s.theme();
        boolean hov = s.hover(x, y, w, 30f);
        HarnessNvg.roundedRect(x, y, w, 30f, 8f, hov ? t.layer3 : (t.dark ? 0xFF383A3F : 0xFFF3F4F6));
        HarnessNvg.text(HarnessNvg.medium(), label, x + 12f, y + 15f, 12.5f, t.textPrimary);
        HarnessNvg.drawIcon(AgentIcons.CHEVRON_DOWN, x + w - 13f, y + 15f, 12f, t.textTertiary);
        s.hit(x, y, w, 30f, action, null);
    }

    /** Exact replica of Screenshot 07 + Interactive Unified LlmConfigManager Provider & API Key Editor! */
    private static float drawSettingsModels(HarnessAgentScreen s, float x, float y, float w) {
        HarnessTheme t = s.theme();
        HarnessNvg.text(HarnessNvg.bold(), "模型", x, y + 14f, 18f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(), "填入各提供商的 API 密钥即可使用其模型（与游戏原生翻译/LLM及 Harness 实时互通）。",
                x, y + 38f, 12.5f, t.textTertiary);
        y += 62f;

        LlmConfigManager cfg = Client.instance != null ? Client.instance.getLlmConfigManager() : null;
        if (cfg == null) {
            HarnessNvg.text(HarnessNvg.regular(), "LLM 配置管理器尚未初始化。", x, y + 20f, 13f, t.error);
            return y + 40f;
        }

        Map<String, LlmProviderConfig> providers = cfg.providers();
        for (LlmProviderConfig prov : providers.values()) {
            LlmCredentialStore.Status keyStatus = cfg.describeApiKey(prov.id());
            boolean editing = prov.id().equals(s.editingProviderId);
            float baseH = 54f;
            float cardH = editing ? 216f : baseH;

            HarnessNvg.roundedRect(x, y, w, cardH, 14f, t.layer2);
            HarnessNvg.strokeRoundedRect(x, y, w, cardH, 14f, 1f, editing ? t.accent : t.borderL3);

            String title = LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(prov.id())
                    ? "DeepSeek API" : (prov.displayName() + " (" + prov.id() + ")");
            float tw = HarnessNvg.textWidth(HarnessNvg.bold(), title, 14f);
            HarnessNvg.text(HarnessNvg.bold(), title, x + 18f, y + 27f, 14f, t.textPrimary);
            HarnessNvg.circle(x + 28f + tw, y + 27f, 4f, keyStatus.configured() ? t.success : t.textCaption);

            String btnTxt = editing ? "收起" : "编辑";
            float ebX = x + w - 68f, ebY = y + 13f;
            boolean ebHov = s.hover(ebX, ebY, 52f, 28f);
            HarnessNvg.roundedRect(ebX, ebY, 52f, 28f, 8f, ebHov ? t.layer3 : t.bgBase);
            HarnessNvg.strokeRoundedRect(ebX, ebY, 52f, 28f, 8f, 1f, t.borderL3);
            HarnessNvg.textCentered(HarnessNvg.medium(), btnTxt, ebX + 26f, ebY + 14f, 12f, t.textPrimary);
            s.hit(ebX, ebY, 52f, 28f, () -> {
                if (editing) {
                    s.editingProviderId = null;
                    s.activeModalField = -1;
                } else {
                    s.editingProviderId = prov.id();
                    s.addingProvider = false;
                    s.modalField0 = "";
                    s.modalField1 = prov.baseUrl();
                    s.modalField2 = "";
                    s.activeModalField = 0;
                }
            }, null);

            if (editing) {
                HarnessNvg.rect(x + 18f, y + 52f, w - 36f, 1f, t.borderL1);
                String statusHint = keyStatus.configured()
                        ? ("当前密钥已配置 (" + keyStatus.source() + " · " + keyStatus.ref() + ")，输入新值可覆盖")
                        : ("未配置密钥 (" + keyStatus.ref() + ")，请输入或 Ctrl+V 粘贴 API Key");
                drawModalInputField(s, 0, x + 18f, y + 62f, w - 188f, "API Key", s.modalField0, statusHint, true);

                drawActionPill(s, x + w - 162f, y + 63f, 70f, 30f, AgentIcons.CHECK, "保存", true, () -> {
                    try {
                        if (!s.modalField0.isBlank()) {
                            cfg.setApiKey(prov.id(), s.modalField0.trim());
                            s.modalField0 = "";
                        }
                        if (!s.modalField1.isBlank() && !s.modalField1.trim().equals(prov.baseUrl())) {
                            cfg.setBaseUrl(prov.id(), s.modalField1.trim());
                        }
                        WebUiRuntime.getInstance().notifyModulesChanged();
                        s.backend().refresh();
                        s.showToast("已保存 " + prov.id() + " 配置");
                    } catch (Exception e) {
                        s.showToastError(e.getMessage());
                    }
                });
                drawActionPill(s, x + w - 86f, y + 63f, 68f, 30f, AgentIcons.X, "清除", false, () -> {
                    cfg.clearApiKey(prov.id());
                    s.showToast("已清除 " + prov.id() + " 存储的密钥");
                });

                drawModalInputField(s, 1, x + 18f, y + 104f, w - 188f, "Base URL", s.modalField1, prov.baseUrl(), false);
                if (!LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(prov.id())) {
                    drawActionPill(s, x + w - 162f, y + 105f, 144f, 30f, AgentIcons.X, "移除此提供商", false, () -> {
                        try {
                            cfg.removeProvider(prov.id());
                            s.editingProviderId = null;
                            s.showToast("已移除提供商 " + prov.id());
                        } catch (Exception e) {
                            s.showToastError(e.getMessage());
                        }
                    });
                } else {
                    drawActionPill(s, x + w - 162f, y + 105f, 144f, 30f, AgentIcons.ROTATE_CCW, "恢复默认地址", false, () -> {
                        LlmProviderConfig up = cfg.setBaseUrl(prov.id(), null);
                        s.modalField1 = up.baseUrl();
                        s.showToast("已恢复默认接口地址");
                    });
                }

                drawModalInputField(s, 2, x + 18f, y + 146f, w - 238f, "添加模型", s.modalField2, "输入模型 ID 如 deepseek-reasoner", false);
                drawActionPill(s, x + w - 212f, y + 147f, 92f, 30f, AgentIcons.PLUS, "添加模型", false, () -> {
                    try {
                        if (!s.modalField2.isBlank()) {
                            cfg.addModel(prov.id(), s.modalField2.trim());
                            s.modalField2 = "";
                            s.backend().refresh();
                            s.showToast("已添加模型");
                        }
                    } catch (Exception e) {
                        s.showToastError(e.getMessage());
                    }
                });
                drawActionPill(s, x + w - 114f, y + 147f, 96f, 30f, AgentIcons.ROTATE_CCW, "远程拉取", false, () -> {
                    GameLlmService svc = Client.instance != null ? Client.instance.getLlmService() : null;
                    if (svc == null) return;
                    s.showToast("正在拉取 " + prov.id() + " 模型列表…");
                    svc.fetchRemoteModels(prov.id()).whenComplete((models, err) -> MinecraftClient.getInstance().execute(() -> {
                        if (err != null) s.showToastError("拉取失败: " + err.getMessage());
                        else {
                            s.backend().refresh();
                            s.showToast("已发现 " + models.size() + " 个模型");
                        }
                    }));
                });

                String modelsSummary = "当前模型 (" + prov.models().size() + "): " + String.join(", ", prov.models());
                HarnessNvg.text(HarnessNvg.regular(),
                        HarnessNvg.ellipsize(HarnessNvg.regular(), modelsSummary, 11.5f, w - 36f),
                        x + 18f, y + 196f, 11.5f, t.textTertiary);
            }

            y += cardH + 12f;
        }

        // Dashed "+ 添加模型提供商" Card (Exact match to Screenshot 07!)
        if (!s.addingProvider) {
            float addH = 50f;
            boolean hov = s.hover(x, y, w, addH);
            if (hov) HarnessNvg.roundedRect(x, y, w, addH, 14f, t.sidebarHover);
            HarnessNvg.dashedRoundedRect(x, y, w, addH, 14f, 5f, 4f, t.borderL3);
            HarnessNvg.textCentered(HarnessNvg.medium(), "+  添加模型提供商", x + w * 0.5f, y + addH * 0.5f, 13.5f, t.textPrimary);
            s.hit(x, y, w, addH, () -> {
                s.addingProvider = true;
                s.editingProviderId = null;
                s.modalField0 = "openai";
                s.modalField1 = "https://api.openai.com/v1";
                s.modalField2 = "gpt-4.1";
                s.modalProtocol = "openai-completions";
                s.activeModalField = 0;
            }, null);
            y += addH + 16f;
        } else {
            float formH = 196f;
            HarnessNvg.roundedRect(x, y, w, formH, 14f, t.layer2);
            HarnessNvg.strokeRoundedRect(x, y, w, formH, 14f, 1f, t.accent);
            HarnessNvg.text(HarnessNvg.bold(), "添加模型提供商", x + 18f, y + 22f, 13.5f, t.textPrimary);

            drawSettingSelectPill(s, x + w - 188f, y + 8f, 170f, s.modalProtocol, () -> {
                s.modalProtocol = switch (s.modalProtocol) {
                    case "openai-completions" -> "openai-responses";
                    case "openai-responses" -> "anthropic-messages";
                    default -> "openai-completions";
                };
            });

            drawModalInputField(s, 0, x + 18f, y + 46f, w - 36f, "提供商 ID", s.modalField0, "如 openai / openrouter / custom", false);
            drawModalInputField(s, 1, x + 18f, y + 88f, w - 36f, "Base URL", s.modalField1, "https://api.example.com/v1", false);
            drawModalInputField(s, 2, x + 18f, y + 130f, w - 196f, "模型 ID", s.modalField2, "如 gpt-4.1 / claude-sonnet-4-5", false);

            drawActionPill(s, x + w - 170f, y + 131f, 76f, 30f, AgentIcons.CHECK, "创建", true, () -> {
                try {
                    String pid = s.modalField0.trim();
                    LlmProtocol proto = LlmProtocol.parse(s.modalProtocol);
                    List<String> mlist = s.modalField2.isBlank() ? List.of() : List.of(s.modalField2.trim());
                    cfg.addOrUpdateProvider(pid, s.modalField1.trim(), proto, mlist);
                    s.addingProvider = false;
                    s.editingProviderId = pid;
                    s.modalField0 = "";
                    s.activeModalField = 0;
                    s.showToast("已添加提供商 " + pid + "，请填入 API Key");
                } catch (Exception e) {
                    s.showToastError(e.getMessage());
                }
            });
            drawActionPill(s, x + w - 86f, y + 131f, 68f, 30f, AgentIcons.X, "取消", false, () -> {
                s.addingProvider = false;
                s.activeModalField = -1;
            });
            y += formH + 16f;
        }

        return y;
    }

    private static void drawModalInputField(HarnessAgentScreen s, int fieldIdx, float x, float y, float w,
                                            String label, String value, String placeholder, boolean secret) {
        HarnessTheme t = s.theme();
        boolean focused = s.activeModalField == fieldIdx;
        float h = 32f;
        float labelW = 68f;
        HarnessNvg.text(HarnessNvg.medium(), label, x, y + h * 0.5f, 12f, t.textSecondary);

        float bx = x + labelW, bw = w - labelW;
        HarnessNvg.roundedRect(bx, y, bw, h, 8f, t.bgBase);
        HarnessNvg.strokeRoundedRect(bx, y, bw, h, 8f, 1f, focused ? t.accent : t.borderL2);

        String shown;
        int col;
        if (value == null || value.isEmpty()) {
            shown = placeholder;
            col = t.textCaption;
        } else {
            shown = secret ? "•".repeat(Math.min(28, value.length())) : value;
            col = t.textPrimary;
        }
        String fitted = HarnessNvg.ellipsize(HarnessNvg.regular(), shown, 12f, bw - 20f);
        HarnessNvg.text(HarnessNvg.regular(), fitted, bx + 10f, y + h * 0.5f, 12f, col);
        if (focused && ((System.currentTimeMillis() % 1000L) < 520L)) {
            float cx = bx + 10f + (value == null || value.isEmpty() ? 0f
                    : HarnessNvg.textWidth(HarnessNvg.regular(), fitted, 12f));
            HarnessNvg.rect(cx + 1f, y + 8f, 1.4f, 16f, t.accent);
        }
        s.hit(bx, y, bw, h, () -> s.activeModalField = fieldIdx, null);
    }

    /** Exact replica of Screenshot 08c: Agent 预设 2x2 Grid + Dashed Custom Card! */
    private static float drawSettingsPresets(HarnessAgentScreen s, float x, float y, float w) {
        HarnessTheme t = s.theme();
        HarnessNvg.text(HarnessNvg.bold(), "Agent 预设", x, y + 14f, 18f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(), "选择 Agent 的工具和工作方式。日常任务用「标准模式」，扩展客户端能力用「创造模式」。",
                x, y + 38f, 12.5f, t.textTertiary);
        y += 62f;

        HarnessNvg.text(HarnessNvg.bold(), "内置", x, y + 8f, 12.5f, t.textSecondary);
        y += 24f;

        PresetMode[] modes = PresetMode.values();
        float gap = 14f;
        float cardW = (w - gap) * 0.5f;
        float cardH = 148f;

        for (int i = 0; i < modes.length; i++) {
            PresetMode pm = modes[i];
            float cx = x + (i % 2) * (cardW + gap);
            float cy = y + (i / 2) * (cardH + 14f);
            boolean sel = s.prefs.presetMode() == pm;
            boolean hov = s.hover(cx, cy, cardW, cardH);

            HarnessNvg.roundedRect(cx, cy, cardW, cardH, 16f, hov ? t.layer3 : t.layer2);
            HarnessNvg.strokeRoundedRect(cx, cy, cardW, cardH, 16f, sel ? 1.5f : 1f, sel ? t.borderL4 : t.borderL2);

            HarnessNvg.text(HarnessNvg.bold(), pm.title(), cx + 16f, cy + 24f, 14.5f, t.textPrimary);
            float tw = HarnessNvg.textWidth(HarnessNvg.bold(), pm.title(), 14.5f);
            float tagW = HarnessNvg.textWidth(HarnessNvg.bold(), pm.tag(), 10.5f) + 14f;
            boolean primaryTag = i == 0;
            HarnessNvg.roundedRect(cx + 24f + tw, cy + 14f, tagW, 20f, 10f,
                    primaryTag ? t.brandPrimary : (t.dark ? 0xFF3A3C42 : 0xFFEBEEF2));
            HarnessNvg.textCentered(HarnessNvg.bold(), pm.tag(), cx + 24f + tw + tagW * 0.5f, cy + 24f, 10.5f,
                    primaryTag ? t.brandInverted : t.textSecondary);

            HarnessNvg.textRight(HarnessNvg.regular(), pm.id(), cx + cardW - 16f, cy + 24f, 12f, t.textCaption);

            List<String> desc = HarnessNvg.wrapLines(HarnessNvg.regular(), pm.description(), 12f, cardW - 32f);
            for (int li = 0; li < Math.min(3, desc.size()); li++) {
                HarnessNvg.text(HarnessNvg.regular(), desc.get(li), cx + 16f, cy + 52f + li * 18f, 12f, t.textTertiary);
            }

            HarnessNvg.rect(cx + 16f, cy + cardH - 36f, cardW - 32f, 1f, t.borderL1);
            HarnessNvg.text(HarnessNvg.regular(), sel ? "当前已选中" : "点击设为当前模式",
                    cx + 16f, cy + cardH - 18f, 11.5f, sel ? t.accent : t.textCaption);
            HarnessNvg.drawIcon(sel ? AgentIcons.CHECK : AgentIcons.SQUARE, cx + cardW - 22f, cy + cardH - 18f, 12.5f,
                    sel ? t.accent : t.textCaption);

            s.hit(cx, cy, cardW, cardH, () -> {
                s.prefs.setPresetMode(pm);
                s.showToast("已切换 Agent 预设为 " + pm.title());
            }, null);
        }
        y += 2 * (cardH + 14f) + 10f;

        HarnessNvg.text(HarnessNvg.bold(), "自定义", x, y + 8f, 12.5f, t.textSecondary);
        y += 24f;

        float customH = 46f;
        if (s.hover(x, y, w, customH)) HarnessNvg.roundedRect(x, y, w, customH, 14f, t.sidebarHover);
        HarnessNvg.dashedRoundedRect(x, y, w, customH, 14f, 5f, 4f, t.borderL3);
        HarnessNvg.textCentered(HarnessNvg.medium(), "+  让 Agent 帮我创建预设工作流", x + w * 0.5f, y + customH * 0.5f, 13f, t.textPrimary);
        s.hit(x, y, w, customH, () -> {
            s.settingsOpen = false;
            s.prefillInput("帮我设计一套针对 Omix 游戏脚本开发与调试的工作流提示词与工具组合。");
        }, null);

        return y + customH + 16f;
    }

    /** Category 4: Live Dual-Backend Status & Controls (DeepSeek Harness Runtime + Codex Agent) */
    private static float drawSettingsBackends(HarnessAgentScreen s, float x, float y, float w) {
        HarnessTheme t = s.theme();
        HarnessNvg.text(HarnessNvg.bold(), "后端与连接", x, y + 14f, 18f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(), "DeepSeek Harness 已作为纯后端服务运行，可在此随时切换或管理 Harness 与 Codex 双后端。",
                x, y + 38f, 12.5f, t.textTertiary);
        y += 64f;

        // Card 1: DeepSeek Harness Backend
        HarnessRuntime rt = Client.instance != null ? Client.instance.getHarnessRuntime() : null;
        boolean hAct = s.hub.activeBackendType() == AgentBackendType.HARNESS;
        float c1H = 144f;
        HarnessNvg.roundedRect(x, y, w, c1H, 16f, t.layer2);
        HarnessNvg.strokeRoundedRect(x, y, w, c1H, 16f, hAct ? 1.5f : 1f, hAct ? t.accent : t.borderL3);

        HarnessNvg.circle(x + 22f, y + 26f, 4.5f,
                rt != null && rt.getState() == HarnessRuntime.State.READY ? t.success
                        : rt != null && rt.getState() == HarnessRuntime.State.FAILED ? t.error : t.warning);
        HarnessNvg.text(HarnessNvg.bold(), "DeepSeek Harness 后端 (Node.js Cordis Runtime)", x + 34f, y + 26f, 14f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(), s.harnessBackend().statusDetail(), x + 34f, y + 50f, 12.5f, t.textTertiary);
        HarnessNvg.text(HarnessNvg.regular(), "协议接口: /omix-agent/v1/* (HTTP + SSE) · 已挂载工具: "
                + s.harnessBackend().toolNames().size(), x + 34f, y + 72f, 12f, t.textCaption);

        drawActionPill(s, x + 34f, y + 98f, 118f, 30f, AgentIcons.CHECK,
                hAct ? "当前正在使用" : "设为当前后端", hAct, () -> s.switchBackend(AgentBackendType.HARNESS));
        drawActionPill(s, x + 162f, y + 98f, 108f, 30f, AgentIcons.ROTATE_CCW, "重启后端进程", false, () -> {
            s.harnessBackend().restart();
            s.showToast("正在重启 DeepSeek Harness 后端进程…");
        });
        drawActionPill(s, x + 280f, y + 98f, 88f, 30f, AgentIcons.SLIDERS, "刷新状态", false, () -> {
            s.harnessBackend().refresh();
            s.showToast("已刷新 Harness 状态");
        });
        y += c1H + 16f;

        // Card 2: Codex Agent Backend
        boolean cAct = s.hub.activeBackendType() == AgentBackendType.CODEX;
        float c2H = 144f;
        HarnessNvg.roundedRect(x, y, w, c2H, 16f, t.layer2);
        HarnessNvg.strokeRoundedRect(x, y, w, c2H, 16f, cAct ? 1.5f : 1f, cAct ? t.accent : t.borderL3);

        HarnessNvg.circle(x + 22f, y + 26f, 4.5f, t.accent);
        HarnessNvg.text(HarnessNvg.bold(), "Codex Agent 后端 (Native Java Agent Loop)", x + 34f, y + 26f, 14f, t.textPrimary);
        HarnessNvg.text(HarnessNvg.regular(), s.codexBackend().statusDetail(), x + 34f, y + 50f, 12.5f, t.textTertiary);
        HarnessNvg.text(HarnessNvg.regular(), "通道: " + s.codexBackend().providerName()
                + " · 工具数: " + s.codexBackend().toolNames().size(), x + 34f, y + 72f, 12f, t.textCaption);

        drawActionPill(s, x + 34f, y + 98f, 118f, 30f, AgentIcons.CHECK,
                cAct ? "当前正在使用" : "设为当前后端", cAct, () -> s.switchBackend(AgentBackendType.CODEX));
        drawActionPill(s, x + 162f, y + 98f, 126f, 30f, AgentIcons.SETTINGS, "Codex API 设置", false, () -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc != null) mc.setScreen(new CodexApiSettingsScreen(s, s.codexBackend()));
        });
        drawActionPill(s, x + 298f, y + 98f, 126f, 30f, AgentIcons.ROTATE_CCW, "同步统一模型密钥", false, () -> {
            LlmConfigManager cfg = Client.instance != null ? Client.instance.getLlmConfigManager() : null;
            if (cfg != null) {
                try {
                    var res = s.codexBackend().importProviderFromUnified(cfg, null);
                    if (res.isPresent()) s.showToast("已将 " + res.get() + " 同步至 Codex API 通道");
                    else s.showToastError("请先在「模型」页填入至少一个提供商的密钥");
                } catch (Exception e) {
                    s.showToastError("同步失败: " + e.getMessage());
                }
            }
        });

        return y + c2H + 16f;
    }

    // ---- Modal Keyboard Input Handlers --------------------------------------------------------

    public static boolean handleModalChar(HarnessAgentScreen s, String text) {
        if (s.activeModalField < 0) return false;
        switch (s.activeModalField) {
            case 0 -> s.modalField0 += text;
            case 1 -> s.modalField1 += text;
            case 2 -> s.modalField2 += text;
        }
        return true;
    }

    public static boolean handleModalKey(HarnessAgentScreen s, int key, boolean ctrl) {
        if (s.activeModalField < 0) return false;
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            s.activeModalField = -1;
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB) {
            s.activeModalField = (s.activeModalField + 1) % 3;
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            switch (s.activeModalField) {
                case 0 -> s.modalField0 = HarnessAgentScreen.dropLastCodePoint(s.modalField0, ctrl);
                case 1 -> s.modalField1 = HarnessAgentScreen.dropLastCodePoint(s.modalField1, ctrl);
                case 2 -> s.modalField2 = HarnessAgentScreen.dropLastCodePoint(s.modalField2, ctrl);
            }
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_V) {
            String clip = s.readClipboard().replaceAll("[\\r\\n\\s]+", "");
            switch (s.activeModalField) {
                case 0 -> s.modalField0 += clip;
                case 1 -> s.modalField1 += clip;
                case 2 -> s.modalField2 += clip;
            }
            return true;
        }
        return false;
    }

    // ---- Shared Widgets -----------------------------------------------------------------------

    private static void drawInlineSearchBox(HarnessAgentScreen s, float x, float y, float w, float h, String placeholder) {
        HarnessTheme t = s.theme();
        HarnessNvg.roundedRect(x, y, w, h, 9f, t.bgBase);
        HarnessNvg.strokeRoundedRect(x, y, w, h, 9f, 1f, s.secondarySearchFocused ? t.accent : t.borderL2);
        HarnessNvg.drawIcon(AgentIcons.SEARCH, x + 15f, y + h * 0.5f, 13f, t.textCaption);
        boolean empty = s.secondarySearchQuery.isEmpty();
        String shown = empty ? placeholder : s.secondarySearchQuery;
        HarnessNvg.text(HarnessNvg.regular(),
                HarnessNvg.ellipsize(HarnessNvg.regular(), shown, 12.5f, w - 44f),
                x + 30f, y + h * 0.5f, 12.5f, empty ? t.textCaption : t.textPrimary);
        if (!empty) {
            s.iconBtn(x + w - 24f, y + (h - 22f) * 0.5f, 20f, 22f, AgentIcons.X, 11.5f, t.textCaption,
                    () -> s.secondarySearchQuery = "");
        }
        s.hit(x, y, w - (empty ? 0f : 26f), h, () -> s.secondarySearchFocused = true, null);
    }

    private static void drawActionPill(HarnessAgentScreen s, float x, float y, float w, float h,
                                       char icon, String label, boolean accent, Runnable action) {
        HarnessTheme t = s.theme();
        boolean hov = s.hover(x, y, w, h);
        int bg = accent ? (hov ? t.accent : t.sendBtnActive) : (hov ? t.layer3 : t.layer2);
        int fg = accent ? 0xFFFFFFFF : t.textPrimary;
        HarnessNvg.roundedRect(x, y, w, h, 9f, bg);
        if (!accent) {
            HarnessNvg.strokeRoundedRect(x, y, w, h, 9f, 1f, t.borderL3);
        }
        float lw = HarnessNvg.textWidth(HarnessNvg.medium(), label, 12f);
        float startX = x + (w - (icon != 0 ? 16f + lw : lw)) * 0.5f;
        if (icon != 0) {
            HarnessNvg.drawIcon(icon, startX + 5f, y + h * 0.5f, 12.5f, fg);
            HarnessNvg.text(HarnessNvg.medium(), label, startX + 16f, y + h * 0.5f, 12f, fg);
        } else {
            HarnessNvg.text(HarnessNvg.medium(), label, startX, y + h * 0.5f, 12f, fg);
        }
        s.hit(x, y, w, h, action, null);
    }

    private static void drawSwitch(HarnessAgentScreen s, float x, float y, boolean on, Runnable onToggle) {
        HarnessTheme t = s.theme();
        float w = 40f, h = 22f;
        HarnessNvg.roundedRect(x, y, w, h, 11f, on ? t.accentSolid : (t.dark ? 0xFF3E4046 : 0xFFD1D5DB));
        float knobX = on ? (x + w - 11f) : (x + 11f);
        HarnessNvg.circle(knobX, y + 11f, 8.2f, 0xFFFFFFFF);
        s.hit(x, y, w, h, onToggle, null);
    }
}
