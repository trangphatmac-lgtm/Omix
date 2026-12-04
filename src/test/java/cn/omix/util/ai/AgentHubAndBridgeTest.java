package cn.omix.util.ai;

import cn.omix.util.ai.agent.AgentBackendType;
import cn.omix.util.ai.agent.AgentFrontendType;
import cn.omix.util.ai.agent.AgentHub;
import cn.omix.util.ai.agent.AgentMessage;
import cn.omix.util.ai.agent.HarnessAgentBackend;
import cn.omix.util.ai.codex.CodexAgentBackend;
import cn.omix.util.ai.codex.CodexApiModel;
import cn.omix.util.ai.codex.CodexApiProtocol;
import cn.omix.util.ai.codex.CodexApiProviderConfig;
import cn.omix.util.ai.codex.CodexGameToolHost;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AgentHubAndBridgeTest {

    @Test
    void agentHubPersistsSelectionAndBridgeRoutesCodexTurnsAndSwitchers(@TempDir Path tempDir) throws Exception {
        HttpServer llmServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        llmServer.setExecutor(Executors.newCachedThreadPool());
        llmServer.createContext("/v1/chat/completions", ex -> {
            String reply = """
                    {
                      "choices": [{
                        "message": {
                          "role": "assistant",
                          "reasoning_content": "Thinking cleanly.",
                          "content": "Codex reply via bridge!"
                        }
                      }]
                    }
                    """;
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = ex.getResponseBody()) { out.write(bytes); }
        });
        llmServer.start();

        Path codexDir = tempDir.resolve("codex");
        Path workspaceDir = tempDir.resolve("workspace");
        Path aiRoot = tempDir.resolve("ai");

        CodexAgentBackend codex = new CodexAgentBackend(codexDir, workspaceDir, CodexGameToolHost.NONE, Runnable::run);
        CodexApiProviderConfig cfg = new CodexApiProviderConfig();
        cfg.enabled(true);
        cfg.protocol(CodexApiProtocol.OPENAI_CHAT);
        cfg.baseUrl("http://127.0.0.1:" + llmServer.getAddress().getPort() + "/v1");
        cfg.apiKey("test-key");
        cfg.selectedModel("gpt-mock");
        cfg.models(List.of(new CodexApiModel("gpt-mock", "GPT Mock", 128000)));
        codex.saveProviderConfig(cfg);

        HarnessAgentBackend harness = new HarnessAgentBackend(stoppedEndpoint());

        AtomicReference<AgentFrontendType> openedFrontend = new AtomicReference<>();
        AgentHub hub = new AgentHub(aiRoot, codex, harness);
        hub.setFrontendOpener(openedFrontend::set);

        var sessions = new GameToolSessions(Runnable::run, () -> 1, new GameToolSessions.Tools() {
            @Override public CompletableFuture<JsonElement> execute(String name, JsonObject args) {
                return CompletableFuture.completedFuture(new JsonPrimitive("ok"));
            }
            @Override public void reset() {}
        });

        try (AiBridgeServer server = new AiBridgeServer(
                sessions,
                () -> CompletableFuture.completedFuture(new JsonObject()),
                () -> "ref"
        )) {
            server.setAgentDelegate(hub);
            HttpClient http = HttpClient.newHttpClient();

            HttpResponse<String> stateRes = http.send(
                    HttpRequest.newBuilder(URI.create(server.endpoint() + "/v2/agent/state"))
                            .header("Authorization", "Bearer " + server.token())
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, stateRes.statusCode());
            JsonObject stateJson = JsonParser.parseString(stateRes.body()).getAsJsonObject();
            assertEquals("harness", stateJson.get("activeBackend").getAsString());
            assertEquals("harness", stateJson.get("activeFrontend").getAsString());

            HttpResponse<String> swBackend = http.send(
                    HttpRequest.newBuilder(URI.create(server.endpoint() + "/v2/agent/backend"))
                            .header("Authorization", "Bearer " + server.token())
                            .POST(HttpRequest.BodyPublishers.ofString("{\"backend\":\"codex\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, swBackend.statusCode());
            assertEquals(AgentBackendType.CODEX, hub.activeBackendType());

            HttpResponse<String> swFrontend = http.send(
                    HttpRequest.newBuilder(URI.create(server.endpoint() + "/v2/agent/frontend"))
                            .header("Authorization", "Bearer " + server.token())
                            .POST(HttpRequest.BodyPublishers.ofString("{\"frontend\":\"zcode\",\"open\":true}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, swFrontend.statusCode());
            assertEquals(AgentFrontendType.ZCODE, hub.activeFrontendType());
            assertEquals(AgentFrontendType.ZCODE, openedFrontend.get());

            AgentHub reloaded = new AgentHub(aiRoot, codex, harness);
            assertEquals(AgentBackendType.CODEX, reloaded.activeBackendType());
            assertEquals(AgentFrontendType.ZCODE, reloaded.activeFrontendType());

            HttpResponse<String> selRes = http.send(
                    HttpRequest.newBuilder(URI.create(server.endpoint() + "/v2/agent/codex/select-model"))
                            .header("Authorization", "Bearer " + server.token())
                            .POST(HttpRequest.BodyPublishers.ofString("{\"model\":\"gpt-mock\",\"effort\":\"xhigh\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, selRes.statusCode());
            assertEquals("xhigh", codex.effort());

            HttpResponse<String> turnRes = http.send(
                    HttpRequest.newBuilder(URI.create(server.endpoint() + "/v2/agent/codex/turns"))
                            .header("Authorization", "Bearer " + server.token())
                            .POST(HttpRequest.BodyPublishers.ofString("{\"sessionId\":\"ext-1\",\"text\":\"hi codex\",\"model\":\"gpt-mock\",\"effort\":\"xhigh\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, turnRes.statusCode());
            List<String> eventTypes = new ArrayList<>();
            StringBuilder streamedText = new StringBuilder();
            for (String line : turnRes.body().split("\n")) {
                if (line.isBlank()) continue;
                JsonObject ev = JsonParser.parseString(line).getAsJsonObject();
                String type = ev.get("type").getAsString();
                eventTypes.add(type);
                if ("text_delta".equals(type)) streamedText.append(ev.get("delta").getAsString());
            }
            assertTrue(eventTypes.contains("turn_started"));
            assertTrue(eventTypes.contains("thinking_delta"));
            assertTrue(eventTypes.contains("text_delta"));
            assertTrue(eventTypes.contains("done"));
            assertEquals("Codex reply via bridge!", streamedText.toString());
        } finally {
            hub.close();
            llmServer.stop(0);
        }
    }

    @Test
    void harnessAgentBackendDrivesHttpAndSseEndToEnd() throws Exception {
        List<String> archived = new CopyOnWriteArrayList<>();
        AtomicReference<String> renamedTitle = new AtomicReference<>("Initial");
        AtomicReference<String> lastPrompt = new AtomicReference<>();
        AtomicReference<String> lastPromptEffort = new AtomicReference<>();
        AtomicReference<String> lastModelEffort = new AtomicReference<>();
        CountDownLatch promptReceived = new CountDownLatch(1);
        CountDownLatch sseConnected = new CountDownLatch(1);

        HttpServer mockHarness = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        mockHarness.setExecutor(Executors.newCachedThreadPool());
        mockHarness.createContext("/omix-agent/v1", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer test-bridge-token".equals(auth)) {
                ex.sendResponseHeaders(403, -1);
                ex.close();
                return;
            }
            String sub = ex.getRequestURI().getPath().substring("/omix-agent/v1".length());
            String method = ex.getRequestMethod();
            if ("GET".equals(method) && "/status".equals(sub)) {
                sendJson(ex, """
                        {
                          "ok": true,
                          "tools": ["script_list", "getplayerstate"],
                          "catalog": {
                            "default": {"provider": "deepseek", "model": "deepseek-reasoner", "reasoningEffort": "high"},
                            "groups": [{
                              "id": "deepseek",
                              "name": "DeepSeek",
                              "models": [{
                                "id": "deepseek-reasoner",
                                "name": "DeepSeek Reasoner",
                                "reasoning": {
                                  "defaultEffort": "high",
                                  "efforts": [
                                    {"id": "low", "name": "Low"},
                                    {"id": "high", "name": "High"}
                                  ]
                                }
                              }]
                            }]
                          }
                        }
                        """);
                return;
            }
            if ("GET".equals(method) && "/sessions".equals(sub)) {
                String arch = archived.contains("h-1") ? "true" : "false";
                sendJson(ex, "{\"ok\":true,\"sessions\":[{\"id\":\"h-1\",\"title\":\"" + renamedTitle.get()
                        + "\",\"updatedAt\":1700000000000,\"archived\":" + arch + ",\"running\":false}]}");
                return;
            }
            if ("POST".equals(method) && "/sessions".equals(sub)) {
                sendJson(ex, "{\"ok\":true,\"sessionId\":\"h-1\"}");
                return;
            }
            if ("GET".equals(method) && "/sessions/h-1/stream".equals(sub)) {
                ex.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
                ex.sendResponseHeaders(200, 0);
                OutputStream out = ex.getResponseBody();
                writeSse(out, "{\"type\":\"snapshot\",\"running\":false,\"messages\":[]}");
                sseConnected.countDown();
                try {
                    if (promptReceived.await(5, TimeUnit.SECONDS)) {
                        writeSse(out, "{\"type\":\"turn_start\"}");
                        writeSse(out, "{\"type\":\"thinking_delta\",\"delta\":\"Checking game...\"}");
                        writeSse(out, "{\"type\":\"tool_call\",\"callId\":\"tc1\",\"name\":\"script_list\",\"arguments\":\"{}\"}");
                        writeSse(out, "{\"type\":\"tool_result\",\"callId\":\"tc1\",\"name\":\"script_list\",\"arguments\":\"{}\",\"result\":\"[\\\"Combat.java\\\"]\",\"isError\":false}");
                        writeSse(out, "{\"type\":\"text_delta\",\"delta\":\"All clear.\"}");
                        writeSse(out, "{\"type\":\"turn_end\"}");
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    try { out.close(); } catch (IOException ignored) {}
                }
                return;
            }
            if ("POST".equals(method) && "/sessions/h-1/prompt".equals(sub)) {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                JsonObject parsed = JsonParser.parseString(body).getAsJsonObject();
                lastPrompt.set(parsed.get("text").getAsString());
                if (parsed.has("reasoningEffort")) {
                    lastPromptEffort.set(parsed.get("reasoningEffort").getAsString());
                }
                sendJson(ex, "{\"ok\":true}");
                promptReceived.countDown();
                return;
            }
            if ("POST".equals(method) && "/sessions/h-1/rename".equals(sub)) {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                renamedTitle.set(JsonParser.parseString(body).getAsJsonObject().get("title").getAsString());
                sendJson(ex, "{\"ok\":true}");
                return;
            }
            if ("POST".equals(method) && "/sessions/h-1/archive".equals(sub)) {
                archived.add("h-1");
                sendJson(ex, "{\"ok\":true}");
                return;
            }
            if ("POST".equals(method) && "/sessions/h-1/unarchive".equals(sub)) {
                archived.remove("h-1");
                sendJson(ex, "{\"ok\":true}");
                return;
            }
            if ("POST".equals(method) && "/sessions/h-1/cancel".equals(sub)) {
                sendJson(ex, "{\"ok\":true}");
                return;
            }
            if ("POST".equals(method) && "/model".equals(sub)) {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                JsonObject parsed = JsonParser.parseString(body).getAsJsonObject();
                if (parsed.has("reasoningEffort")) {
                    lastModelEffort.set(parsed.get("reasoningEffort").getAsString());
                }
                sendJson(ex, "{\"ok\":true}");
                return;
            }
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        mockHarness.start();

        URI origin = URI.create("http://127.0.0.1:" + mockHarness.getAddress().getPort() + "/");
        HarnessAgentBackend backend = new HarnessAgentBackend(new HarnessAgentBackend.EndpointProvider() {
            @Override public HarnessRuntime.State runtimeState() { return HarnessRuntime.State.READY; }
            @Override public String progressTask() { return "Ready"; }
            @Override public Throwable runtimeFailure() { return null; }
            @Override public URI origin() { return origin; }
            @Override public String bearerToken() { return "test-bridge-token"; }
            @Override public CompletableFuture<URI> startAsync() { return CompletableFuture.completedFuture(origin); }
            @Override public CompletableFuture<URI> restartAsync() { return CompletableFuture.completedFuture(origin); }
        });

        try {
            backend.refresh();
            long deadline = System.currentTimeMillis() + 3000;
            while (backend.models().isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertEquals("deepseek/deepseek-reasoner", backend.selectedModelKey());
            assertEquals(List.of("low", "high"), backend.supportedEfforts());
            assertEquals("high", backend.effort());
            assertEquals(2, backend.toolNames().size());

            backend.setEffort("low");
            assertEquals("low", backend.effort());
            backend.setEffort("high");
            assertEquals("high", backend.effort());

            backend.openSession("h-1");
            assertTrue(sseConnected.await(3, TimeUnit.SECONDS));

            backend.send("check scripts");
            deadline = System.currentTimeMillis() + 5000;
            String notice = null;
            while ((notice = backend.pollFinishedNotice()) == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertNotNull(notice);
            assertEquals("check scripts", lastPrompt.get());
            assertEquals("high", lastPromptEffort.get());
            assertEquals("high", lastModelEffort.get());

            List<AgentMessage> msgs = backend.messages();
            assertTrue(msgs.stream().anyMatch(m -> m.role() == AgentMessage.Role.USER && "check scripts".equals(m.text())));
            assertTrue(msgs.stream().anyMatch(m -> m.role() == AgentMessage.Role.THINKING && m.text().contains("Checking game")));
            assertTrue(msgs.stream().anyMatch(m -> m.role() == AgentMessage.Role.CALL && "script_list".equals(m.callName()) && m.callResult() != null));
            assertTrue(msgs.stream().anyMatch(m -> m.role() == AgentMessage.Role.ASSISTANT && "All clear.".equals(m.text())));

            backend.renameSession("h-1", "Renamed Session");
            deadline = System.currentTimeMillis() + 3000;
            while (!"Renamed Session".equals(renamedTitle.get()) && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertEquals("Renamed Session", renamedTitle.get());

            backend.archiveSession("h-1");
            deadline = System.currentTimeMillis() + 3000;
            while (!archived.contains("h-1") && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertTrue(archived.contains("h-1"));

            backend.unarchiveSession("h-1");
            deadline = System.currentTimeMillis() + 3000;
            while (archived.contains("h-1") && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertFalse(archived.contains("h-1"));
        } finally {
            backend.close();
            mockHarness.stop(0);
        }
    }

    private static HarnessAgentBackend.EndpointProvider stoppedEndpoint() {
        return new HarnessAgentBackend.EndpointProvider() {
            @Override public HarnessRuntime.State runtimeState() { return HarnessRuntime.State.STOPPED; }
            @Override public String progressTask() { return "Stopped"; }
            @Override public Throwable runtimeFailure() { return null; }
            @Override public URI origin() { return null; }
            @Override public String bearerToken() { return ""; }
            @Override public CompletableFuture<URI> startAsync() { return CompletableFuture.failedFuture(new IllegalStateException("stopped")); }
            @Override public CompletableFuture<URI> restartAsync() { return CompletableFuture.failedFuture(new IllegalStateException("stopped")); }
        };
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange ex, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = ex.getResponseBody()) { out.write(bytes); }
    }

    private static void writeSse(OutputStream out, String json) throws IOException {
        out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
