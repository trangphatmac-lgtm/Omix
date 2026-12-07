package cn.omix.util.ai.codex;

import cn.omix.Client;
import cn.omix.util.ai.agent.AgentBackend;
import cn.omix.util.ai.agent.AgentBackendState;
import cn.omix.util.ai.agent.AgentBackendType;
import cn.omix.util.ai.agent.AgentMessage;
import cn.omix.util.ai.agent.AgentModelOption;
import cn.omix.util.ai.agent.AgentSessionInfo;
import cn.omix.util.ai.agent.AgentTurnListener;
import cn.omix.util.ai.agent.AgentUsage;
import cn.omix.util.llm.LlmConfigManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Full dual-channel Codex Agent backend implementing {@link AgentBackend}:
 * <ul>
 *   <li>Channel 1: ChatGPT Codex OAuth Responses API (SSE streaming, reasoning summary, auto 401 token refresh, x-codex quota).</li>
 *   <li>Channel 2: Generic API Provider (OpenAI Chat Completions, OpenAI Responses, Anthropic Messages, Google Gemini).</li>
 *   <li>Tools: Codex local dev tools + Omix Java Script System ({@code script_*}, {@code custom_*}) + Omix game tools.</li>
 * </ul>
 * Can serve Codex GUI, ZCode GUI, AND DeepSeek Harness Web UI (via {@link #runExternalTurn}).
 */
public final class CodexAgentBackend implements AgentBackend {
    public static final List<String> EFFORTS = List.of("low", "medium", "high", "xhigh", "max");
    public static final String DEFAULT_MODEL = "gpt-6.1-sol";
    public static final String DEFAULT_EFFORT = "high";

    public static final List<AgentModelOption> CODEX_MODELS = List.of(
            codexModel("gpt-6.1-sol", "GPT-6.1 Sol"),
            codexModel("gpt-6-astra", "GPT-6 Astra"),
            codexModel("gpt-6-sol", "GPT-6 Sol"),
            codexModel("gpt-6-luna", "GPT-6 Luna"),
            codexModel("gpt-5.6-sol", "GPT-5.6 Sol"),
            codexModel("gpt-5.6-terra", "GPT-5.6 Terra"),
            codexModel("gpt-5.6-luna", "GPT-5.6 Luna"),
            codexModel("gpt-reserve", "GPT-5.6 Reserve"),
            codexModel("gpt-5.5", "GPT-5.5")
    );

    private static final URI DEFAULT_CODEX_ENDPOINT = URI.create("https://chatgpt.com/backend-api/codex/responses");
    private static final URI DEFAULT_TOKEN_ENDPOINT = URI.create("https://auth.openai.com/oauth/token");
    private static final int MAX_AGENT_STEPS = 40;
    private static final int MAX_TOOL_RESULT_CHARS = 30_000;
    private static final int TRANSCRIPT_LIMIT = 100;

    private final Path codexDir;
    private final Path workspaceDir;
    private final CodexDevTools devTools;
    private final Supplier<HttpClient> httpSupplier;
    private final Consumer<Runnable> uiExecutor;
    private final URI codexEndpoint;
    private final URI tokenEndpoint;

    private final ExecutorService io = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Omix-Codex-Agent");
        thread.setDaemon(true);
        return thread;
    });

    private volatile CodexAccount account;
    private volatile CodexApiProviderConfig provider = new CodexApiProviderConfig();
    private volatile AgentBackendState state = AgentBackendState.UNCONFIGURED;
    private volatile AgentUsage usage;
    private volatile boolean loaded;
    private volatile List<String> cachedToolNames = List.of();

    // Active UI conversation state
    private volatile List<AgentMessage> messages = new ArrayList<>();
    private volatile List<JsonObject> transcript = new ArrayList<>();
    private volatile Path currentFile;

    // Active turn ownership
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile CompletableFuture<HttpResponse<Stream<String>>> activeOauthFuture;
    private volatile List<AgentMessage> turnMessages;
    private volatile List<JsonObject> turnTranscript;
    private volatile Path turnFile;
    private volatile CodexApiProviderConfig turnProvider;
    private volatile String turnAgentId;
    private volatile boolean turnSaved;
    private volatile boolean streamStarted;
    private volatile long thinkingStartAt;
    private volatile int agentSteps;
    private volatile String finishedNotice;
    private volatile AgentTurnListener activeListener;
    private final List<JsonObject> turnCalls = new ArrayList<>();
    private final Map<String, AtomicBoolean> externalTurnCancels = new ConcurrentHashMap<>();

    public CodexAgentBackend(Path codexDir, Path workspaceDir, CodexGameToolHost host,
                             Consumer<Runnable> uiExecutor) {
        this(codexDir, workspaceDir, host, CodexHttp::client, uiExecutor,
                DEFAULT_CODEX_ENDPOINT, DEFAULT_TOKEN_ENDPOINT);
    }

    public CodexAgentBackend(Path codexDir, Path workspaceDir, CodexGameToolHost host,
                             Supplier<HttpClient> httpSupplier, Consumer<Runnable> uiExecutor,
                             URI codexEndpoint, URI tokenEndpoint) {
        this.codexDir = codexDir.toAbsolutePath().normalize();
        this.workspaceDir = workspaceDir.toAbsolutePath().normalize();
        this.devTools = new CodexDevTools(this.workspaceDir, host);
        this.httpSupplier = httpSupplier;
        this.uiExecutor = uiExecutor == null ? Runnable::run : uiExecutor;
        this.codexEndpoint = codexEndpoint;
        this.tokenEndpoint = tokenEndpoint;
    }

    private static AgentModelOption codexModel(String slug, String name) {
        return new AgentModelOption(slug, "codex", name, EFFORTS, DEFAULT_EFFORT);
    }

    public Path codexDir() {
        return codexDir;
    }

    public Path workspaceDir() {
        return workspaceDir;
    }

    public Path providerConfigFile() {
        return codexDir.resolve("api-provider.json");
    }

    public Path accountFile() {
        return codexDir.resolve("codex-account.json");
    }

    public CodexDevTools devTools() {
        return devTools;
    }

    public CodexAccount account() {
        ensureLoaded();
        return account;
    }

    public CodexApiProviderConfig providerConfig() {
        ensureLoaded();
        return provider.copy();
    }

    public boolean genericConfigured() {
        CodexApiProviderConfig cfg = provider;
        return cfg != null && cfg.usable();
    }

    public synchronized void saveProviderConfig(CodexApiProviderConfig updated) throws IOException {
        ensureLoaded();
        updated.save(providerConfigFile());
        provider = updated.copy();
        recomputeIdleState();
    }

    public synchronized void reloadProvider() {
        provider = CodexApiProviderConfig.load(providerConfigFile());
        recomputeIdleState();
    }

    public Optional<String> importProviderFromUnified(LlmConfigManager unified, String preferredProviderId)
            throws IOException {
        ensureLoaded();
        CodexApiProviderConfig draft = provider.copy();
        Optional<String> imported = draft.importFromUnified(unified, preferredProviderId);
        if (imported.isPresent() && draft.configured()) {
            draft.enabled(true);
            saveProviderConfig(draft);
        }
        return imported;
    }

    @Override
    public AgentBackendType type() {
        return AgentBackendType.CODEX;
    }

    @Override
    public synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        provider = CodexApiProviderConfig.load(providerConfigFile());
        Path file = accountFile();
        if (Files.isRegularFile(file)) {
            try {
                CodexAccount parsed = CodexAccount.fromJson(
                        JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject());
                if (parsed != null) account = parsed;
            } catch (Exception e) {
                if (Client.logger != null) Client.logger.warn("Could not read imported Codex account", e);
            }
        }
        recomputeIdleState();
        restoreLatestSession();
        cachedToolNames = devTools.localToolNames();
        refreshToolCatalogAsync();
    }

    @Override
    public void refresh() {
        reloadProvider();
        refreshToolCatalogAsync();
    }

    private void refreshToolCatalogAsync() {
        devTools.captureSnapshotAsync().thenAccept(snapshot -> {
            if (snapshot != null && snapshot.toolNames() != null && !snapshot.toolNames().isEmpty()) {
                cachedToolNames = snapshot.toolNames();
            }
        });
    }

    private void recomputeIdleState() {
        if (state == AgentBackendState.THINKING) return;
        state = (genericConfigured() || account != null) ? AgentBackendState.IDLE : AgentBackendState.UNCONFIGURED;
    }

    @Override
    public AgentBackendState state() {
        ensureLoaded();
        return state;
    }

    @Override
    public String statusDetail() {
        ensureLoaded();
        if (state == AgentBackendState.THINKING) return "Codex Agent 正在思考与执行工具…";
        if (genericConfigured()) return "API 通道就绪 · " + provider.protocol().displayName();
        if (account != null) {
            return "Codex OAuth 就绪 · " + (account.email() != null ? account.email() : "已导入账号");
        }
        return "尚未配置 AI，请登录 API 或导入 Codex 账号";
    }

    @Override
    public String providerName() {
        ensureLoaded();
        return genericConfigured() ? provider.protocol().displayName() : "ChatGPT Codex";
    }

    @Override
    public String providerDetail() {
        ensureLoaded();
        if (genericConfigured()) return provider.protocol().displayName() + " · " + provider.baseUrl();
        if (account != null) {
            String plan = account.plan() == null ? "codex" : account.plan();
            return "ChatGPT Codex (" + plan + ")";
        }
        return "未配置";
    }

    @Override
    public List<AgentModelOption> models() {
        ensureLoaded();
        if (genericConfigured()) {
            List<AgentModelOption> list = new ArrayList<>();
            for (CodexApiModel m : provider.models()) {
                list.add(new AgentModelOption(m.id(), "codex-api", m.displayName(), EFFORTS, DEFAULT_EFFORT));
            }
            if (list.isEmpty() && !provider.selectedModel().isBlank()) {
                list.add(new AgentModelOption(provider.selectedModel(), "codex-api",
                        provider.modelDisplay(), EFFORTS, DEFAULT_EFFORT));
            }
            return list;
        }
        return CODEX_MODELS;
    }

    public String rawModelId() {
        ensureLoaded();
        if (genericConfigured()) return provider.selectedModel();
        CodexAccount acc = account;
        return acc != null && acc.model() != null ? acc.model() : DEFAULT_MODEL;
    }

    @Override
    public String selectedModelKey() {
        String id = rawModelId();
        return genericConfigured() ? "codex-api/" + id : "codex/" + id;
    }

    @Override
    public String selectedModelDisplay() {
        ensureLoaded();
        if (genericConfigured()) return provider.modelDisplay();
        String slug = rawModelId();
        for (AgentModelOption option : CODEX_MODELS) {
            if (option.id().equals(slug)) return option.displayName();
        }
        return slug;
    }

    @Override
    public void selectModel(String selectionKey) {
        ensureLoaded();
        if (selectionKey == null || selectionKey.isBlank()) return;
        String slug = stripProviderPrefix(selectionKey);
        if (genericConfigured()) {
            provider.selectedModel(slug);
            try {
                provider.save(providerConfigFile());
            } catch (IOException e) {
                if (Client.logger != null) Client.logger.warn("Could not save Codex API provider model", e);
            }
            return;
        }
        CodexAccount acc = account;
        if (acc == null) return;
        account = acc.withModel(slug, null);
        saveAccount();
    }

    private static String stripProviderPrefix(String key) {
        if (key.startsWith("codex-api/")) return key.substring("codex-api/".length());
        if (key.startsWith("codex/")) return key.substring("codex/".length());
        return key;
    }

    @Override
    public List<String> supportedEfforts() {
        return EFFORTS;
    }

    @Override
    public String effort() {
        ensureLoaded();
        if (genericConfigured()) return provider.effort();
        CodexAccount acc = account;
        return acc != null && acc.effort() != null ? acc.effort() : DEFAULT_EFFORT;
    }

    @Override
    public String defaultEffort() {
        return DEFAULT_EFFORT;
    }

    @Override
    public void setEffort(String effort) {
        ensureLoaded();
        if (effort == null || effort.isBlank()) return;
        if (genericConfigured()) {
            provider.effort(effort);
            try {
                provider.save(providerConfigFile());
            } catch (IOException e) {
                if (Client.logger != null) Client.logger.warn("Could not save Codex API effort", e);
            }
            return;
        }
        CodexAccount acc = account;
        if (acc == null) return;
        account = acc.withModel(null, effort);
        saveAccount();
    }

    @Override
    public AgentUsage usage() {
        return usage;
    }

    @Override
    public boolean supportsCodexOAuth() {
        return true;
    }

    @Override
    public boolean supportsApiSettings() {
        return true;
    }

    @Override
    public List<String> toolNames() {
        return cachedToolNames;
    }

    public String importFromFile(Path file) throws IOException {
        ensureLoaded();
        CodexAccount parsed = CodexAccount.parse(Files.readString(file, StandardCharsets.UTF_8));
        if (parsed == null) throw new IOException("不是有效的账号 JSON（支持 auth.json 与 sub2api 导出格式）");
        account = parsed;
        disableGenericProvider();
        recomputeIdleState();
        saveAccount();
        return parsed.email();
    }

    public String importFromText(String text) throws IOException {
        ensureLoaded();
        if (text == null || text.isBlank()) throw new IOException("输入不能为空");
        String trimmed = text.strip();
        if (!trimmed.startsWith("{")) return importFromFile(Path.of(trimmed));
        CodexAccount parsed = CodexAccount.parse(trimmed);
        if (parsed == null) throw new IOException("不是有效的账号 JSON（支持 auth.json 与 sub2api 导出格式）");
        account = parsed;
        disableGenericProvider();
        recomputeIdleState();
        saveAccount();
        return parsed.email();
    }

    private void disableGenericProvider() {
        CodexApiProviderConfig cfg = provider;
        if (cfg == null || !cfg.enabled()) return;
        cfg.enabled(false);
        try {
            cfg.save(providerConfigFile());
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not disable Codex generic API provider", e);
        }
    }

    public synchronized void logoutOAuth() {
        ensureLoaded();
        account = null;
        recomputeIdleState();
        try {
            Files.deleteIfExists(accountFile());
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not delete Codex account file", e);
        }
    }

    @Override
    public void probeUsage(Runnable onDone) {
        ensureLoaded();
        CodexAccount acc = account;
        if (acc == null || genericConfigured() || state == AgentBackendState.THINKING) {
            if (onDone != null) uiExecutor.accept(onDone);
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                JsonObject content = new JsonObject();
                content.addProperty("type", "input_text");
                content.addProperty("text", "hi");
                JsonArray contents = new JsonArray();
                contents.add(content);
                JsonObject item = new JsonObject();
                item.addProperty("type", "message");
                item.addProperty("role", "user");
                item.add("content", contents);
                JsonArray input = new JsonArray();
                input.add(item);
                JsonObject reasoning = new JsonObject();
                reasoning.addProperty("effort", "low");
                JsonObject body = new JsonObject();
                body.addProperty("model", rawModelId());
                body.addProperty("instructions", "Reply with one word.");
                body.add("input", input);
                body.add("reasoning", reasoning);
                body.addProperty("max_output_tokens", 16);
                body.addProperty("store", false);
                body.addProperty("stream", true);
                HttpRequest.Builder builder = HttpRequest.newBuilder(codexEndpoint)
                        .header("Authorization", "Bearer " + acc.accessToken())
                        .header("Content-Type", "application/json")
                        .header("OpenAI-Beta", "responses=experimental")
                        .header("originator", "codex_cli_rs")
                        .timeout(Duration.ofSeconds(60))
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
                if (acc.accountId() != null && !acc.accountId().isBlank()) {
                    builder.header("chatgpt-account-id", acc.accountId());
                }
                HttpResponse<Stream<String>> response = httpSupplier.get().send(builder.build(),
                        HttpResponse.BodyHandlers.ofLines());
                captureUsage(response);
                try (Stream<String> lines = response.body()) {
                    lines.forEach(ignored -> {
                    });
                }
            } catch (Exception e) {
                if (Client.logger != null) Client.logger.warn("Could not refresh Codex usage", e);
            } finally {
                if (onDone != null) uiExecutor.accept(onDone);
            }
        }, io);
    }

    @Override
    public synchronized List<AgentMessage> messages() {
        ensureLoaded();
        return List.copyOf(messages);
    }

    @Override
    public synchronized String currentSessionId() {
        ensureLoaded();
        return currentFile == null ? null : sessionIdFor(currentFile);
    }

    @Override
    public boolean isRunningSession(String sessionId) {
        return state == AgentBackendState.THINKING && sessionId != null && turnFile != null
                && sessionId.equals(sessionIdFor(turnFile));
    }

    @Override
    public boolean isThinkingCurrent() {
        if (state != AgentBackendState.THINKING) return false;
        List<AgentMessage> active = messages;
        return active != null && active == turnMessages;
    }

    @Override
    public synchronized String pollFinishedNotice() {
        String notice = finishedNotice;
        finishedNotice = null;
        return notice;
    }

    @Override
    public synchronized void newSession() {
        ensureLoaded();
        messages = new ArrayList<>();
        transcript = new ArrayList<>();
        currentFile = null;
    }

    @Override
    public synchronized List<AgentSessionInfo> sessions() {
        ensureLoaded();
        return listSessionsIn(sessionDir(), false);
    }

    @Override
    public synchronized List<AgentSessionInfo> archivedSessions() {
        ensureLoaded();
        return listSessionsIn(archiveDir(), true);
    }

    private List<AgentSessionInfo> listSessionsIn(Path dir, boolean archived) {
        if (dir == null || !Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".jsonl"))
                    .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed())
                    .limit(24)
                    .map(p -> {
                        String id = sessionIdFor(p);
                        return new AgentSessionInfo(id, sessionTitle(p), p.toFile().lastModified(),
                                archived, isRunningSession(id));
                    })
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    @Override
    public synchronized void openSession(String sessionId) {
        ensureLoaded();
        if (sessionId == null || sessionId.isBlank()) return;
        Path file = resolveSessionFile(sessionId, false);
        if (file == null) return;
        if (state == AgentBackendState.THINKING && file.equals(turnFile)) {
            messages = turnMessages;
            transcript = turnTranscript;
            currentFile = turnFile;
            return;
        }
        messages = new ArrayList<>();
        transcript = new ArrayList<>();
        currentFile = file;
        replay(file, messages, transcript, 250);
        recomputeIdleState();
    }

    @Override
    public synchronized void renameSession(String sessionId, String title) {
        ensureLoaded();
        Path file = resolveSessionFile(sessionId, false);
        if (file == null || title == null || title.isBlank()) return;
        try {
            Files.writeString(titleFile(file), title.strip(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not rename Codex session", e);
        }
    }

    @Override
    public synchronized String archiveSession(String sessionId) {
        ensureLoaded();
        Path file = resolveSessionFile(sessionId, false);
        Path archived = archiveDir();
        if (archived == null) return "归档失败: 无法创建归档目录";
        if (file == null || !Files.isRegularFile(file)) return "归档失败: 会话不存在";
        if (isRunningSession(sessionId)) return "该对话有后台任务进行中，完成后再归档";
        try {
            Path target = archived.resolve(file.getFileName());
            moveWith(file, target);
            Path title = titleFile(file);
            if (Files.isRegularFile(title)) moveWith(title, archived.resolve(title.getFileName()));
            if (file.equals(currentFile)) {
                messages = new ArrayList<>();
                transcript = new ArrayList<>();
                currentFile = null;
            }
            return "已归档「" + sessionTitle(target) + "」";
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not archive Codex session", e);
            return "归档失败: " + e.getMessage();
        }
    }

    @Override
    public synchronized String unarchiveSession(String sessionId) {
        ensureLoaded();
        Path file = resolveSessionFile(sessionId, true);
        Path sessions = sessionDir();
        if (sessions == null) return "恢复失败: 无法访问会话目录";
        if (file == null || !Files.isRegularFile(file)) return "恢复失败: 会话不存在";
        try {
            Path target = sessions.resolve(file.getFileName());
            moveWith(file, target);
            Path title = titleFile(file);
            if (Files.isRegularFile(title)) moveWith(title, sessions.resolve(title.getFileName()));
            return "已恢复「" + sessionTitle(target) + "」";
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not restore Codex session", e);
            return "恢复失败: " + e.getMessage();
        }
    }

    @Override
    public void send(String text) {
        ensureLoaded();
        if (text == null || text.isBlank()) return;
        boolean generic = genericConfigured();
        if (state == AgentBackendState.THINKING || (!generic && account == null)) return;
        beginTurn(null, text, null, null, null);
    }

    /**
     * Executes a turn initiated by an external frontend (such as DeepSeek Harness Web UI)
     * and streams every thinking, assistant, tool, plan, and completion event to {@code listener}.
     */
    public String runExternalTurn(String sessionId, String text, String modelOverride,
                                  String effortOverride, AgentTurnListener listener) {
        ensureLoaded();
        boolean generic = genericConfigured();
        if (!generic && account == null) {
            String err = "Codex Agent 尚未配置：请在 Codex/ZCode 界面导入 Codex OAuth 账号或配置 API Provider。";
            if (listener != null) {
                listener.onError(err);
                listener.onComplete(false, err);
            }
            return "";
        }
        if (state == AgentBackendState.THINKING) {
            String err = "Codex Agent 当前正在执行另一轮对话，请稍候或先停止当前任务。";
            if (listener != null) {
                listener.onError(err);
                listener.onComplete(false, err);
            }
            return "";
        }
        if (modelOverride != null && !modelOverride.isBlank()) {
            selectModel(modelOverride);
        }
        if (effortOverride != null && !effortOverride.isBlank()) {
            setEffort(effortOverride);
        }
        String turnId = "codex-turn-" + UUID.randomUUID();
        externalTurnCancels.put(turnId, new AtomicBoolean(false));
        beginTurn(sessionId, text, turnId, listener, () -> externalTurnCancels.remove(turnId));
        return turnId;
    }

    public void cancelExternalTurn(String turnId) {
        if (turnId == null) return;
        AtomicBoolean flag = externalTurnCancels.remove(turnId);
        if (flag != null) {
            flag.set(true);
            cancel();
        }
    }

    private void beginTurn(String explicitSessionId, String text, String turnId,
                           AgentTurnListener listener, Runnable onFinish) {
        boolean generic = genericConfigured();
        state = AgentBackendState.THINKING;
        cancelled.set(false);
        turnSaved = false;
        streamStarted = false;
        thinkingStartAt = 0;
        agentSteps = 0;
        turnProvider = generic ? provider.copy() : null;
        turnAgentId = "codex-agent-" + UUID.randomUUID();
        activeListener = listener;

        synchronized (this) {
            if (explicitSessionId != null && !explicitSessionId.isBlank()) {
                Path target = ensureExternalSessionFile(explicitSessionId);
                if (target != null && !target.equals(currentFile)) {
                    List<AgentMessage> loadedMsgs = new ArrayList<>();
                    List<JsonObject> loadedTranscript = new ArrayList<>();
                    if (Files.isRegularFile(target)) {
                        replay(target, loadedMsgs, loadedTranscript, 250);
                    }
                    messages = loadedMsgs;
                    transcript = loadedTranscript;
                    currentFile = target;
                }
            }
            turnMessages = messages;
            turnTranscript = transcript;
            turnFile = currentFile;
            turnCalls.clear();
            if (turnFile == null) {
                turnFile = newSessionPath();
                currentFile = turnFile;
            }
            AgentMessage user = AgentMessage.user(text);
            turnMessages.add(user);
            turnTranscript.add(messageItem("user", text));
            appendEvent(messageEvent(user));
        }

        Runnable runner = () -> {
            try {
                if (generic) runGenericTurn();
                else runOauthTurnSync(0);
            } finally {
                if (onFinish != null) onFinish.run();
            }
        };
        CompletableFuture.runAsync(runner, io);
    }

    @Override
    public void cancel() {
        cancelled.set(true);
        CompletableFuture<HttpResponse<Stream<String>>> current = activeOauthFuture;
        if (current != null) current.cancel(true);
        devTools.cancel();
        finishTurn(true, null);
    }

    @Override
    public void close() {
        cancel();
        io.shutdownNow();
    }

    // ---- generic API channel ------------------------------------------------------------------

    private void runGenericTurn() {
        CodexApiProviderConfig config = turnProvider;
        if (config == null || !config.usable()) {
            fail("API 配置不可用，请重新打开 API 登录并保存");
            return;
        }
        try {
            List<CodexApiMessage> history = genericHistory();
            for (agentSteps = 0; agentSteps < MAX_AGENT_STEPS; agentSteps++) {
                if (cancelled.get()) {
                    finishTurn(true, null);
                    return;
                }
                CodexDevTools.ToolSnapshot toolSnap = devTools.captureSnapshot();
                cachedToolNames = toolSnap.toolNames();
                String systemPrompt = instructionsWithAgent(toolSnap);
                CodexApiProviderClient.Completion completion = CodexApiProviderClient.complete(
                        httpSupplier.get(), config, systemPrompt, history, toolSnap.definitions());
                if (cancelled.get()) {
                    finishTurn(true, null);
                    return;
                }
                if (completion.reasoning() != null && !completion.reasoning().isBlank()) {
                    AgentMessage thought = AgentMessage.thinking(completion.reasoning(), "1");
                    synchronized (this) {
                        turnMessages.add(thought);
                        appendEvent(messageEvent(thought));
                    }
                    AgentTurnListener listener = activeListener;
                    if (listener != null) {
                        listener.onThinkingStart();
                        listener.onThinkingDelta(completion.reasoning());
                        listener.onThinkingEnd(1);
                    }
                }
                if (completion.text() != null && !completion.text().isBlank()) {
                    AgentMessage assistant = AgentMessage.assistant(completion.text(), false, null);
                    synchronized (this) {
                        turnMessages.add(assistant);
                        appendEvent(messageEvent(assistant));
                        turnSaved = true;
                    }
                    AgentTurnListener listener = activeListener;
                    if (listener != null) listener.onTextDelta(completion.text());
                }
                if (completion.calls().isEmpty()) {
                    finishTurn(false, null);
                    return;
                }
                history.add(CodexApiMessage.assistant(completion.text(), completion.calls()));
                for (CodexApiToolCall call : completion.calls()) {
                    if (cancelled.get()) {
                        finishTurn(true, null);
                        return;
                    }
                    AgentTurnListener listener = activeListener;
                    synchronized (this) {
                        addCallMessage(call.name(), call.arguments());
                    }
                    if (listener != null) {
                        listener.onToolCall(call.id(), call.name(), call.arguments());
                        if ("update_plan".equals(call.name())) listener.onPlanUpdate(call.arguments());
                    }
                    String result;
                    boolean isError = false;
                    try {
                        result = devTools.execute(turnAgentId, toolSnap.worldEpoch(),
                                call.name(), parseJsonObject(call.arguments()));
                    } catch (Exception e) {
                        isError = true;
                        result = "工具执行出错: " + e.getMessage();
                    }
                    if (cancelled.get()) {
                        finishTurn(true, null);
                        return;
                    }
                    result = truncate(result, MAX_TOOL_RESULT_CHARS);
                    synchronized (this) {
                        updateCallMessage(call.name(), call.arguments(), result, isError);
                        appendEvent(callEvent(call.name(), call.arguments(), call.id(), result));
                    }
                    if (listener != null) {
                        listener.onToolResult(call.id(), call.name(), call.arguments(), result, isError);
                    }
                    history.add(CodexApiMessage.tool(call.id(), call.name(), result));
                }
            }
            String limitMsg = "已连续执行 " + MAX_AGENT_STEPS + " 轮工具，暂停等待指示";
            markError(limitMsg);
            finishTurn(false, limitMsg);
        } catch (Exception e) {
            fail("API 请求失败: " + e.getMessage());
        }
    }

    private List<CodexApiMessage> genericHistory() {
        List<CodexApiMessage> history = new ArrayList<>();
        synchronized (this) {
            for (AgentMessage message : turnMessages) {
                if (message.role() == AgentMessage.Role.USER) {
                    history.add(CodexApiMessage.user(message.text()));
                } else if (message.role() == AgentMessage.Role.ASSISTANT && !message.error()
                        && !message.text().isBlank()) {
                    history.add(CodexApiMessage.assistant(message.text(), List.of()));
                }
            }
        }
        return history;
    }

    // ---- ChatGPT Codex OAuth channel ----------------------------------------------------------

    private void runOauthTurnSync(int attempt) {
        CodexAccount current = account;
        if (current == null || cancelled.get()) {
            finishTurn(cancelled.get(), null);
            return;
        }
        streamStarted = false;
        CodexDevTools.ToolSnapshot toolSnap = devTools.captureSnapshot();
        cachedToolNames = toolSnap.toolNames();
        HttpRequest request;
        try {
            request = buildOauthRequest(current, toolSnap);
        } catch (Exception e) {
            fail("请求构建失败: " + e.getMessage());
            return;
        }
        CompletableFuture<HttpResponse<Stream<String>>> future =
                httpSupplier.get().sendAsync(request, HttpResponse.BodyHandlers.ofLines());
        activeOauthFuture = future;
        HttpResponse<Stream<String>> response;
        try {
            response = future.join();
        } catch (Exception e) {
            if (cancelled.get()) {
                finishTurn(true, null);
                return;
            }
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            fail(networkMessage(cause));
            return;
        }
        if (cancelled.get()) {
            finishTurn(true, null);
            return;
        }
        if (response.statusCode() == 401 && attempt == 0 && refreshToken(current)) {
            runOauthTurnSync(1);
            return;
        }
        if (response.statusCode() != 200) {
            fail(errorBody(response.statusCode(), response.body()));
            return;
        }
        captureUsage(response);
        try (Stream<String> lines = response.body()) {
            lines.forEach(this::onSseLine);
        } catch (Exception e) {
            if (cancelled.get()) {
                finishTurn(true, null);
                return;
            }
            fail("连接中断: " + e.getMessage());
            return;
        }
        afterOauthStep(toolSnap.worldEpoch());
    }

    private HttpRequest buildOauthRequest(CodexAccount acc, CodexDevTools.ToolSnapshot toolSnap) {
        JsonArray input = new JsonArray();
        synchronized (this) {
            int from = Math.max(0, turnTranscript.size() - TRANSCRIPT_LIMIT);
            for (JsonObject item : turnTranscript.subList(from, turnTranscript.size())) {
                input.add(item);
            }
        }
        JsonObject body = new JsonObject();
        body.addProperty("model", rawModelId());
        body.addProperty("instructions", instructionsWithAgent(toolSnap));
        body.add("input", input);
        body.add("tools", toolSnap.definitions());
        body.addProperty("tool_choice", "auto");
        JsonObject reasoning = new JsonObject();
        reasoning.addProperty("effort", effort());
        reasoning.addProperty("summary", "auto");
        body.add("reasoning", reasoning);
        body.addProperty("store", false);
        body.addProperty("stream", true);
        HttpRequest.Builder builder = HttpRequest.newBuilder(codexEndpoint)
                .header("Authorization", "Bearer " + acc.accessToken())
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("OpenAI-Beta", "responses=experimental")
                .header("originator", "codex_cli_rs")
                .header("User-Agent", "omix/" + Client.version)
                .timeout(Duration.ofSeconds(600))
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        if (acc.accountId() != null && !acc.accountId().isBlank()) {
            builder.header("chatgpt-account-id", acc.accountId());
        }
        return builder.build();
    }

    private void onSseLine(String raw) {
        if (cancelled.get()) return;
        String line = raw.strip();
        if (!line.startsWith("data:")) return;
        String payload = line.substring(5).strip();
        if (payload.isEmpty() || payload.equals("[DONE]")) return;
        JsonObject event;
        try {
            event = JsonParser.parseString(payload).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        String type = string(event, "type", "");
        AgentTurnListener listener = activeListener;
        switch (type) {
            case "response.reasoning_summary_part.added" -> {
                if (ensureThinkingBubble() && listener != null) listener.onThinkingStart();
            }
            case "response.reasoning_summary_text.delta" -> {
                String delta = string(event, "delta", null);
                if (delta != null) {
                    boolean opened = appendThinking(delta);
                    if (listener != null) {
                        if (opened) listener.onThinkingStart();
                        listener.onThinkingDelta(delta);
                    }
                }
            }
            case "response.output_text.delta" -> {
                String delta = string(event, "delta", null);
                if (delta != null) {
                    long sealed = sealThinking();
                    if (sealed > 0 && listener != null) listener.onThinkingEnd(sealed);
                    if (!streamStarted) {
                        streamStarted = true;
                        openAssistantBubble();
                    }
                    appendAssistant(delta);
                    if (listener != null) listener.onTextDelta(delta);
                }
            }
            case "response.output_item.done" -> {
                JsonObject item = event.has("item") && event.get("item").isJsonObject()
                        ? event.getAsJsonObject("item") : null;
                if (item != null && "reasoning".equals(string(item, "type", null))) {
                    long sealed = sealThinking();
                    if (sealed > 0 && listener != null) listener.onThinkingEnd(sealed);
                }
                if (item != null && "function_call".equals(string(item, "type", null))) {
                    String name = string(item, "name", "?");
                    String args = string(item, "arguments", "{}");
                    String callId = string(item, "call_id", string(item, "id", "call_" + turnCalls.size()));
                    JsonObject call = new JsonObject();
                    call.addProperty("type", "function_call");
                    call.addProperty("name", name);
                    call.addProperty("arguments", args);
                    call.addProperty("call_id", callId);
                    turnCalls.add(call);
                    addCallMessage(name, args);
                    if (listener != null) {
                        listener.onToolCall(callId, name, args);
                        if ("update_plan".equals(name)) listener.onPlanUpdate(args);
                    }
                }
            }
            case "response.completed" -> {
                long sealed = sealThinking();
                if (sealed > 0 && listener != null) listener.onThinkingEnd(sealed);
                turnSaved = true;
                saveLastAssistant();
                sealAssistantTranscript();
            }
            case "response.failed" -> {
                String message = "回复失败";
                if (event.has("response") && event.getAsJsonObject("response").has("error")
                        && event.getAsJsonObject("response").get("error").isJsonObject()) {
                    message = string(event.getAsJsonObject("response").getAsJsonObject("error"), "message", message);
                }
                fail(message);
            }
            case "error" -> fail(string(event, "message", "服务返回错误"));
            default -> {
            }
        }
    }

    private void afterOauthStep(long worldEpoch) {
        if (state != AgentBackendState.THINKING) return;
        List<JsonObject> calls = List.copyOf(turnCalls);
        turnCalls.clear();
        if (calls.isEmpty() || cancelled.get()) {
            finishTurn(cancelled.get(), null);
            return;
        }
        AgentTurnListener listener = activeListener;
        for (JsonObject call : calls) {
            if (cancelled.get()) {
                finishTurn(true, null);
                return;
            }
            String name = string(call, "name", "?");
            String args = string(call, "arguments", "{}");
            String callId = string(call, "call_id", "call_0");
            String result;
            boolean isError = false;
            try {
                result = devTools.execute(turnAgentId, worldEpoch, name, parseJsonObject(args));
            } catch (Exception e) {
                isError = true;
                result = "工具执行出错: " + e.getMessage();
            }
            if (cancelled.get()) {
                finishTurn(true, null);
                return;
            }
            result = truncate(result, MAX_TOOL_RESULT_CHARS);
            synchronized (this) {
                turnTranscript.add(call);
                JsonObject output = new JsonObject();
                output.addProperty("type", "function_call_output");
                output.addProperty("call_id", callId);
                output.addProperty("output", result);
                turnTranscript.add(output);
                updateCallMessage(name, args, result, isError);
                appendEvent(callEvent(name, args, callId, result));
            }
            if (listener != null) {
                listener.onToolResult(callId, name, args, result, isError);
            }
        }
        agentSteps++;
        if (agentSteps >= MAX_AGENT_STEPS) {
            String limitMsg = "已连续执行 " + MAX_AGENT_STEPS + " 轮工具，暂停等待指示";
            markError(limitMsg);
            finishTurn(false, limitMsg);
            return;
        }
        if (cancelled.get()) {
            finishTurn(true, null);
            return;
        }
        streamStarted = false;
        turnSaved = false;
        runOauthTurnSync(0);
    }

    private boolean refreshToken(CodexAccount old) {
        if (old.refreshToken() == null || old.refreshToken().isBlank()) return false;
        try {
            JsonObject body = new JsonObject();
            body.addProperty("client_id", old.clientId());
            body.addProperty("grant_type", "refresh_token");
            body.addProperty("refresh_token", old.refreshToken());
            HttpRequest request = HttpRequest.newBuilder(tokenEndpoint)
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpSupplier.get().send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) return false;
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            String access = string(json, "access_token", null);
            if (access == null) return false;
            account = old.withTokens(access, string(json, "refresh_token", old.refreshToken()),
                    string(json, "id_token", old.idToken()));
            saveAccount();
            if (Client.logger != null) Client.logger.info("Codex access token refreshed");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---- message & session helpers ------------------------------------------------------------

    private synchronized void appendAssistant(String delta) {
        if (turnMessages == null || turnMessages.isEmpty()) return;
        AgentMessage last = turnMessages.getLast();
        if (last.role() != AgentMessage.Role.ASSISTANT) {
            turnMessages.add(AgentMessage.assistant(delta, false, null));
        } else {
            turnMessages.set(turnMessages.size() - 1,
                    AgentMessage.assistant(last.text() + delta, last.error(), last.meta()));
        }
    }

    private synchronized boolean ensureThinkingBubble() {
        if (turnMessages == null) return false;
        if (!turnMessages.isEmpty() && turnMessages.getLast().role() == AgentMessage.Role.THINKING) return false;
        thinkingStartAt = System.currentTimeMillis();
        turnMessages.add(AgentMessage.thinking("", null));
        return true;
    }

    private synchronized boolean appendThinking(String delta) {
        boolean opened = ensureThinkingBubble();
        if (turnMessages == null || turnMessages.isEmpty()) return opened;
        AgentMessage last = turnMessages.getLast();
        turnMessages.set(turnMessages.size() - 1, AgentMessage.thinking(last.text() + delta, null));
        return opened;
    }

    private synchronized long sealThinking() {
        if (turnMessages == null || turnMessages.isEmpty()
                || turnMessages.getLast().role() != AgentMessage.Role.THINKING) return 0;
        AgentMessage last = turnMessages.getLast();
        if (last.meta() != null) return 0;
        long seconds = Math.max(1, Math.round((System.currentTimeMillis() - thinkingStartAt) / 1000.0));
        AgentMessage sealed = AgentMessage.thinking(last.text(), String.valueOf(seconds));
        turnMessages.set(turnMessages.size() - 1, sealed);
        if (!sealed.text().isBlank()) appendEvent(messageEvent(sealed));
        return seconds;
    }

    private synchronized void openAssistantBubble() {
        if (turnMessages != null) turnMessages.add(AgentMessage.assistant("", false, null));
    }

    private synchronized void addCallMessage(String name, String args) {
        if (turnMessages == null) return;
        String display = name + "(" + truncate(args.replace("\n", " "), 120) + ")";
        turnMessages.add(AgentMessage.call(display, false, "update_plan".equals(name) ? args : null,
                name, args, null));
    }

    private synchronized void updateCallMessage(String name, String args, String result, boolean isError) {
        if (turnMessages == null) return;
        String head = name + "(" + truncate(args.replace("\n", " "), 120) + ")";
        for (int i = turnMessages.size() - 1; i >= 0; i--) {
            AgentMessage message = turnMessages.get(i);
            if (message.role() == AgentMessage.Role.CALL && message.text().startsWith(head)) {
                turnMessages.set(i, AgentMessage.call(
                        head + " → " + truncate(result.replace("\n", " "), 160),
                        isError, message.meta(), name, args, result));
                return;
            }
        }
    }

    private synchronized void sealAssistantTranscript() {
        if (turnMessages == null || turnMessages.isEmpty()) return;
        AgentMessage last = turnMessages.getLast();
        if (last.role() == AgentMessage.Role.ASSISTANT && !last.text().isBlank()) {
            turnTranscript.add(messageItem("assistant", last.text()));
        }
    }

    private synchronized void markError(String message) {
        if (turnMessages == null) return;
        AgentMessage last = turnMessages.isEmpty() ? null : turnMessages.getLast();
        if (last != null && last.role() == AgentMessage.Role.ASSISTANT) {
            String text = last.text().isBlank() ? message : last.text();
            turnMessages.set(turnMessages.size() - 1, AgentMessage.assistant(text, true, last.meta()));
            return;
        }
        if (last != null && last.role() == AgentMessage.Role.THINKING) sealThinking();
        turnMessages.add(AgentMessage.assistant(message, true, null));
    }

    private void fail(String message) {
        markError(message);
        AgentTurnListener listener = activeListener;
        if (listener != null) listener.onError(message);
        finishTurn(false, message);
    }

    private void finishTurn(boolean wasCancelled, String finalError) {
        long sealed = sealThinking();
        AgentTurnListener listener = activeListener;
        if (sealed > 0 && listener != null) listener.onThinkingEnd(sealed);
        if (!turnSaved) {
            turnSaved = true;
            saveLastAssistant();
        }
        String agentId = turnAgentId;
        if (agentId != null) {
            devTools.releaseAgent(agentId);
            turnAgentId = null;
        }
        activeOauthFuture = null;
        turnProvider = null;
        activeListener = null;
        synchronized (this) {
            if (turnMessages != null && messages != turnMessages) {
                finishedNotice = turnFile == null ? "后台任务已完成"
                        : "后台任务已完成: " + sessionTitle(turnFile);
            }
            turnMessages = null;
            turnTranscript = null;
            turnFile = null;
            state = (genericConfigured() || account != null)
                    ? AgentBackendState.IDLE : AgentBackendState.UNCONFIGURED;
        }
        if (listener != null) {
            listener.onComplete(wasCancelled, finalError);
        }
    }

    private synchronized void saveLastAssistant() {
        if (turnMessages == null || turnMessages.isEmpty()) return;
        AgentMessage last = turnMessages.getLast();
        if (last.role() == AgentMessage.Role.ASSISTANT && !last.text().isBlank()) {
            appendEvent(messageEvent(last));
        }
    }

    // ---- persistence --------------------------------------------------------------------------

    private Path sessionDir() {
        try {
            Path sessions = codexDir.resolve("sessions");
            Files.createDirectories(sessions);
            return sessions;
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not create Codex sessions dir", e);
            return null;
        }
    }

    private Path archiveDir() {
        Path sessions = sessionDir();
        if (sessions == null) return null;
        try {
            Path archived = sessions.resolve("archived");
            Files.createDirectories(archived);
            return archived;
        } catch (IOException e) {
            return null;
        }
    }

    private Path newSessionPath() {
        Path sessions = sessionDir();
        if (sessions == null) return null;
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss"));
        Path candidate = sessions.resolve("session-" + stamp + ".jsonl");
        if (!Files.exists(candidate)) return candidate;
        return sessions.resolve("session-" + stamp + "-" + UUID.randomUUID().toString().substring(0, 6) + ".jsonl");
    }

    private Path ensureExternalSessionFile(String sessionId) {
        Path sessions = sessionDir();
        if (sessions == null) return null;
        String sanitized = sessionId.replaceAll("[^A-Za-z0-9._-]", "_");
        if (sanitized.isBlank()) return newSessionPath();
        return sessions.resolve(sanitized.endsWith(".jsonl") ? sanitized : sanitized + ".jsonl");
    }

    private Path resolveSessionFile(String sessionId, boolean archived) {
        if (sessionId == null || sessionId.isBlank()) return null;
        Path dir = archived ? archiveDir() : sessionDir();
        if (dir == null) return null;
        String fileName = sessionId.endsWith(".jsonl") ? sessionId : sessionId + ".jsonl";
        if (fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) return null;
        Path candidate = dir.resolve(fileName);
        return Files.isRegularFile(candidate) ? candidate : null;
    }

    private static String sessionIdFor(Path file) {
        String name = file.getFileName().toString();
        return name.endsWith(".jsonl") ? name.substring(0, name.length() - ".jsonl".length()) : name;
    }

    private static Path titleFile(Path session) {
        return session.resolveSibling(session.getFileName().toString() + ".title");
    }

    private static String sessionTitle(Path file) {
        Path title = titleFile(file);
        if (Files.isRegularFile(title)) {
            try {
                String text = Files.readString(title, StandardCharsets.UTF_8).strip();
                if (!text.isEmpty()) return text;
            } catch (IOException ignored) {
            }
        }
        String name = sessionIdFor(file);
        if (name.startsWith("session-")) name = name.substring("session-".length());
        return name;
    }

    private synchronized void appendEvent(JsonObject event) {
        if (turnFile == null) turnFile = newSessionPath();
        Path file = turnFile;
        if (file == null) return;
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, event.toString() + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not append Codex session event", e);
        }
    }

    private synchronized void restoreLatestSession() {
        Path sessions = sessionDir();
        if (sessions == null) return;
        Path newest = null;
        try (Stream<Path> files = Files.list(sessions)) {
            newest = files.filter(p -> p.getFileName().toString().endsWith(".jsonl"))
                    .max(Comparator.comparingLong(p -> p.toFile().lastModified())).orElse(null);
        } catch (IOException ignored) {
        }
        if (newest == null) return;
        currentFile = newest;
        replay(newest, messages, transcript, 250);
    }

    private static void replay(Path file, List<AgentMessage> outMessages, List<JsonObject> outTranscript, int maxLines) {
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (String line : lines.subList(Math.max(0, lines.size() - maxLines), lines.size())) {
                line = line.strip();
                if (line.isEmpty()) continue;
                try {
                    JsonObject event = JsonParser.parseString(line).getAsJsonObject();
                    String type = string(event, "type", null);
                    if ("message".equals(type)) {
                        AgentMessage.Role role = "assistant".equals(string(event, "role", "user"))
                                ? AgentMessage.Role.ASSISTANT : AgentMessage.Role.USER;
                        String text = string(event, "text", "");
                        boolean err = event.has("error") && event.get("error").getAsBoolean();
                        outMessages.add(new AgentMessage(role, text, err, string(event, "meta", null)));
                        outTranscript.add(messageItem(role == AgentMessage.Role.ASSISTANT ? "assistant" : "user", text));
                    } else if ("thinking".equals(type)) {
                        outMessages.add(AgentMessage.thinking(string(event, "text", ""),
                                string(event, "seconds", null)));
                    } else if ("call".equals(type)) {
                        String name = string(event, "name", "?");
                        String args = string(event, "arguments", "{}");
                        String callId = string(event, "call_id", "call_0");
                        String result = string(event, "result", "");
                        String display = name + "(" + truncate(args.replace("\n", " "), 120)
                                + ") → " + truncate(result.replace("\n", " "), 160);
                        outMessages.add(AgentMessage.call(display, false,
                                "update_plan".equals(name) ? args : null, name, args, result));
                        JsonObject call = new JsonObject();
                        call.addProperty("type", "function_call");
                        call.addProperty("name", name);
                        call.addProperty("arguments", args);
                        call.addProperty("call_id", callId);
                        outTranscript.add(call);
                        JsonObject output = new JsonObject();
                        output.addProperty("type", "function_call_output");
                        output.addProperty("call_id", callId);
                        output.addProperty("output", result);
                        outTranscript.add(output);
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not replay Codex session", e);
        }
    }

    private void saveAccount() {
        CodexAccount acc = account;
        if (acc == null) return;
        try {
            Path file = accountFile();
            Files.createDirectories(file.getParent());
            Files.writeString(file, acc.toJson().toString(), StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException | IOException ignored) {
            }
        } catch (Exception e) {
            if (Client.logger != null) Client.logger.warn("Could not save Codex account", e);
        }
    }

    private String instructionsWithAgent(CodexDevTools.ToolSnapshot toolSnap) {
        String base = loadBaseInstructions();
        String agent = devTools.instructions(toolSnap);
        return base == null || base.isBlank() ? agent : base + "\n\n" + agent;
    }

    private String loadBaseInstructions() {
        Path override = codexDir.resolve("codex-instructions.txt");
        if (Files.isRegularFile(override)) {
            try {
                String text = Files.readString(override, StandardCharsets.UTF_8).strip();
                if (!text.isEmpty()) return text;
            } catch (IOException ignored) {
            }
        }
        try (InputStream in = CodexAgentBackend.class.getResourceAsStream("/assets/omix/ai/codex-instructions.md")) {
            if (in != null) return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException ignored) {
        }
        return null;
    }

    private void captureUsage(HttpResponse<?> response) {
        HttpHeaders headers = response.headers();
        int primary = intHeader(headers, "x-codex-primary-used-percent", -1);
        if (primary < 0) return;
        usage = new AgentUsage(
                headers.firstValue("x-codex-plan-type").orElse(null),
                primary,
                intHeader(headers, "x-codex-primary-window-minutes", 0),
                longHeader(headers, "x-codex-primary-reset-at", 0),
                intHeader(headers, "x-codex-secondary-used-percent", 0),
                Boolean.parseBoolean(headers.firstValue("x-codex-credits-has-credits").orElse("false")),
                headers.firstValue("x-codex-credits-balance").orElse("0")
        );
    }

    private static JsonObject messageEvent(AgentMessage message) {
        if (message.role() == AgentMessage.Role.THINKING) {
            JsonObject event = new JsonObject();
            event.addProperty("type", "thinking");
            event.addProperty("text", message.text());
            if (message.meta() != null) event.addProperty("seconds", message.meta());
            return event;
        }
        JsonObject event = new JsonObject();
        event.addProperty("type", "message");
        event.addProperty("role", message.role() == AgentMessage.Role.USER ? "user" : "assistant");
        event.addProperty("text", message.text());
        if (message.error()) event.addProperty("error", true);
        if (message.meta() != null) event.addProperty("meta", message.meta());
        return event;
    }

    private static JsonObject callEvent(String name, String args, String callId, String result) {
        JsonObject event = new JsonObject();
        event.addProperty("type", "call");
        event.addProperty("name", name);
        event.addProperty("arguments", args);
        event.addProperty("call_id", callId);
        event.addProperty("result", result);
        return event;
    }

    private static JsonObject messageItem(String role, String text) {
        JsonObject item = new JsonObject();
        item.addProperty("type", "message");
        item.addProperty("role", role);
        JsonObject content = new JsonObject();
        content.addProperty("type", "user".equals(role) ? "input_text" : "output_text");
        content.addProperty("text", text);
        JsonArray contents = new JsonArray();
        contents.add(content);
        item.add("content", contents);
        return item;
    }

    private static JsonObject parseJsonObject(String json) {
        try {
            JsonElement parsed = JsonParser.parseString(json == null ? "{}" : json);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    private static void moveWith(Path from, Path to) throws IOException {
        try {
            Files.move(from, to);
        } catch (IOException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String errorBody(int statusCode, Stream<String> body) {
        StringBuilder text = new StringBuilder();
        try (Stream<String> lines = body) {
            lines.forEach(line -> text.append(line).append('\n'));
        } catch (Exception ignored) {
        }
        try {
            JsonObject json = JsonParser.parseString(text.toString().strip()).getAsJsonObject();
            String message = string(json, "message", null);
            if (message == null && json.has("error") && json.get("error").isJsonObject()) {
                message = string(json.getAsJsonObject("error"), "message", null);
            }
            if (message != null) return message;
        } catch (Exception ignored) {
        }
        return "HTTP " + statusCode + (text.isEmpty() ? "" : ": " + truncate(text.toString().strip(), 160));
    }

    private static String networkMessage(Throwable error) {
        if (error instanceof HttpConnectTimeoutException) {
            return "连接 chatgpt.com 超时——请开启代理（系统代理或 TUN 模式）后重试";
        }
        if (error instanceof HttpTimeoutException) return "请求超时";
        if (error instanceof ConnectException) return "无法连接服务器";
        return "网络错误: " + error.getMessage();
    }

    private static int intHeader(HttpHeaders headers, String name, int fallback) {
        String value = headers.firstValue(name).orElse("");
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long longHeader(HttpHeaders headers, String name, long fallback) {
        String value = headers.firstValue(name).orElse("");
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String truncate(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    private static String string(JsonObject json, String key, String fallback) {
        return json != null && json.has(key) && json.get(key).isJsonPrimitive()
                ? json.get(key).getAsString() : fallback;
    }
}
