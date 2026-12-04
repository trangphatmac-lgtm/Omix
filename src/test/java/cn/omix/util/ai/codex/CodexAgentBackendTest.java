package cn.omix.util.ai.codex;

import cn.omix.util.ai.agent.AgentBackendState;
import cn.omix.util.ai.agent.AgentMessage;
import cn.omix.util.ai.agent.AgentTurnListener;
import cn.omix.util.llm.LlmConfigManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class CodexAgentBackendTest {

    @Test
    void accountParsesBothFormatsAndEncryptsOnDisk(@TempDir Path dir) {
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"email\":\"pilot@example.com\",\"exp\":1900000000,\"https://api.openai.com/auth\":{\"chatgpt_plan_type\":\"pro\"}}"
                        .getBytes(StandardCharsets.UTF_8));
        String jwt = "eyJhbGciOiJub25lIn0." + payload + ".sig";

        String authJson = "{\"tokens\":{\"access_token\":\"" + jwt + "\",\"refresh_token\":\"rt_secret_123\",\"id_token\":\"id_tok\",\"account_id\":\"acc_1\"}}";
        CodexAccount fromAuth = CodexAccount.parse(authJson);
        assertNotNull(fromAuth);
        assertEquals("pilot@example.com", fromAuth.email());
        assertEquals("pro", fromAuth.plan());
        assertEquals("acc_1", fromAuth.accountId());

        JsonObject persisted = fromAuth.toJson();
        assertFalse(persisted.get("access_token").getAsString().contains(jwt), "access_token must be encrypted");
        assertFalse(persisted.get("refresh_token").getAsString().contains("rt_secret_123"), "refresh_token must be encrypted");
        CodexAccount restored = CodexAccount.fromJson(persisted);
        assertNotNull(restored);
        assertEquals(jwt, restored.accessToken());
        assertEquals("rt_secret_123", restored.refreshToken());

        String sub2api = "{\"accounts\":[{\"platform\":\"openai\",\"credentials\":{\"access_token\":\"" + jwt
                + "\",\"refresh_token\":\"rt_2\",\"chatgpt_account_id\":\"acc_2\",\"client_id\":\"cid_2\",\"email\":\"sub@example.com\",\"plan_type\":\"team\"}}]}";
        CodexAccount fromSub = CodexAccount.parse(sub2api);
        assertNotNull(fromSub);
        assertEquals("sub@example.com", fromSub.email());
        assertEquals("team", fromSub.plan());
        assertEquals("cid_2", fromSub.clientId());
    }

    @Test
    void devToolsExposeJavaScriptAndGameToolsWithoutLua(@TempDir Path dir) throws Exception {
        Path workspace = dir.resolve("Workspace");
        Files.createDirectories(workspace);
        AtomicReference<String> calledName = new AtomicReference<>();
        AtomicReference<Long> calledEpoch = new AtomicReference<>();

        CodexGameToolHost host = new CodexGameToolHost() {
            @Override
            public CompletableFuture<Snapshot> captureSnapshot() {
                JsonArray tools = new JsonArray();
                tools.add(openAiTool("script_status", "List Java scripts"));
                tools.add(openAiTool("script_write", "Write Java script"));
                tools.add(openAiTool("getinventory", "Inspect inventory"));
                tools.add(openAiTool("custom_demo", "Dynamic Java script tool"));
                return CompletableFuture.completedFuture(new Snapshot(7L, tools, "World: overworld", "Tool context"));
            }

            @Override
            public CompletableFuture<JsonElement> execute(String callId, String agentId, long worldEpoch,
                                                          String name, JsonObject arguments) {
                calledName.set(name);
                calledEpoch.set(worldEpoch);
                return CompletableFuture.completedFuture(new JsonPrimitive("java-script-ok:" + arguments.get("id").getAsString()));
            }

            @Override
            public void cancelCall(String callId) {
            }

            @Override
            public void releaseAgent(String agentId) {
            }

            @Override
            public String clientReference() {
                return "Omix client ref";
            }
        };

        CodexDevTools tools = new CodexDevTools(workspace, host);
        CodexDevTools.ToolSnapshot snapshot = tools.captureSnapshot();
        assertTrue(snapshot.toolNames().contains("read_file"));
        assertTrue(snapshot.toolNames().contains("write_file"));
        assertTrue(snapshot.toolNames().contains("run_command"));
        assertTrue(snapshot.toolNames().contains("update_plan"));
        assertTrue(snapshot.toolNames().contains("script_status"));
        assertTrue(snapshot.toolNames().contains("script_write"));
        assertTrue(snapshot.toolNames().contains("getinventory"));
        assertTrue(snapshot.toolNames().contains("custom_demo"));
        assertFalse(snapshot.toolNames().contains("run_lua"));
        assertFalse(snapshot.toolNames().contains("probe_lua"));
        assertFalse(snapshot.toolNames().contains("verify_lua"));

        JsonObject writeArgs = new JsonObject();
        writeArgs.addProperty("path", "hello.txt");
        writeArgs.addProperty("content", "alpha beta");
        assertTrue(tools.execute("agent-1", 7L, "write_file", writeArgs).contains("已写入"));

        JsonObject editArgs = new JsonObject();
        editArgs.addProperty("path", "hello.txt");
        editArgs.addProperty("old_string", "beta");
        editArgs.addProperty("new_string", "gamma");
        assertTrue(tools.execute("agent-1", 7L, "edit_file", editArgs).contains("替换 1 处"));

        JsonObject readArgs = new JsonObject();
        readArgs.addProperty("path", "hello.txt");
        assertTrue(tools.execute("agent-1", 7L, "read_file", readArgs).contains("alpha gamma"));

        JsonObject scriptArgs = new JsonObject();
        scriptArgs.addProperty("id", "SpeedDemo");
        assertEquals("java-script-ok:SpeedDemo", tools.execute("agent-1", 7L, "script_write", scriptArgs));
        assertEquals("script_write", calledName.get());
        assertEquals(7L, calledEpoch.get());
    }

    @Test
    void oauthChannelStreamsThinkingToolCallsRefreshAndExternalTurn(@TempDir Path dir) throws Exception {
        AtomicInteger responsesCalls = new AtomicInteger();
        AtomicInteger refreshCalls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        server.createContext("/oauth/token", ex -> {
            refreshCalls.incrementAndGet();
            byte[] body = "{\"access_token\":\"fresh_access_tok\",\"refresh_token\":\"fresh_rt\"}"
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/codex/responses", ex -> {
            int n = responsesCalls.incrementAndGet();
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (n == 1) {
                assertEquals("Bearer old_access_tok", auth);
                byte[] err = "{\"message\":\"expired\"}".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(401, err.length);
                ex.getResponseBody().write(err);
                ex.close();
                return;
            }
            assertEquals("Bearer fresh_access_tok", auth);
            ex.getResponseHeaders().set("Content-Type", "text/event-stream");
            ex.getResponseHeaders().set("x-codex-plan-type", "plus");
            ex.getResponseHeaders().set("x-codex-primary-used-percent", "42");
            ex.getResponseHeaders().set("x-codex-primary-window-minutes", "300");
            String sse;
            if (n == 2) {
                sse = """
                        data: {"type":"response.reasoning_summary_part.added"}
                        data: {"type":"response.reasoning_summary_text.delta","delta":"Checking workspace"}
                        data: {"type":"response.output_item.done","item":{"type":"reasoning"}}
                        data: {"type":"response.output_item.done","item":{"type":"function_call","call_id":"c1","name":"write_file","arguments":"{\\"path\\":\\"out.txt\\",\\"content\\":\\"done\\"}"}}
                        data: {"type":"response.completed"}
                        data: [DONE]
                        """;
            } else {
                sse = """
                        data: {"type":"response.output_text.delta","delta":"All "}
                        data: {"type":"response.output_text.delta","delta":"set!"}
                        data: {"type":"response.completed"}
                        data: [DONE]
                        """;
            }
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            Path codexDir = dir.resolve("codex");
            Path workspace = dir.resolve("Workspace");
            Files.createDirectories(workspace);

            CodexAgentBackend backend = new CodexAgentBackend(
                    codexDir, workspace, CodexGameToolHost.NONE,
                    () -> HttpClient.newHttpClient(), Runnable::run,
                    URI.create("http://127.0.0.1:" + port + "/codex/responses"),
                    URI.create("http://127.0.0.1:" + port + "/oauth/token")
            );
            backend.importFromText("{\"tokens\":{\"access_token\":\"old_access_tok\",\"refresh_token\":\"old_rt\"}}");
            assertEquals(AgentBackendState.IDLE, backend.state());

            CountDownLatch done = new CountDownLatch(1);
            List<String> events = new ArrayList<>();
            backend.runExternalTurn("harness-sess-1", "create out.txt", null, null, new AgentTurnListener() {
                @Override public void onThinkingDelta(String delta) { events.add("think:" + delta); }
                @Override public void onToolCall(String id, String name, String args) { events.add("call:" + name); }
                @Override public void onToolResult(String id, String name, String args, String result, boolean err) { events.add("res:" + name + ":" + err); }
                @Override public void onTextDelta(String delta) { events.add("text:" + delta); }
                @Override public void onComplete(boolean cancelled, String err) { events.add("done:" + cancelled + ":" + err); done.countDown(); }
            });

            assertTrue(done.await(10, TimeUnit.SECONDS));
            assertEquals(1, refreshCalls.get());
            assertEquals("done", Files.readString(workspace.resolve("out.txt")));
            assertEquals(42, backend.usage().primaryUsedPercent());
            assertTrue(events.contains("think:Checking workspace"));
            assertTrue(events.contains("call:write_file"));
            assertTrue(events.contains("res:write_file:false"));
            assertTrue(events.contains("text:All "));
            assertTrue(events.contains("text:set!"));
            assertTrue(events.contains("done:false:null"));

            // Verify JSONL session persistence + archive/unarchive
            assertFalse(backend.sessions().isEmpty());
            String sid = backend.currentSessionId();
            backend.renameSession(sid, "My Codex Task");
            assertEquals("My Codex Task", backend.sessions().getFirst().title());
            assertTrue(backend.archiveSession(sid).startsWith("已归档"));
            assertEquals(1, backend.archivedSessions().size());
            assertTrue(backend.unarchiveSession(sid).startsWith("已恢复"));
            backend.openSession(sid);
            assertTrue(backend.messages().stream().anyMatch(m -> m.role() == AgentMessage.Role.ASSISTANT && m.text().equals("All set!")));
            backend.close();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void genericApiChannelRunsToolLoopAndImportsFromUnifiedConfig(@TempDir Path dir) throws Exception {
        AtomicInteger callCount = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        server.createContext("/v1/chat/completions", ex -> {
            int n = callCount.incrementAndGet();
            String resp = n == 1
                    ? "{\"choices\":[{\"message\":{\"content\":\"\",\"reasoning_content\":\"Plan first\",\"tool_calls\":[{\"id\":\"tc_1\",\"type\":\"function\",\"function\":{\"name\":\"update_plan\",\"arguments\":\"{\\\"plan\\\":[{\\\"step\\\":\\\"check\\\",\\\"status\\\":\\\"completed\\\"}]}\"}}]}}]}"
                    : "{\"choices\":[{\"message\":{\"content\":\"Generic API complete\"}}]}";
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            Path aiHome = dir.resolve("home");
            LlmConfigManager unified = new LlmConfigManager(aiHome, Map.<String, String>of()::get);
            unified.addOrUpdateProvider("local-test", "http://127.0.0.1:" + port + "/v1",
                    cn.omix.util.llm.LlmProtocol.OPENAI_COMPLETIONS, List.of("test-model"));
            unified.setApiKey("local-test", "sk-test-secret-key");

            CodexAgentBackend backend = new CodexAgentBackend(
                    dir.resolve("codex"), dir.resolve("Workspace"), CodexGameToolHost.NONE,
                    () -> HttpClient.newHttpClient(), Runnable::run,
                    URI.create("http://127.0.0.1:" + port + "/unused"),
                    URI.create("http://127.0.0.1:" + port + "/unused")
            );
            assertEquals("local-test", backend.importProviderFromUnified(unified, "local-test").orElseThrow());
            assertTrue(backend.genericConfigured());

            // Verify API key is encrypted on disk
            String rawSaved = Files.readString(backend.providerConfigFile());
            assertFalse(rawSaved.contains("sk-test-secret-key"), "API key must be encrypted on disk");

            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<String> planArg = new AtomicReference<>();
            backend.runExternalTurn("generic-1", "plan it", null, null, new AgentTurnListener() {
                @Override public void onPlanUpdate(String json) { planArg.set(json); }
                @Override public void onComplete(boolean cancelled, String err) { done.countDown(); }
            });
            assertTrue(done.await(10, TimeUnit.SECONDS));
            assertNotNull(planArg.get());
            assertTrue(backend.messages().stream().anyMatch(m -> m.role() == AgentMessage.Role.ASSISTANT
                    && m.text().equals("Generic API complete")));
            backend.close();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void genericApiClientSendsReasoningEffortAcrossAllProtocolsWith400Fallback() throws Exception {
        List<JsonObject> captured = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        server.createContext("/v1/chat/completions", ex -> {
            JsonObject req = JsonParser.parseString(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            captured.add(req);
            // Simulate a provider rejecting xhigh on chat/completions, forcing fallback to high
            if (req.has("reasoning_effort") && "xhigh".equals(req.get("reasoning_effort").getAsString())) {
                byte[] err = "{\"error\":{\"message\":\"Invalid reasoning_effort value: xhigh\"}}"
                        .getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json");
                ex.sendResponseHeaders(400, err.length);
                ex.getResponseBody().write(err);
                ex.close();
                return;
            }
            byte[] ok = "{\"choices\":[{\"message\":{\"content\":\"chat-ok\"}}]}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, ok.length);
            ex.getResponseBody().write(ok);
            ex.close();
        });
        server.createContext("/v1/responses", ex -> {
            JsonObject req = JsonParser.parseString(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            captured.add(req);
            byte[] ok = "{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"resp-ok\"}]}]}"
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, ok.length);
            ex.getResponseBody().write(ok);
            ex.close();
        });
        server.createContext("/v1/messages", ex -> {
            JsonObject req = JsonParser.parseString(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            captured.add(req);
            byte[] ok = "{\"content\":[{\"type\":\"text\",\"text\":\"anth-ok\"}]}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, ok.length);
            ex.getResponseBody().write(ok);
            ex.close();
        });
        server.createContext("/v1beta/models/", ex -> {
            JsonObject req = JsonParser.parseString(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            captured.add(req);
            byte[] ok = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"gem-ok\"}]}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, ok.length);
            ex.getResponseBody().write(ok);
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            HttpClient http = HttpClient.newHttpClient();
            List<CodexApiMessage> history = List.of(CodexApiMessage.user("hi"));

            // 1. OpenAI Chat: max -> xhigh -> 400 fallback to high
            CodexApiProviderConfig chat = new CodexApiProviderConfig();
            chat.protocol(CodexApiProtocol.OPENAI_CHAT);
            chat.baseUrl("http://127.0.0.1:" + port + "/v1");
            chat.apiKey("k");
            chat.selectedModel("o3-mini");
            chat.effort("max");
            assertEquals("chat-ok", CodexApiProviderClient.complete(http, chat, "", history, new JsonArray()).text());
            assertEquals("xhigh", captured.get(0).get("reasoning_effort").getAsString());
            assertEquals("high", captured.get(1).get("reasoning_effort").getAsString());

            // 2. OpenAI Responses: sends reasoning.effort + summary
            captured.clear();
            CodexApiProviderConfig resp = new CodexApiProviderConfig();
            resp.protocol(CodexApiProtocol.OPENAI_RESPONSES);
            resp.baseUrl("http://127.0.0.1:" + port + "/v1");
            resp.apiKey("k");
            resp.selectedModel("gpt-5.4");
            resp.effort("xhigh");
            assertEquals("resp-ok", CodexApiProviderClient.complete(http, resp, "", history, new JsonArray()).text());
            assertEquals("xhigh", captured.get(0).getAsJsonObject("reasoning").get("effort").getAsString());
            assertEquals("auto", captured.get(0).getAsJsonObject("reasoning").get("summary").getAsString());

            // 3. Anthropic Messages (Claude): thinking.budget_tokens + bumped max_tokens
            captured.clear();
            CodexApiProviderConfig claude = new CodexApiProviderConfig();
            claude.protocol(CodexApiProtocol.ANTHROPIC_MESSAGES);
            claude.baseUrl("http://127.0.0.1:" + port + "/v1");
            claude.apiKey("k");
            claude.selectedModel("claude-sonnet-4-5");
            claude.effort("high");
            assertEquals("anth-ok", CodexApiProviderClient.complete(http, claude, "", history, new JsonArray()).text());
            assertEquals(16384, captured.get(0).getAsJsonObject("thinking").get("budget_tokens").getAsInt());
            assertTrue(captured.get(0).get("max_tokens").getAsInt() > 16384);

            // 4. Anthropic Messages (DeepSeek): thinking.enabled + output_config.effort
            captured.clear();
            CodexApiProviderConfig ds = new CodexApiProviderConfig();
            ds.protocol(CodexApiProtocol.ANTHROPIC_MESSAGES);
            ds.baseUrl("http://127.0.0.1:" + port + "/v1");
            ds.apiKey("k");
            ds.selectedModel("deepseek-reasoner");
            ds.effort("max");
            assertEquals("anth-ok", CodexApiProviderClient.complete(http, ds, "", history, new JsonArray()).text());
            assertEquals("enabled", captured.get(0).getAsJsonObject("thinking").get("type").getAsString());
            assertEquals("max", captured.get(0).getAsJsonObject("output_config").get("effort").getAsString());

            // 5. Gemini 2.5 & Gemini 3: thinkingBudget & thinkingLevel
            captured.clear();
            CodexApiProviderConfig g25 = new CodexApiProviderConfig();
            g25.protocol(CodexApiProtocol.GEMINI);
            g25.baseUrl("http://127.0.0.1:" + port + "/v1beta");
            g25.apiKey("k");
            g25.selectedModel("gemini-2.5-pro");
            g25.effort("high");
            assertEquals("gem-ok", CodexApiProviderClient.complete(http, g25, "", history, new JsonArray()).text());
            assertEquals(16384, captured.get(0).getAsJsonObject("generationConfig")
                    .getAsJsonObject("thinkingConfig").get("thinkingBudget").getAsInt());

            captured.clear();
            CodexApiProviderConfig g3 = new CodexApiProviderConfig();
            g3.protocol(CodexApiProtocol.GEMINI);
            g3.baseUrl("http://127.0.0.1:" + port + "/v1beta");
            g3.apiKey("k");
            g3.selectedModel("gemini-3-pro-preview");
            g3.effort("low");
            assertEquals("gem-ok", CodexApiProviderClient.complete(http, g3, "", history, new JsonArray()).text());
            assertEquals("LOW", captured.get(0).getAsJsonObject("generationConfig")
                    .getAsJsonObject("thinkingConfig").get("thinkingLevel").getAsString());
        } finally {
            server.stop(0);
        }
    }

    private static JsonObject openAiTool(String name, String description) {
        JsonObject fn = new JsonObject();
        fn.addProperty("name", name);
        fn.addProperty("description", description);
        JsonObject params = new JsonObject();
        params.addProperty("type", "object");
        params.add("properties", new JsonObject());
        fn.add("parameters", params);
        JsonObject wrap = new JsonObject();
        wrap.addProperty("type", "function");
        wrap.add("function", fn);
        return wrap;
    }
}
