package cn.omix.ui.agent.harness;

import cn.omix.ui.agent.harness.HarnessMarkdown.Block;
import cn.omix.ui.agent.harness.HarnessMarkdown.BlockKind;
import cn.omix.ui.agent.harness.HarnessMarkdown.CodeToken;
import cn.omix.ui.agent.harness.HarnessMarkdown.PlanTask;
import cn.omix.ui.agent.harness.HarnessMarkdown.TurnGroup;
import cn.omix.ui.agent.harness.HarnessNvg.SvgOp;
import cn.omix.ui.agent.harness.HarnessPrefs.AccessMode;
import cn.omix.ui.agent.harness.HarnessPrefs.Appearance;
import cn.omix.ui.agent.harness.HarnessPrefs.AutomationTask;
import cn.omix.ui.agent.harness.HarnessPrefs.PresetMode;
import cn.omix.util.ai.agent.AgentFrontendType;
import cn.omix.util.ai.agent.AgentMessage;
import cn.omix.util.ai.codex.CodexAgentBackend;
import cn.omix.util.ai.codex.CodexGameToolHost;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import im.webui.screen.WebScreenType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.nanovg.NanoVG.NVG_HOLE;
import static org.lwjgl.nanovg.NanoVG.NVG_SOLID;

class HarnessFrontendTest {

    @Test
    void webAiFrontendRouteIsRemovedAndHarnessFrontendIsNative() {
        assertNull(WebScreenType.byName("ai"), "Web-based AI screen route must be removed");
        assertEquals("Native", AgentFrontendType.HARNESS.badge());
        assertEquals("DeepSeek Harness", AgentFrontendType.HARNESS.displayName());
        assertEquals(AgentFrontendType.HARNESS, AgentFrontendType.fromModeName("Harness"));
    }

    @Test
    void officialWhaleSvgPathCompilesOuterSolidAndInnerHoles() {
        List<SvgOp> ops = HarnessNvg.parseSvgPath(HarnessNvg.FISH_LOGO_PATH, true);
        assertFalse(ops.isEmpty());
        List<SvgOp> closes = ops.stream().filter(op -> op.cmd() == 'Z').toList();
        assertEquals(4, closes.size(), "Official DeepSeek whale mark has 4 closed subpaths");
        assertEquals(NVG_SOLID, closes.get(0).winding(), "Outer whale silhouette must be solid");
        assertEquals(NVG_HOLE, closes.get(1).winding(), "Belly cutout must be hole");
        assertEquals(NVG_HOLE, closes.get(2).winding(), "Eye dot cutout must be hole");
        assertEquals(NVG_HOLE, closes.get(3).winding(), "Smile/crease cutout must be hole");
    }

    @Test
    void markdownTurnsPlanTasksAndSyntaxTokenizerMatchHarnessConversationStructure() {
        List<AgentMessage> messages = List.of(
                AgentMessage.user("检查当前状态"),
                AgentMessage.thinking("先读取玩家信息…", "2"),
                AgentMessage.call("update_plan", false,
                        "{\"plan\":[{\"step\":\"读取坐标\",\"status\":\"completed\"},{\"step\":\"检查脚本\",\"status\":\"in_progress\"}]}",
                        "update_plan", "{}", null),
                AgentMessage.call("getplayerinfo({})", false, null, "getplayerinfo", "{}", "{\"hp\":20}"),
                AgentMessage.assistant("当前状态：\n- **生命值**: `20.0`\n```java\npublic void onTick() {\n    Util.log(\"ok\");\n}\n```", false, null)
        );

        List<TurnGroup> turns = HarnessMarkdown.groupTurns(messages);
        assertEquals(1, turns.size());
        TurnGroup t = turns.getFirst();
        assertEquals("检查当前状态", t.userMessage().text());
        assertEquals(2, t.durationSeconds());
        // update_plan is routed to the floating task drawer rather than cluttering tool call rows
        assertEquals(2, t.workSteps().size());
        assertEquals(1, t.assistantMessages().size());

        List<PlanTask> plan = HarnessMarkdown.extractLatestPlan(messages);
        assertEquals(2, plan.size());
        assertTrue(plan.get(0).isCompleted());
        assertTrue(plan.get(1).isInProgress());

        List<Block> blocks = HarnessMarkdown.parseMarkdown(t.assistantMessages().getFirst().text());
        assertTrue(blocks.stream().anyMatch(b -> b.kind() == BlockKind.BULLET
                && b.spans().stream().anyMatch(sp -> sp.bold() && "生命值".equals(sp.text()))
                && b.spans().stream().anyMatch(sp -> sp.code() && "20.0".equals(sp.text()))));
        assertTrue(blocks.stream().anyMatch(b -> b.kind() == BlockKind.CODE && "java".equals(b.codeLang())));

        List<CodeToken> tokens = HarnessMarkdown.tokenizeCodeLine("public void onTick() { Util.log(\"ok\"); }");
        assertTrue(tokens.stream().anyMatch(tok -> tok.kind() == CodeToken.KEYWORD && "public".equals(tok.text())));
        assertTrue(tokens.stream().anyMatch(tok -> tok.kind() == CodeToken.METHOD && "onTick".equals(tok.text())));
        assertTrue(tokens.stream().anyMatch(tok -> tok.kind() == CodeToken.TYPE && "Util".equals(tok.text())));
        assertTrue(tokens.stream().anyMatch(tok -> tok.kind() == CodeToken.STRING && "\"ok\"".equals(tok.text())));
    }

    @Test
    void preferencesPersistThemesPresetsPinsAndAutomations(@TempDir Path tempDir) {
        Path file = tempDir.resolve("harness-ui.json");
        HarnessPrefs prefs = new HarnessPrefs(file);
        assertSame(HarnessTheme.DARK, prefs.theme());

        prefs.setAppearance(Appearance.LIGHT);
        prefs.setChatFontSize(16);
        prefs.setAccessMode(AccessMode.READ_ONLY);
        prefs.setPresetMode(PresetMode.CREATIVE);
        prefs.togglePin("s-1");
        prefs.addAutomation(new AutomationTask("a-1", "每日巡检", "巡检脚本", "每天 9:00", "check", true));

        HarnessPrefs reloaded = new HarnessPrefs(file);
        assertSame(HarnessTheme.LIGHT, reloaded.theme());
        assertEquals(Appearance.LIGHT, reloaded.appearance());
        assertEquals(16, reloaded.chatFontSize());
        assertEquals(AccessMode.READ_ONLY, reloaded.accessMode());
        assertEquals(PresetMode.CREATIVE, reloaded.presetMode());
        assertTrue(reloaded.isPinned("s-1"));
        assertEquals(1, reloaded.automations().size());
        assertEquals("每日巡检", reloaded.automations().getFirst().title());
    }

    @Test
    void codexEnsureLoadedDoesNotBlockMainThreadWhenBridgeSnapshotIsPending(@TempDir Path tempDir) {
        CompletableFuture<CodexGameToolHost.Snapshot> pendingSnapshot = new CompletableFuture<>();
        CodexGameToolHost slowHost = new CodexGameToolHost() {
            @Override
            public CompletableFuture<Snapshot> captureSnapshot() {
                return pendingSnapshot;
            }

            @Override
            public CompletableFuture<JsonElement> execute(String callId, String agentId, long worldEpoch,
                                                          String name, JsonObject arguments) {
                return CompletableFuture.failedFuture(new UnsupportedOperationException());
            }

            @Override
            public void cancelCall(String callId) {
            }

            @Override
            public void releaseAgent(String agentId) {
            }

            @Override
            public String clientReference() {
                return "";
            }
        };

        try (CodexAgentBackend backend = new CodexAgentBackend(
                tempDir.resolve("codex"), tempDir.resolve("workspace"), slowHost, Runnable::run)) {
            long startMs = System.currentTimeMillis();
            backend.ensureLoaded();
            long elapsedMs = System.currentTimeMillis() - startMs;
            assertTrue(elapsedMs < 500L, "ensureLoaded() must not block UI thread waiting on bridge snapshot, took " + elapsedMs + "ms");
            assertFalse(backend.toolNames().isEmpty(), "Local tools must be immediately available before bridge snapshot completes");
        } finally {
            pendingSnapshot.cancel(true);
        }
    }
}
