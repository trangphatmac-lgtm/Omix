package cn.omix.util.ai.codex;

import cn.omix.Client;
import cn.omix.security.SafeStorage;
import cn.omix.util.llm.LlmConfigManager;
import cn.omix.util.llm.LlmProviderConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Configuration for the Codex Agent's generic API channel (OpenAI Chat / Responses, Anthropic, Gemini).
 * API keys are encrypted on disk with {@link SafeStorage} and stored with owner-only permissions when supported.
 */
public final class CodexApiProviderConfig {
    private CodexApiProtocol protocol = CodexApiProtocol.OPENAI_CHAT;
    private String apiKey = "";
    private String baseUrl = CodexApiProtocol.OPENAI_CHAT.defaultBaseUrl();
    private String selectedModel = "";
    private String effort = "high";
    private boolean enabled;
    private List<CodexApiModel> models = new ArrayList<>();

    public CodexApiProtocol protocol() {
        return protocol;
    }

    public void protocol(CodexApiProtocol protocol) {
        this.protocol = protocol == null ? CodexApiProtocol.OPENAI_CHAT : protocol;
    }

    public String apiKey() {
        return apiKey;
    }

    public void apiKey(String apiKey) {
        this.apiKey = apiKey == null ? "" : apiKey.strip();
    }

    public String baseUrl() {
        return baseUrl;
    }

    public void baseUrl(String baseUrl) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.strip();
    }

    public String selectedModel() {
        return selectedModel;
    }

    public void selectedModel(String selectedModel) {
        this.selectedModel = selectedModel == null ? "" : selectedModel.strip();
    }

    public String effort() {
        return effort == null || effort.isBlank() ? "high" : effort;
    }

    public void effort(String effort) {
        this.effort = effort == null || effort.isBlank() ? "high" : effort;
    }

    public boolean enabled() {
        return enabled;
    }

    public void enabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<CodexApiModel> models() {
        return List.copyOf(models);
    }

    public void models(List<CodexApiModel> models) {
        this.models = models == null ? new ArrayList<>() : new ArrayList<>(models);
        if (selectedModel.isBlank() && !this.models.isEmpty()) selectedModel = this.models.getFirst().id();
    }

    public boolean usable() {
        return enabled && !apiKey.isBlank() && !baseUrl.isBlank() && !selectedModel.isBlank();
    }

    public boolean configured() {
        return !apiKey.isBlank() && !baseUrl.isBlank() && !selectedModel.isBlank();
    }

    public String modelDisplay() {
        for (CodexApiModel model : models) {
            if (model.id().equals(selectedModel)) return model.displayName();
        }
        return selectedModel;
    }

    public CodexApiProviderConfig copy() {
        CodexApiProviderConfig copy = new CodexApiProviderConfig();
        copy.protocol = protocol;
        copy.apiKey = apiKey;
        copy.baseUrl = baseUrl;
        copy.selectedModel = selectedModel;
        copy.effort = effort;
        copy.enabled = enabled;
        copy.models = new ArrayList<>(models);
        return copy;
    }

    /**
     * Populates this config from a provider already configured in Omix's unified {@link LlmConfigManager}.
     * Returns the imported provider ID, or empty if no configured provider with an API key was found.
     */
    public Optional<String> importFromUnified(LlmConfigManager unified, String preferredProviderId) {
        if (unified == null) return Optional.empty();
        LlmProviderConfig chosen = null;
        if (preferredProviderId != null && !preferredProviderId.isBlank()) {
            chosen = unified.provider(preferredProviderId).orElse(null);
        }
        if (chosen == null) {
            for (LlmProviderConfig candidate : unified.providers().values()) {
                if (unified.resolveApiKey(candidate).filter(key -> !key.isBlank()).isPresent()) {
                    chosen = candidate;
                    break;
                }
            }
        }
        if (chosen == null) return Optional.empty();
        Optional<String> key = unified.resolveApiKey(chosen);
        if (key.isEmpty() || key.get().isBlank()) return Optional.empty();
        this.protocol = CodexApiProtocol.fromUnified(chosen.protocol());
        this.apiKey = key.get().strip();
        this.baseUrl = chosen.baseUrl();
        List<CodexApiModel> imported = new ArrayList<>();
        for (String modelId : chosen.models()) {
            if (modelId != null && !modelId.isBlank()) {
                imported.add(new CodexApiModel(modelId, modelId, 0));
            }
        }
        this.models = imported;
        if (!imported.isEmpty()) {
            this.selectedModel = imported.getFirst().id();
        }
        return Optional.of(chosen.id());
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("version", 1);
        json.addProperty("protocol", protocol.name());
        json.addProperty("api_key", apiKey.isBlank() ? "" : SafeStorage.encrypt(apiKey, SafeStorage.Mode.HEAVY));
        json.addProperty("base_url", baseUrl);
        json.addProperty("selected_model", selectedModel);
        json.addProperty("effort", effort);
        json.addProperty("enabled", enabled);
        JsonArray array = new JsonArray();
        for (CodexApiModel model : models) array.add(model.toJson());
        json.add("models", array);
        return json;
    }

    public static CodexApiProviderConfig fromJson(JsonObject json) {
        CodexApiProviderConfig config = new CodexApiProviderConfig();
        if (json == null) return config;
        config.protocol = CodexApiProtocol.from(string(json, "protocol"));
        config.apiKey = decryptOptional(stringOr(json, "api_key", ""));
        config.baseUrl = stringOr(json, "base_url", config.protocol.defaultBaseUrl());
        config.selectedModel = stringOr(json, "selected_model", "");
        config.effort = stringOr(json, "effort", "high");
        config.enabled = json.has("enabled") && json.get("enabled").getAsBoolean();
        if (json.has("models") && json.get("models").isJsonArray()) {
            List<CodexApiModel> models = new ArrayList<>();
            for (var element : json.getAsJsonArray("models")) {
                if (!element.isJsonObject()) continue;
                CodexApiModel model = CodexApiModel.fromJson(element.getAsJsonObject());
                if (model != null) models.add(model);
            }
            config.models = models;
        }
        return config;
    }

    public static CodexApiProviderConfig load(Path file) {
        if (file == null || !Files.isRegularFile(file)) return new CodexApiProviderConfig();
        try {
            return fromJson(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject());
        } catch (Exception e) {
            if (Client.logger != null) Client.logger.warn("Could not read Codex API provider config", e);
            return new CodexApiProviderConfig();
        }
    }

    public void save(Path file) throws IOException {
        if (file == null) throw new IOException("无法访问客户端目录");
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        Files.writeString(file, toJson().toString(), StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
        }
    }

    private static String decryptOptional(String stored) {
        if (stored == null || stored.isBlank()) return "";
        try {
            return SafeStorage.decrypt(stored).strip();
        } catch (IllegalArgumentException ignored) {
            return stored.strip();
        }
    }

    private static String string(JsonObject json, String key) {
        return json != null && json.has(key) && json.get(key).isJsonPrimitive()
                ? json.get(key).getAsString() : null;
    }

    private static String stringOr(JsonObject json, String key, String fallback) {
        String value = string(json, key);
        return value == null ? fallback : value;
    }
}
