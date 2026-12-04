package cn.omix.util.ai.agent;

import cn.omix.Client;
import cn.omix.util.ai.HarnessRuntime;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * {@link AgentBackend} backed by the local DeepSeek Harness Node.js runtime via the
 * {@code omix-agent-router} Cordis plugin's bearer-authenticated {@code /omix-agent/v1/*} HTTP + SSE API.
 * Allows Codex GUI and ZCode GUI to drive DeepSeek Harness natively without CEF.
 */
public final class HarnessAgentBackend implements AgentBackend {
    public interface EndpointProvider {
        HarnessRuntime.State runtimeState();

        String progressTask();

        Throwable runtimeFailure();

        URI origin();

        String bearerToken();

        CompletableFuture<URI> startAsync();

        CompletableFuture<URI> restartAsync();
    }

    private final EndpointProvider endpoints;
    private final HttpClient http;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Omix-Harness-Backend");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean started;
    private volatile boolean refreshing;
    private volatile long lastRefreshAt;
    private volatile String lastError;

    private volatile List<AgentModelOption> models = List.of();
    private volatile String selectedProvider = "";
    private volatile String selectedModelId = "";
    private volatile String selectedEffort = "";
    private volatile List<String> toolNames = List.of();

    private volatile List<AgentSessionInfo> sessions = List.of();
    private volatile List<AgentSessionInfo> archivedSessions = List.of();
    private volatile String currentSessionId;
    private volatile List<AgentMessage> messages = new ArrayList<>();
    private final Map<String, Boolean> runningBySession = new ConcurrentHashMap<>();
    private volatile String finishedNotice;
    private volatile String pendingOptimisticSessionId;
    private volatile String pendingOptimisticUserText;

    // Active SSE stream
    private final AtomicLong streamGeneration = new AtomicLong();
    private volatile Thread streamThread;
    private volatile InputStream activeStreamBody;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile long thinkingStartAt;

    public HarnessAgentBackend(EndpointProvider endpoints) {
        this(endpoints, HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build());
    }

    public HarnessAgentBackend(EndpointProvider endpoints, HttpClient http) {
        this.endpoints = endpoints;
        this.http = http;
    }

    public static EndpointProvider fromRuntime(java.util.function.Supplier<HarnessRuntime> runtimeSupplier,
                                               java.util.function.Supplier<String> tokenSupplier) {
        return new EndpointProvider() {
            @Override
            public HarnessRuntime.State runtimeState() {
                HarnessRuntime rt = runtimeSupplier.get();
                return rt == null ? HarnessRuntime.State.STOPPED : rt.getState();
            }

            @Override
            public String progressTask() {
                HarnessRuntime rt = runtimeSupplier.get();
                return rt == null ? "Waiting for Harness runtime" : rt.getProgress().task();
            }

            @Override
            public Throwable runtimeFailure() {
                HarnessRuntime rt = runtimeSupplier.get();
                return rt == null ? null : rt.getFailure();
            }

            @Override
            public URI origin() {
                HarnessRuntime rt = runtimeSupplier.get();
                if (rt == null || rt.getState() != HarnessRuntime.State.READY) return null;
                try {
                    return rt.getUrl().resolve("/");
                } catch (Exception e) {
                    return null;
                }
            }

            @Override
            public String bearerToken() {
                String token = tokenSupplier.get();
                return token == null ? "" : token;
            }

            @Override
            public CompletableFuture<URI> startAsync() {
                HarnessRuntime rt = runtimeSupplier.get();
                if (rt == null) return CompletableFuture.failedFuture(new IllegalStateException("Harness runtime not initialized"));
                return rt.startAsync();
            }

            @Override
            public CompletableFuture<URI> restartAsync() {
                HarnessRuntime rt = runtimeSupplier.get();
                if (rt == null) return CompletableFuture.failedFuture(new IllegalStateException("Harness runtime not initialized"));
                return rt.restartAsync();
            }
        };
    }

    @Override
    public AgentBackendType type() {
        return AgentBackendType.HARNESS;
    }

    @Override
    public void ensureLoaded() {
        if (closed.get()) return;
        HarnessRuntime.State rtState = endpoints.runtimeState();
        if (!started && rtState == HarnessRuntime.State.STOPPED) {
            started = true;
            endpoints.startAsync().whenComplete((uri, err) -> {
                if (err != null) {
                    lastError = rootMessage(err);
                } else {
                    lastError = null;
                    refresh();
                }
            });
            return;
        }
        if (rtState == HarnessRuntime.State.READY && System.currentTimeMillis() - lastRefreshAt > 4000 && !refreshing) {
            refresh();
        }
    }

    @Override
    public void refresh() {
        if (closed.get() || endpoints.runtimeState() != HarnessRuntime.State.READY) return;
        if (refreshing) return;
        refreshing = true;
        io.execute(() -> {
            try {
                syncStatusAndSessions();
                lastError = null;
                lastRefreshAt = System.currentTimeMillis();
            } catch (Exception e) {
                lastError = rootMessage(e);
            } finally {
                refreshing = false;
            }
        });
    }

    public void restart() {
        closeStream();
        lastError = null;
        started = true;
        endpoints.restartAsync().whenComplete((uri, err) -> {
            if (err != null) lastError = rootMessage(err);
            else refresh();
        });
    }

    @Override
    public AgentBackendState state() {
        ensureLoaded();
        HarnessRuntime.State rt = endpoints.runtimeState();
        if (rt == HarnessRuntime.State.FAILED) return AgentBackendState.FAILED;
        if (rt == HarnessRuntime.State.STOPPED || rt == HarnessRuntime.State.PREPARING || rt == HarnessRuntime.State.STARTING) {
            return AgentBackendState.STARTING;
        }
        if (isThinkingAny()) return AgentBackendState.THINKING;
        if (models.isEmpty() && lastRefreshAt == 0) return AgentBackendState.STARTING;
        if (models.isEmpty()) return AgentBackendState.UNCONFIGURED;
        return AgentBackendState.IDLE;
    }

    @Override
    public String statusDetail() {
        HarnessRuntime.State rt = endpoints.runtimeState();
        if (rt == HarnessRuntime.State.FAILED) {
            Throwable f = endpoints.runtimeFailure();
            return "DeepSeek Harness 启动失败: " + (f == null ? "未知错误" : rootMessage(f));
        }
        if (rt != HarnessRuntime.State.READY) {
            String task = endpoints.progressTask();
            return (task == null || task.isBlank()) ? "正在启动 DeepSeek Harness…" : task;
        }
        if (lastError != null && !lastError.isBlank()) {
            return "Harness 同步提示: " + lastError;
        }
        if (isThinkingCurrent()) return "DeepSeek Harness 正在执行回合…";
        if (models.isEmpty()) return "DeepSeek Harness 已就绪，请用 .ai apikey 或 Models 页面配置模型";
        return "DeepSeek Harness 就绪 · " + selectedModelDisplay();
    }

    @Override
    public String providerName() {
        return selectedProvider == null || selectedProvider.isBlank() ? "DeepSeek Harness" : selectedProvider;
    }

    @Override
    public String providerDetail() {
        HarnessRuntime.State rt = endpoints.runtimeState();
        if (rt != HarnessRuntime.State.READY) return "DeepSeek Harness (" + rt.name() + ")";
        URI origin = endpoints.origin();
        return "DeepSeek Harness · " + (origin == null ? "local" : origin.getAuthority());
    }

    @Override
    public List<AgentModelOption> models() {
        ensureLoaded();
        return models;
    }

    @Override
    public String selectedModelKey() {
        if (selectedModelId == null || selectedModelId.isBlank()) return "";
        return selectedProvider == null || selectedProvider.isBlank()
                ? selectedModelId : selectedProvider + "/" + selectedModelId;
    }

    @Override
    public String selectedModelDisplay() {
        String key = selectedModelKey();
        for (AgentModelOption option : models) {
            if (option.selectionKey().equals(key) || option.id().equals(selectedModelId)) {
                return option.displayName();
            }
        }
        return selectedModelId == null || selectedModelId.isBlank() ? "未选择模型" : selectedModelId;
    }

    @Override
    public void selectModel(String selectionKey) {
        if (selectionKey == null || selectionKey.isBlank()) return;
        AgentModelOption matched = null;
        for (AgentModelOption opt : models) {
            if (opt.selectionKey().equals(selectionKey) || opt.id().equals(selectionKey)) {
                matched = opt;
                break;
            }
        }
        if (matched != null) {
            selectedProvider = matched.provider();
            selectedModelId = matched.id();
            if (matched.efforts().isEmpty()) {
                selectedEffort = "default";
            } else if (selectedEffort == null || !matched.efforts().contains(selectedEffort)) {
                selectedEffort = defaultEffortFor(matched);
            }
        } else {
            int slash = selectionKey.indexOf('/');
            if (slash > 0) {
                selectedProvider = selectionKey.substring(0, slash);
                selectedModelId = selectionKey.substring(slash + 1);
            } else {
                selectedModelId = selectionKey;
            }
        }
        pushModelSelectionAsync();
    }

    @Override
    public List<String> supportedEfforts() {
        AgentModelOption current = currentModelOption();
        if (current != null) {
            return current.efforts().isEmpty() ? List.of("default") : current.efforts();
        }
        return List.of("default");
    }

    @Override
    public String effort() {
        List<String> supported = supportedEfforts();
        if (selectedEffort != null && !selectedEffort.isBlank()) {
            for (String candidate : supported) {
                if (candidate.equalsIgnoreCase(selectedEffort)) return candidate;
            }
        }
        return defaultEffort();
    }

    @Override
    public String defaultEffort() {
        AgentModelOption current = currentModelOption();
        if (current != null) return defaultEffortFor(current);
        return "default";
    }

    private static String defaultEffortFor(AgentModelOption option) {
        if (option == null || option.efforts().isEmpty()) return "default";
        if (option.defaultEffort() != null && !option.defaultEffort().isBlank()) {
            for (String candidate : option.efforts()) {
                if (candidate.equalsIgnoreCase(option.defaultEffort())) return candidate;
            }
        }
        for (String preferred : List.of("high", "medium", "low")) {
            for (String candidate : option.efforts()) {
                if (candidate.equalsIgnoreCase(preferred)) return candidate;
            }
        }
        return option.efforts().getLast();
    }

    @Override
    public void setEffort(String effort) {
        if (effort == null || effort.isBlank()) return;
        List<String> supported = supportedEfforts();
        String normalized = effort;
        for (String candidate : supported) {
            if (candidate.equalsIgnoreCase(effort)) {
                normalized = candidate;
                break;
            }
        }
        selectedEffort = normalized;
        pushModelSelectionAsync();
    }

    private AgentModelOption currentModelOption() {
        String key = selectedModelKey();
        for (AgentModelOption option : models) {
            if (option.selectionKey().equals(key) || option.id().equals(selectedModelId)) return option;
        }
        return null;
    }

    @Override
    public List<String> toolNames() {
        return toolNames;
    }

    @Override
    public List<AgentSessionInfo> sessions() {
        ensureLoaded();
        return sessions;
    }

    @Override
    public List<AgentSessionInfo> archivedSessions() {
        ensureLoaded();
        return archivedSessions;
    }

    @Override
    public String currentSessionId() {
        return currentSessionId;
    }

    @Override
    public boolean isRunningSession(String sessionId) {
        return sessionId != null && Boolean.TRUE.equals(runningBySession.get(sessionId));
    }

    private boolean isThinkingAny() {
        return runningBySession.values().stream().anyMatch(Boolean.TRUE::equals);
    }

    @Override
    public boolean isThinkingCurrent() {
        return isRunningSession(currentSessionId);
    }

    @Override
    public synchronized List<AgentMessage> messages() {
        return List.copyOf(messages);
    }

    @Override
    public void newSession() {
        closeStream();
        synchronized (this) {
            currentSessionId = null;
            pendingOptimisticSessionId = null;
            pendingOptimisticUserText = null;
            messages = new ArrayList<>();
        }
    }

    @Override
    public void openSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return;
        closeStream();
        synchronized (this) {
            currentSessionId = sessionId;
            pendingOptimisticSessionId = null;
            pendingOptimisticUserText = null;
            messages = new ArrayList<>();
        }
        startSessionStream(sessionId);
    }

    @Override
    public void renameSession(String sessionId, String title) {
        if (sessionId == null || sessionId.isBlank() || title == null || title.isBlank()) return;
        io.execute(() -> {
            try {
                JsonObject body = new JsonObject();
                body.addProperty("title", title.strip());
                postJson("/omix-agent/v1/sessions/" + encode(sessionId) + "/rename", body);
                syncStatusAndSessions();
            } catch (Exception e) {
                lastError = rootMessage(e);
            }
        });
    }

    @Override
    public String archiveSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return "归档失败: 会话不存在";
        if (isRunningSession(sessionId)) return "该对话有后台任务进行中，完成后再归档";
        try {
            postJson("/omix-agent/v1/sessions/" + encode(sessionId) + "/archive", new JsonObject());
            if (sessionId.equals(currentSessionId)) newSession();
            refresh();
            return "已归档对话";
        } catch (Exception e) {
            return "归档失败: " + rootMessage(e);
        }
    }

    @Override
    public String unarchiveSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return "恢复失败: 会话不存在";
        try {
            postJson("/omix-agent/v1/sessions/" + encode(sessionId) + "/unarchive", new JsonObject());
            refresh();
            return "已恢复对话";
        } catch (Exception e) {
            return "恢复失败: " + rootMessage(e);
        }
    }

    @Override
    public void send(String text) {
        if (text == null || text.isBlank()) return;
        if (endpoints.runtimeState() != HarnessRuntime.State.READY) {
            ensureLoaded();
            return;
        }
        io.execute(() -> {
            try {
                String sid = currentSessionId;
                if (sid == null || sid.isBlank()) {
                    JsonObject created = postJson("/omix-agent/v1/sessions", new JsonObject());
                    sid = string(created, "sessionId", null);
                    if (sid == null || sid.isBlank()) throw new IOException("无法创建 Harness 会话");
                    synchronized (this) {
                        currentSessionId = sid;
                    }
                    startSessionStream(sid);
                }
                synchronized (this) {
                    if (sid.equals(currentSessionId)) {
                        pendingOptimisticSessionId = sid;
                        pendingOptimisticUserText = text;
                        messages.add(AgentMessage.user(text));
                    }
                }
                runningBySession.put(sid, true);
                JsonObject body = new JsonObject();
                body.addProperty("text", text);
                if (selectedProvider != null && !selectedProvider.isBlank()) body.addProperty("provider", selectedProvider);
                if (selectedModelId != null && !selectedModelId.isBlank()) body.addProperty("model", selectedModelId);
                String activeEffort = effort();
                if (activeEffort != null && !activeEffort.isBlank() && !"default".equalsIgnoreCase(activeEffort)) {
                    body.addProperty("reasoningEffort", activeEffort);
                }
                postJson("/omix-agent/v1/sessions/" + encode(sid) + "/prompt", body);
                syncStatusAndSessions();
            } catch (Exception e) {
                String err = "Harness 发送失败: " + rootMessage(e);
                lastError = err;
                if (currentSessionId != null) runningBySession.put(currentSessionId, false);
                synchronized (this) {
                    messages.add(AgentMessage.assistant(err, true, null));
                }
            }
        });
    }

    @Override
    public void cancel() {
        String sid = currentSessionId;
        if (sid == null || sid.isBlank()) return;
        io.execute(() -> {
            try {
                postJson("/omix-agent/v1/sessions/" + encode(sid) + "/cancel", new JsonObject());
                runningBySession.put(sid, false);
            } catch (Exception e) {
                lastError = rootMessage(e);
            }
        });
    }

    @Override
    public synchronized String pollFinishedNotice() {
        String notice = finishedNotice;
        finishedNotice = null;
        return notice;
    }

    @Override
    public void close() {
        closed.set(true);
        closeStream();
        io.shutdownNow();
    }

    // ---- HTTP + SSE plumbing ------------------------------------------------------------------

    private void pushModelSelectionAsync() {
        if (endpoints.runtimeState() != HarnessRuntime.State.READY) return;
        io.execute(() -> {
            try {
                JsonObject body = new JsonObject();
                if (selectedProvider != null && !selectedProvider.isBlank()) body.addProperty("provider", selectedProvider);
                if (selectedModelId != null && !selectedModelId.isBlank()) body.addProperty("model", selectedModelId);
                String activeEffort = effort();
                if (activeEffort != null && !activeEffort.isBlank() && !"default".equalsIgnoreCase(activeEffort)) {
                    body.addProperty("reasoningEffort", activeEffort);
                }
                if (currentSessionId != null && !currentSessionId.isBlank()) body.addProperty("sessionId", currentSessionId);
                postJson("/omix-agent/v1/model", body);
            } catch (Exception e) {
                lastError = rootMessage(e);
            }
        });
    }

    private void syncStatusAndSessions() throws IOException {
        JsonObject status = getJson("/omix-agent/v1/status");
        parseCatalog(status);
        JsonObject list = getJson("/omix-agent/v1/sessions");
        parseSessions(list);
    }

    private void parseCatalog(JsonObject status) {
        List<AgentModelOption> parsed = new ArrayList<>();
        JsonObject catalog = status.has("catalog") && status.get("catalog").isJsonObject()
                ? status.getAsJsonObject("catalog") : null;
        if (catalog != null) {
            if (catalog.has("groups") && catalog.get("groups").isJsonArray()) {
                for (JsonElement gEl : catalog.getAsJsonArray("groups")) {
                    if (!gEl.isJsonObject()) continue;
                    JsonObject group = gEl.getAsJsonObject();
                    String providerId = string(group, "id", "");
                    String providerName = string(group, "name", providerId);
                    if (!group.has("models") || !group.get("models").isJsonArray()) continue;
                    for (JsonElement mEl : group.getAsJsonArray("models")) {
                        if (!mEl.isJsonObject()) continue;
                        JsonObject m = mEl.getAsJsonObject();
                        String id = string(m, "id", "");
                        if (id.isBlank()) continue;
                        String name = string(m, "name", id);
                        List<String> efforts = new ArrayList<>();
                        String defEffort = null;
                        if (m.has("reasoning") && m.get("reasoning").isJsonObject()) {
                            JsonObject reasoning = m.getAsJsonObject("reasoning");
                            defEffort = string(reasoning, "defaultEffort", null);
                            if (reasoning.has("efforts") && reasoning.get("efforts").isJsonArray()) {
                                for (JsonElement eEl : reasoning.getAsJsonArray("efforts")) {
                                    if (eEl.isJsonObject()) {
                                        String eid = string(eEl.getAsJsonObject(), "id", "");
                                        if (!eid.isBlank()) efforts.add(eid);
                                    }
                                }
                            }
                        }
                        String display = name.equals(id) ? providerName + " / " + name : name;
                        parsed.add(new AgentModelOption(id, providerId, display, efforts, defEffort));
                    }
                }
            }
            if ((selectedModelId == null || selectedModelId.isBlank())
                    && catalog.has("default") && catalog.get("default").isJsonObject()) {
                JsonObject def = catalog.getAsJsonObject("default");
                selectedProvider = string(def, "provider", "");
                selectedModelId = string(def, "model", "");
                selectedEffort = string(def, "reasoningEffort", "");
            }
        }
        models = List.copyOf(parsed);
        if ((selectedModelId == null || selectedModelId.isBlank()) && !models.isEmpty()) {
            AgentModelOption first = models.getFirst();
            selectedProvider = first.provider();
            selectedModelId = first.id();
            selectedEffort = defaultEffortFor(first);
        } else if (selectedEffort == null || selectedEffort.isBlank()) {
            selectedEffort = defaultEffort();
        } else {
            List<String> supported = supportedEfforts();
            if (supported.stream().noneMatch(e -> e.equalsIgnoreCase(selectedEffort))) {
                selectedEffort = defaultEffort();
            }
        }
        if (status.has("tools") && status.get("tools").isJsonArray()) {
            List<String> names = new ArrayList<>();
            for (JsonElement el : status.getAsJsonArray("tools")) {
                if (el.isJsonPrimitive()) names.add(el.getAsString());
            }
            toolNames = List.copyOf(names);
        }
    }

    private void parseSessions(JsonObject root) {
        List<AgentSessionInfo> active = new ArrayList<>();
        List<AgentSessionInfo> archived = new ArrayList<>();
        if (root.has("sessions") && root.get("sessions").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("sessions")) {
                if (!el.isJsonObject()) continue;
                JsonObject s = el.getAsJsonObject();
                String id = string(s, "id", "");
                if (id.isBlank()) continue;
                String title = string(s, "title", id);
                long updated = s.has("updatedAt") && s.get("updatedAt").isJsonPrimitive()
                        ? s.get("updatedAt").getAsLong() : System.currentTimeMillis();
                boolean isArchived = s.has("archived") && s.get("archived").getAsBoolean();
                boolean isRunning = s.has("running") && s.get("running").getAsBoolean();
                runningBySession.put(id, isRunning);
                AgentSessionInfo info = new AgentSessionInfo(id, title, updated, isArchived, isRunning);
                if (isArchived) archived.add(info);
                else active.add(info);
            }
        }
        sessions = List.copyOf(active);
        archivedSessions = List.copyOf(archived);
    }

    private void startSessionStream(String sessionId) {
        long gen = streamGeneration.incrementAndGet();
        closeStreamQuietly();
        Thread t = new Thread(() -> runStreamLoop(sessionId, gen), "Omix-Harness-SSE-" + gen);
        t.setDaemon(true);
        streamThread = t;
        t.start();
    }

    private void runStreamLoop(String sessionId, long gen) {
        URI origin = endpoints.origin();
        if (origin == null) return;
        try {
            HttpRequest request = HttpRequest.newBuilder(origin.resolve("/omix-agent/v1/sessions/" + encode(sessionId) + "/stream"))
                    .header("Authorization", "Bearer " + endpoints.bearerToken())
                    .header("Accept", "text/event-stream")
                    .GET()
                    .build();
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) return;
            activeStreamBody = response.body();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while (!closed.get() && streamGeneration.get() == gen && (line = reader.readLine()) != null) {
                    String trimmed = line.strip();
                    if (!trimmed.startsWith("data:")) continue;
                    String payload = trimmed.substring(5).strip();
                    if (payload.isEmpty() || payload.equals("[DONE]")) continue;
                    handleStreamEvent(sessionId, gen, payload);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void handleStreamEvent(String sessionId, long gen, String payload) {
        if (streamGeneration.get() != gen) return;
        JsonObject event;
        try {
            event = JsonParser.parseString(payload).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        String type = string(event, "type", "");
        synchronized (this) {
            if (!sessionId.equals(currentSessionId)) return;
            switch (type) {
                case "snapshot" -> {
                    List<AgentMessage> rebuilt = new ArrayList<>();
                    if (event.has("messages") && event.get("messages").isJsonArray()) {
                        for (JsonElement el : event.getAsJsonArray("messages")) {
                            if (el.isJsonObject()) rebuilt.add(parseMessage(el.getAsJsonObject()));
                        }
                    }
                    if (sessionId.equals(pendingOptimisticSessionId) && pendingOptimisticUserText != null) {
                        boolean alreadyPresent = !rebuilt.isEmpty()
                                && rebuilt.getLast().role() == AgentMessage.Role.USER
                                && pendingOptimisticUserText.equals(rebuilt.getLast().text());
                        if (alreadyPresent) {
                            pendingOptimisticUserText = null;
                            pendingOptimisticSessionId = null;
                        } else {
                            rebuilt.add(AgentMessage.user(pendingOptimisticUserText));
                        }
                    }
                    messages = rebuilt;
                    boolean running = event.has("running") && event.get("running").getAsBoolean();
                    if (running || !sessionId.equals(pendingOptimisticSessionId)) {
                        runningBySession.put(sessionId, running);
                    }
                }
                case "user_message" -> {
                    String text = string(event, "text", "");
                    if (sessionId.equals(pendingOptimisticSessionId) && text.equals(pendingOptimisticUserText)) {
                        pendingOptimisticUserText = null;
                        pendingOptimisticSessionId = null;
                    }
                    if (messages.isEmpty() || messages.getLast().role() != AgentMessage.Role.USER
                            || !messages.getLast().text().equals(text)) {
                        messages.add(AgentMessage.user(text));
                    }
                }
                case "turn_start" -> runningBySession.put(sessionId, true);
                case "turn_end" -> {
                    sealThinkingLocked();
                    runningBySession.put(sessionId, false);
                    if (sessionId.equals(pendingOptimisticSessionId)) {
                        pendingOptimisticUserText = null;
                        pendingOptimisticSessionId = null;
                    }
                    String err = string(event, "error", null);
                    if (err != null && !err.isBlank()) {
                        messages.add(AgentMessage.assistant(err, true, null));
                        finishedNotice = "DeepSeek Harness 执行出错";
                    } else {
                        finishedNotice = "DeepSeek Harness 已完成回复";
                    }
                    refresh();
                }
                case "thinking_delta" -> {
                    String delta = string(event, "delta", "");
                    if (!delta.isEmpty()) {
                        if (messages.isEmpty() || messages.getLast().role() != AgentMessage.Role.THINKING
                                || messages.getLast().meta() != null) {
                            thinkingStartAt = System.currentTimeMillis();
                            messages.add(AgentMessage.thinking(delta, null));
                        } else {
                            AgentMessage last = messages.getLast();
                            messages.set(messages.size() - 1, AgentMessage.thinking(last.text() + delta, null));
                        }
                    }
                }
                case "text_delta" -> {
                    String delta = string(event, "delta", "");
                    if (!delta.isEmpty()) {
                        sealThinkingLocked();
                        if (messages.isEmpty() || messages.getLast().role() != AgentMessage.Role.ASSISTANT
                                || messages.getLast().error()) {
                            messages.add(AgentMessage.assistant(delta, false, null));
                        } else {
                            AgentMessage last = messages.getLast();
                            messages.set(messages.size() - 1,
                                    AgentMessage.assistant(last.text() + delta, false, last.meta()));
                        }
                    }
                }
                case "assistant_message" -> {
                    sealThinkingLocked();
                    String text = string(event, "text", "");
                    if (!text.isEmpty()) {
                        if (!messages.isEmpty() && messages.getLast().role() == AgentMessage.Role.ASSISTANT
                                && !messages.getLast().error()) {
                            messages.set(messages.size() - 1, AgentMessage.assistant(text, false, null));
                        } else {
                            messages.add(AgentMessage.assistant(text, false, null));
                        }
                    }
                }
                case "tool_call" -> {
                    sealThinkingLocked();
                    String name = string(event, "name", "?");
                    String args = string(event, "arguments", "{}");
                    String meta = "update_plan".equals(name) || "todo_write".equals(name) ? args : null;
                    String display = name + "(" + truncate(args.replace("\n", " "), 120) + ")";
                    messages.add(AgentMessage.call(display, false, meta, name, args, null));
                }
                case "tool_result" -> {
                    String name = string(event, "name", "?");
                    String args = string(event, "arguments", "{}");
                    String result = string(event, "result", "");
                    boolean isError = event.has("isError") && event.get("isError").getAsBoolean();
                    String head = name + "(" + truncate(args.replace("\n", " "), 120) + ")";
                    boolean updated = false;
                    for (int i = messages.size() - 1; i >= 0; i--) {
                        AgentMessage m = messages.get(i);
                        if (m.role() == AgentMessage.Role.CALL && name.equals(m.callName()) && m.callResult() == null) {
                            messages.set(i, AgentMessage.call(
                                    head + " → " + truncate(result.replace("\n", " "), 160),
                                    isError, m.meta(), name, m.callArgs() != null ? m.callArgs() : args, result));
                            updated = true;
                            break;
                        }
                    }
                    if (!updated) {
                        messages.add(AgentMessage.call(
                                head + " → " + truncate(result.replace("\n", " "), 160),
                                isError, null, name, args, result));
                    }
                }
                case "plan_update" -> {
                    String args = string(event, "arguments", "{}");
                    messages.add(AgentMessage.call("update_plan(" + truncate(args, 100) + ")",
                            false, args, "update_plan", args, null));
                }
                case "error" -> {
                    sealThinkingLocked();
                    runningBySession.put(sessionId, false);
                    messages.add(AgentMessage.assistant(string(event, "message", "Harness 错误"), true, null));
                }
                default -> {
                }
            }
        }
    }

    private void sealThinkingLocked() {
        if (messages.isEmpty() || messages.getLast().role() != AgentMessage.Role.THINKING) return;
        AgentMessage last = messages.getLast();
        if (last.meta() != null) return;
        long sec = Math.max(1, Math.round((System.currentTimeMillis() - thinkingStartAt) / 1000.0));
        messages.set(messages.size() - 1, AgentMessage.thinking(last.text(), String.valueOf(sec)));
    }

    private static AgentMessage parseMessage(JsonObject m) {
        String role = string(m, "role", "assistant");
        String text = string(m, "text", "");
        boolean error = m.has("error") && m.get("error").getAsBoolean();
        String meta = string(m, "meta", null);
        return switch (role) {
            case "user" -> AgentMessage.user(text);
            case "thinking" -> AgentMessage.thinking(text, meta == null ? "1" : meta);
            case "call" -> AgentMessage.call(text, error, meta,
                    string(m, "callName", null), string(m, "callArgs", null), string(m, "callResult", null));
            default -> AgentMessage.assistant(text, error, meta);
        };
    }

    private void closeStream() {
        streamGeneration.incrementAndGet();
        closeStreamQuietly();
    }

    private void closeStreamQuietly() {
        InputStream body = activeStreamBody;
        activeStreamBody = null;
        if (body != null) {
            try { body.close(); } catch (IOException ignored) { }
        }
        Thread t = streamThread;
        streamThread = null;
        if (t != null) t.interrupt();
    }

    private JsonObject getJson(String path) throws IOException {
        URI origin = requireOrigin();
        HttpRequest req = HttpRequest.newBuilder(origin.resolve(path))
                .header("Authorization", "Bearer " + endpoints.bearerToken())
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build();
        return sendJson(req);
    }

    private JsonObject postJson(String path, JsonObject body) throws IOException {
        URI origin = requireOrigin();
        HttpRequest req = HttpRequest.newBuilder(origin.resolve(path))
                .header("Authorization", "Bearer " + endpoints.bearerToken())
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(20))
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        return sendJson(req);
    }

    private JsonObject sendJson(HttpRequest request) throws IOException {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException("HTTP " + response.statusCode() + ": " + truncate(response.body(), 200));
            }
            if (response.body() == null || response.body().isBlank()) return new JsonObject();
            JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
            if (obj.has("ok") && obj.get("ok").isJsonPrimitive() && !obj.get("ok").getAsBoolean()) {
                throw new IOException(string(obj, "error", "Harness API error"));
            }
            return obj;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求已中断", e);
        }
    }

    private URI requireOrigin() throws IOException {
        URI origin = endpoints.origin();
        if (origin == null) throw new IOException("DeepSeek Harness 尚未就绪");
        return origin;
    }

    private static String encode(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8);
    }

    private static String string(JsonObject json, String key, String fallback) {
        return json != null && json.has(key) && json.get(key).isJsonPrimitive()
                ? json.get(key).getAsString() : fallback;
    }

    private static String truncate(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    private static String rootMessage(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }
}
