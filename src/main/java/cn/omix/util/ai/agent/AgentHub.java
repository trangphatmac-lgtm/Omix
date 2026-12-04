package cn.omix.util.ai.agent;

import cn.omix.Client;
import cn.omix.util.ai.AgentBridgeDelegate;
import cn.omix.util.ai.codex.CodexAgentBackend;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Central multi-frontend × multi-backend coordinator.
 * Decouples all Agent frontends (DeepSeek Harness Web UI, Codex GUI, ZCode GUI)
 * from all Agent backends (DeepSeek Harness Backend, Codex Agent Backend), allowing
 * live cross-selection in any combination.
 */
public final class AgentHub implements AgentBridgeDelegate, AutoCloseable {
    private final Path stateFile;
    private final CodexAgentBackend codexBackend;
    private final HarnessAgentBackend harnessBackend;

    private volatile AgentFrontendType activeFrontend = AgentFrontendType.HARNESS;
    private volatile AgentBackendType activeBackend = AgentBackendType.HARNESS;
    private volatile Consumer<AgentFrontendType> frontendOpener;
    private volatile BiConsumer<AgentFrontendType, AgentBackendType> selectionListener;

    public AgentHub(Path aiRoot, CodexAgentBackend codexBackend, HarnessAgentBackend harnessBackend) {
        this.stateFile = aiRoot.toAbsolutePath().normalize().resolve("agent-hub.json");
        this.codexBackend = codexBackend;
        this.harnessBackend = harnessBackend;
        loadState();
    }

    public CodexAgentBackend codexBackend() {
        return codexBackend;
    }

    public HarnessAgentBackend harnessBackend() {
        return harnessBackend;
    }

    public AgentBackend backend(AgentBackendType type) {
        return type == AgentBackendType.CODEX ? codexBackend : harnessBackend;
    }

    public AgentBackend activeBackend() {
        return backend(activeBackend);
    }

    public AgentBackendType activeBackendType() {
        return activeBackend;
    }

    public AgentFrontendType activeFrontendType() {
        return activeFrontend;
    }

    public void setFrontendOpener(Consumer<AgentFrontendType> opener) {
        this.frontendOpener = opener;
    }

    public void setSelectionListener(BiConsumer<AgentFrontendType, AgentBackendType> listener) {
        this.selectionListener = listener;
    }

    public synchronized void setActiveFrontend(AgentFrontendType frontend) {
        setActiveFrontend(frontend, true);
    }

    public synchronized void setActiveFrontend(AgentFrontendType frontend, boolean notifyListener) {
        if (frontend == null || frontend == activeFrontend) return;
        activeFrontend = frontend;
        saveState();
        if (notifyListener && selectionListener != null) {
            selectionListener.accept(activeFrontend, activeBackend);
        }
    }

    public synchronized void setActiveBackend(AgentBackendType backend) {
        setActiveBackend(backend, true);
    }

    public synchronized void setActiveBackend(AgentBackendType backend, boolean notifyListener) {
        if (backend == null || backend == activeBackend) return;
        activeBackend = backend;
        saveState();
        backend(backend).ensureLoaded();
        if (notifyListener && selectionListener != null) {
            selectionListener.accept(activeFrontend, activeBackend);
        }
    }

    public void openActiveFrontend() {
        openFrontend(activeFrontend);
    }

    public void openFrontend(AgentFrontendType frontend) {
        if (frontend == null) frontend = activeFrontend;
        setActiveFrontend(frontend);
        Consumer<AgentFrontendType> opener = this.frontendOpener;
        if (opener != null) opener.accept(frontend);
    }

    // ---- AgentBridgeDelegate (exposed to DeepSeek Harness plugin over AiBridgeServer) ---------

    @Override
    public JsonObject stateJson() {
        codexBackend.ensureLoaded();
        JsonObject root = new JsonObject();
        root.addProperty("ok", true);
        root.addProperty("activeBackend", activeBackend.id());
        root.addProperty("activeFrontend", activeFrontend.id());

        JsonObject codex = new JsonObject();
        codex.addProperty("state", codexBackend.state().name());
        codex.addProperty("statusDetail", codexBackend.statusDetail());
        codex.addProperty("providerName", codexBackend.providerName());
        codex.addProperty("providerDetail", codexBackend.providerDetail());
        codex.addProperty("selectedModel", codexBackend.rawModelId());
        codex.addProperty("selectedModelDisplay", codexBackend.selectedModelDisplay());
        codex.addProperty("effort", codexBackend.effort());
        codex.addProperty("defaultEffort", codexBackend.defaultEffort());
        JsonArray efforts = new JsonArray();
        for (String e : codexBackend.supportedEfforts()) efforts.add(e);
        codex.add("efforts", efforts);
        JsonArray models = new JsonArray();
        for (AgentModelOption option : codexBackend.models()) {
            JsonObject m = new JsonObject();
            m.addProperty("id", option.id());
            m.addProperty("name", option.displayName());
            models.add(m);
        }
        codex.add("models", models);
        AgentUsage usage = codexBackend.usage();
        if (usage != null) {
            JsonObject u = new JsonObject();
            u.addProperty("plan", usage.plan());
            u.addProperty("primaryUsedPercent", usage.primaryUsedPercent());
            u.addProperty("primaryWindowMinutes", usage.primaryWindowMinutes());
            u.addProperty("primaryResetAt", usage.primaryResetAt());
            codex.add("usage", u);
        }
        root.add("codex", codex);
        return root;
    }

    @Override
    public JsonObject setBackend(String backend) {
        AgentBackendType parsed = AgentBackendType.parse(backend);
        if (parsed == null) throw new IllegalArgumentException("Unknown backend: " + backend);
        setActiveBackend(parsed);
        return stateJson();
    }

    @Override
    public JsonObject setFrontend(String frontend, boolean openNow) {
        AgentFrontendType parsed = AgentFrontendType.parse(frontend);
        if (parsed == null) throw new IllegalArgumentException("Unknown frontend: " + frontend);
        if (openNow) openFrontend(parsed);
        else setActiveFrontend(parsed);
        return stateJson();
    }

    @Override
    public JsonObject selectCodexModel(String model, String effort) {
        if (model != null && !model.isBlank()) codexBackend.selectModel(model);
        if (effort != null && !effort.isBlank()) codexBackend.setEffort(effort);
        return stateJson();
    }

    @Override
    public String startCodexTurn(String sessionId, String text, String model, String effort,
                                 AgentTurnListener listener) {
        return codexBackend.runExternalTurn(sessionId, text, model, effort, listener);
    }

    @Override
    public void cancelCodexTurn(String turnId) {
        codexBackend.cancelExternalTurn(turnId);
    }

    // ---- persistence --------------------------------------------------------------------------

    private void loadState() {
        if (!Files.isRegularFile(stateFile)) return;
        try {
            JsonObject json = JsonParser.parseString(Files.readString(stateFile, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            if (json.has("frontend") && json.get("frontend").isJsonPrimitive()) {
                AgentFrontendType f = AgentFrontendType.parse(json.get("frontend").getAsString());
                if (f != null) activeFrontend = f;
            }
            if (json.has("backend") && json.get("backend").isJsonPrimitive()) {
                AgentBackendType b = AgentBackendType.parse(json.get("backend").getAsString());
                if (b != null) activeBackend = b;
            }
        } catch (Exception e) {
            if (Client.logger != null) Client.logger.warn("Could not read agent-hub.json", e);
        }
    }

    private void saveState() {
        try {
            if (stateFile.getParent() != null) Files.createDirectories(stateFile.getParent());
            JsonObject json = new JsonObject();
            json.addProperty("frontend", activeFrontend.id());
            json.addProperty("backend", activeBackend.id());
            Files.writeString(stateFile, json.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            if (Client.logger != null) Client.logger.warn("Could not save agent-hub.json", e);
        }
    }

    @Override
    public void close() {
        codexBackend.close();
        harnessBackend.close();
    }
}
