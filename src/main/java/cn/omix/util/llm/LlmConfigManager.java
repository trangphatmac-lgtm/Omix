package cn.omix.util.llm;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Unified LLM model and API-key configuration manager shared by both native Java in-game modules
 * (Translation, AutoL, etc.) and DeepSeek Harness ({@code dsh}).
 *
 * <p>Both systems read and hot-reload {@code $DSH_HOME/settings.yaml} and
 * {@code $DSH_HOME/.credentials.yaml}, so changes made via {@code .ai apikey} / {@code .ai provider} /
 * {@code .ai model} or via the Harness Web UI immediately take effect in both systems without
 * requiring Node.js to be running.
 */
public final class LlmConfigManager {
    private static final String SETTINGS_FILENAME = "settings.yaml";
    private static final String NS_DEEPSEEK = "llm-deepseek";
    private static final String NS_PI_AI = "llm-pi-ai";
    private static final Pattern PROVIDER_ID_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");

    private final Path dshHome;
    private final Path settingsFile;
    private final LlmCredentialStore credentials;
    private final Function<String, String> envLookup;

    private LlmYamlFile.FileStamp lastSettingsStamp = LlmYamlFile.FileStamp.ABSENT;
    private Map<String, Object> settingsRoot = new LinkedHashMap<>();
    private Map<String, LlmProviderConfig> resolvedProviders = Map.of();
    private final Map<String, List<String>> discoveredModels = new LinkedHashMap<>();
    private long revision = 1L;

    public LlmConfigManager(Path dshHome) {
        this(dshHome, System::getenv);
    }

    public LlmConfigManager(Path dshHome, Function<String, String> envLookup) {
        this.dshHome = Objects.requireNonNull(dshHome, "dshHome").toAbsolutePath().normalize();
        this.settingsFile = this.dshHome.resolve(SETTINGS_FILENAME);
        this.envLookup = Objects.requireNonNull(envLookup, "envLookup");
        this.credentials = new LlmCredentialStore(this.dshHome, this.envLookup);
        reloadInternal(true);
    }

    public Path dshHome() {
        return dshHome;
    }

    public Path settingsFile() {
        return settingsFile;
    }

    public LlmCredentialStore credentials() {
        return credentials;
    }

    /** Reload if external changes occurred (e.g. edited in Harness Web UI) and return current revision. */
    public synchronized long revision() {
        reloadInternal(false);
        return revision;
    }

    public synchronized Map<String, LlmProviderConfig> providers() {
        reloadInternal(false);
        return resolvedProviders;
    }

    public synchronized Optional<LlmProviderConfig> provider(String providerId) {
        if (providerId == null || providerId.isBlank()) return Optional.empty();
        reloadInternal(false);
        return Optional.ofNullable(resolvedProviders.get(providerId));
    }

    /** Catalog of active provider IDs to ordered, deduplicated model IDs. */
    public synchronized Map<String, List<String>> modelCatalog() {
        reloadInternal(false);
        Map<String, List<String>> catalog = new LinkedHashMap<>();
        for (Map.Entry<String, LlmProviderConfig> entry : resolvedProviders.entrySet()) {
            String providerId = entry.getKey();
            LinkedHashSet<String> models = new LinkedHashSet<>(entry.getValue().models());
            List<String> extra = discoveredModels.get(providerId);
            if (extra != null) models.addAll(extra);
            catalog.put(providerId, List.copyOf(models));
        }
        return Collections.unmodifiableMap(catalog);
    }

    public synchronized LlmCredentialStore.Status describeApiKey(String providerId) {
        reloadInternal(false);
        String ref = resolveApiKeyEnvForDisplay(providerId);
        return credentials.describe(ref);
    }

    public synchronized boolean hasApiKey(String providerId) {
        reloadInternal(false);
        LlmProviderConfig config = resolvedProviders.get(providerId);
        if (config == null) {
            String ref = resolveApiKeyEnvForDisplay(providerId);
            return credentials.describe(ref).configured();
        }
        if (config.apiKeyEnv() == null || config.apiKeyEnv().isBlank()) {
            // Route intentionally declares no credential ref (e.g. local unauthenticated server).
            return true;
        }
        return credentials.describe(config.apiKeyEnv()).configured();
    }

    public synchronized Optional<String> resolveApiKey(LlmProviderConfig provider) {
        Objects.requireNonNull(provider, "provider");
        reloadInternal(false);
        if (provider.apiKeyEnv() == null || provider.apiKeyEnv().isBlank()) {
            return Optional.empty();
        }
        return credentials.resolve(provider.apiKeyEnv());
    }

    /**
     * Configure an API key for {@code providerId} in the unified credential store and ensure
     * the provider route is registered in {@code settings.yaml} so both Java and dsh pick it up.
     *
     * @return the credential status after saving (useful for warning if an env var shadows the file value)
     */
    public synchronized LlmCredentialStore.Status setApiKey(String providerId, String apiKey) {
        String id = validateProviderId(providerId);
        String normalizedKey = LlmCredentialStore.normalizeApiKey(apiKey);
        reloadInternal(false);

        String ref;
        if (LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(id)) {
            LlmProviderConfig current = resolvedProviders.get(id);
            ref = current != null && current.apiKeyEnv() != null
                    ? current.apiKeyEnv()
                    : LlmBuiltinProviders.DEEPSEEK_DEFAULT_API_KEY_ENV;
        } else {
            LlmProviderConfig existing = resolvedProviders.get(id);
            Optional<LlmBuiltinProviders.BuiltinSpec> builtin = LlmBuiltinProviders.find(id);
            if (existing == null && builtin.isEmpty()) {
                throw new IllegalArgumentException(
                        "Unknown provider '" + id + "'. Add it first with: .ai provider add " + id + " <baseUrl> [protocol] [model]");
            }
            ref = existing != null && existing.apiKeyEnv() != null
                    ? existing.apiKeyEnv()
                    : LlmBuiltinProviders.deriveApiKeyEnv(id);
            String finalRef = ref;
            mutateSettings(root -> {
                Map<String, Object> providersMap = ensurePiAiProvidersMap(root);
                Map<String, Object> entry = asMutableStringMap(providersMap.get(id));
                if (!finalRef.equals(entry.get("apiKeyEnv"))) {
                    entry.put("apiKeyEnv", finalRef);
                    providersMap.put(id, entry);
                }
            });
        }

        credentials.set(ref, normalizedKey);
        bumpRevision();
        return credentials.describe(ref);
    }

    /** Clear the stored API key for {@code providerId} from {@code .credentials.yaml}. */
    public synchronized boolean clearApiKey(String providerId) {
        String id = validateProviderId(providerId);
        reloadInternal(false);
        String ref = resolveApiKeyEnvForDisplay(id);
        boolean removed = credentials.unset(ref);
        if (removed) bumpRevision();
        return removed;
    }

    /** Update or reset {@code baseURL} for an existing or built-in provider in {@code settings.yaml}. */
    public synchronized LlmProviderConfig setBaseUrl(String providerId, String baseUrlOrNull) {
        String id = validateProviderId(providerId);
        String normalizedUrl = baseUrlOrNull == null ? null : normalizeBaseUrl(baseUrlOrNull);
        reloadInternal(false);

        if (LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(id)) {
            mutateSettings(root -> {
                Map<String, Object> section = asMutableStringMap(root.get(NS_DEEPSEEK));
                if (normalizedUrl == null) {
                    section.remove("baseURL");
                } else {
                    section.put("baseURL", normalizedUrl);
                }
                if (section.isEmpty()) root.remove(NS_DEEPSEEK);
                else root.put(NS_DEEPSEEK, section);
            });
        } else {
            if (!resolvedProviders.containsKey(id) && LlmBuiltinProviders.find(id).isEmpty()) {
                throw new IllegalArgumentException("Unknown provider '" + id + "'. Add it first with .ai provider add.");
            }
            mutateSettings(root -> {
                Map<String, Object> providersMap = ensurePiAiProvidersMap(root);
                Map<String, Object> entry = asMutableStringMap(providersMap.get(id));
                if (normalizedUrl == null) {
                    entry.remove("baseURL");
                } else {
                    entry.put("baseURL", normalizedUrl);
                }
                providersMap.put(id, entry);
            });
        }
        return provider(id).orElseThrow();
    }

    /**
     * Add or update a provider in {@code settings.yaml} so both native Java modules and dsh can use it.
     */
    public synchronized LlmProviderConfig addOrUpdateProvider(
            String providerId,
            String baseUrl,
            LlmProtocol protocol,
            List<String> models
    ) {
        String id = validateProviderId(providerId);
        String normalizedUrl = normalizeBaseUrl(baseUrl);
        Objects.requireNonNull(protocol, "protocol");
        List<String> cleanModels = cleanModelIds(models);
        reloadInternal(false);

        if (LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(id)) {
            if (protocol != LlmProtocol.ANTHROPIC_MESSAGES && protocol != LlmProtocol.OPENAI_COMPLETIONS) {
                throw new IllegalArgumentException(
                        "deepseek-official only supports anthropic-messages (messages) or openai-completions (chat-completions).");
            }
            mutateSettings(root -> {
                Map<String, Object> section = asMutableStringMap(root.get(NS_DEEPSEEK));
                section.put("protocol", protocol == LlmProtocol.OPENAI_COMPLETIONS ? "chat-completions" : "messages");
                section.put("baseURL", normalizedUrl);
                if (!cleanModels.isEmpty()) {
                    section.put("models", toYamlModelList(cleanModels));
                }
                root.put(NS_DEEPSEEK, section);
            });
        } else {
            boolean isBuiltin = LlmBuiltinProviders.find(id).isPresent();
            if (!isBuiltin && !protocol.dshCustomSupported()) {
                throw new IllegalArgumentException(
                        "Custom provider '" + id + "' only supports openai-completions, openai-responses, or anthropic-messages (so DeepSeek Harness stays compatible).");
            }
            if (!isBuiltin && cleanModels.isEmpty()) {
                LlmProviderConfig existing = resolvedProviders.get(id);
                if (existing == null || existing.models().isEmpty()) {
                    throw new IllegalArgumentException(
                            "Custom provider '" + id + "' requires at least one model ID.");
                }
            }
            mutateSettings(root -> {
                Map<String, Object> providersMap = ensurePiAiProvidersMap(root);
                Map<String, Object> entry = asMutableStringMap(providersMap.get(id));
                entry.put("baseURL", normalizedUrl);
                if (protocol.dshCustomSupported()) {
                    entry.put("api", protocol.id());
                } else {
                    entry.remove("api");
                }
                if (!entry.containsKey("displayName") && !isBuiltin) {
                    entry.put("displayName", id);
                }
                if (!cleanModels.isEmpty()) {
                    entry.put("models", mergeModelEntries(entry.get("models"), cleanModels));
                }
                providersMap.put(id, entry);
            });
        }
        return provider(id).orElseThrow();
    }

    /** Remove a {@code llm-pi-ai} provider from {@code settings.yaml} and clean up its derived API key if owned. */
    public synchronized boolean removeProvider(String providerId) {
        String id = validateProviderId(providerId);
        if (LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(id)) {
            throw new IllegalArgumentException("deepseek-official is a built-in route and cannot be removed; use .ai apikey deepseek-official clear instead.");
        }
        reloadInternal(false);
        LlmProviderConfig existing = resolvedProviders.get(id);
        if (existing == null) return false;

        boolean[] removed = {false};
        mutateSettings(root -> {
            Map<String, Object> piAi = asMutableStringMap(root.get(NS_PI_AI));
            Map<String, Object> providersMap = asMutableStringMap(piAi.get("providers"));
            if (providersMap.remove(id) != null) {
                removed[0] = true;
                if (providersMap.isEmpty()) {
                    piAi.remove("providers");
                } else {
                    piAi.put("providers", providersMap);
                }
                if (piAi.isEmpty()) root.remove(NS_PI_AI);
                else root.put(NS_PI_AI, piAi);
            }
        });
        discoveredModels.remove(id);
        String derivedRef = LlmBuiltinProviders.deriveApiKeyEnv(id);
        if (removed[0] && derivedRef.equals(existing.apiKeyEnv())) {
            credentials.unset(derivedRef);
        }
        return removed[0];
    }

    /** Add a model ID to a provider's persisted model list in {@code settings.yaml}. */
    public synchronized List<String> addModel(String providerId, String modelId) {
        String id = validateProviderId(providerId);
        String cleanModel = validateModelId(modelId);
        reloadInternal(false);

        if (LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(id)) {
            LlmProviderConfig current = resolvedProviders.get(id);
            List<String> base = current != null ? current.models() : LlmBuiltinProviders.DEEPSEEK_DEFAULT_MODELS;
            mutateSettings(root -> {
                Map<String, Object> section = asMutableStringMap(root.get(NS_DEEPSEEK));
                List<Map<String, Object>> list = readExistingModelObjects(section.get("models"), base);
                if (list.stream().noneMatch(m -> cleanModel.equals(m.get("id")))) {
                    Map<String, Object> added = new LinkedHashMap<>();
                    added.put("id", cleanModel);
                    list.add(added);
                }
                section.put("models", list);
                root.put(NS_DEEPSEEK, section);
            });
        } else {
            LlmProviderConfig current = resolvedProviders.get(id);
            Optional<LlmBuiltinProviders.BuiltinSpec> builtin = LlmBuiltinProviders.find(id);
            if (current == null && builtin.isEmpty()) {
                throw new IllegalArgumentException("Unknown provider '" + id + "'. Add it first with .ai provider add.");
            }
            List<String> base = current != null ? current.models() : builtin.get().defaultModels();
            mutateSettings(root -> {
                Map<String, Object> providersMap = ensurePiAiProvidersMap(root);
                Map<String, Object> entry = asMutableStringMap(providersMap.get(id));
                List<Map<String, Object>> list = readExistingModelObjects(entry.get("models"), base);
                if (list.stream().noneMatch(m -> cleanModel.equals(m.get("id")))) {
                    Map<String, Object> added = new LinkedHashMap<>();
                    added.put("id", cleanModel);
                    list.add(added);
                }
                entry.put("models", list);
                providersMap.put(id, entry);
            });
        }
        return provider(id).map(LlmProviderConfig::models).orElse(List.of());
    }

    /** Remove a model ID from a provider's persisted model list in {@code settings.yaml}. */
    public synchronized boolean removeModel(String providerId, String modelId) {
        String id = validateProviderId(providerId);
        String cleanModel = validateModelId(modelId);
        reloadInternal(false);

        boolean[] removed = {false};
        if (LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(id)) {
            LlmProviderConfig current = resolvedProviders.get(id);
            List<String> base = current != null ? current.models() : LlmBuiltinProviders.DEEPSEEK_DEFAULT_MODELS;
            mutateSettings(root -> {
                Map<String, Object> section = asMutableStringMap(root.get(NS_DEEPSEEK));
                List<Map<String, Object>> list = readExistingModelObjects(section.get("models"), base);
                removed[0] = list.removeIf(m -> cleanModel.equals(m.get("id")));
                if (removed[0]) {
                    if (list.isEmpty()) section.remove("models");
                    else section.put("models", list);
                    if (section.isEmpty()) root.remove(NS_DEEPSEEK);
                    else root.put(NS_DEEPSEEK, section);
                }
            });
        } else {
            LlmProviderConfig current = resolvedProviders.get(id);
            if (current == null) return false;
            mutateSettings(root -> {
                Map<String, Object> providersMap = ensurePiAiProvidersMap(root);
                Map<String, Object> entry = asMutableStringMap(providersMap.get(id));
                List<Map<String, Object>> list = readExistingModelObjects(entry.get("models"), current.models());
                if (list.size() <= 1 && !current.builtin() && list.stream().anyMatch(m -> cleanModel.equals(m.get("id")))) {
                    throw new IllegalArgumentException("Custom provider '" + id + "' must keep at least one model.");
                }
                removed[0] = list.removeIf(m -> cleanModel.equals(m.get("id")));
                if (removed[0]) {
                    if (list.isEmpty()) entry.remove("models");
                    else entry.put("models", list);
                    providersMap.put(id, entry);
                }
            });
        }
        return removed[0];
    }

    /** Cache dynamically discovered remote models (non-persistent runtime enrichment). */
    public synchronized void cacheDiscoveredModels(String providerId, List<String> models) {
        List<String> clean = cleanModelIds(models);
        if (clean.isEmpty()) return;
        discoveredModels.put(providerId, clean);
        bumpRevision();
    }

    /** Active provider IDs followed by remaining built-in provider IDs for command tab completion. */
    public synchronized List<String> knownProviderIds() {
        reloadInternal(false);
        LinkedHashSet<String> ids = new LinkedHashSet<>(resolvedProviders.keySet());
        ids.addAll(LlmBuiltinProviders.all().keySet());
        return List.copyOf(ids);
    }

    public synchronized boolean isKnownProvider(String candidate) {
        if (candidate == null || candidate.isBlank()) return false;
        reloadInternal(false);
        return resolvedProviders.containsKey(candidate) || LlmBuiltinProviders.find(candidate).isPresent();
    }

    public static String validateProviderId(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            throw new IllegalArgumentException("Provider ID cannot be empty.");
        }
        String trimmed = providerId.trim();
        if (!PROVIDER_ID_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid provider ID '" + trimmed + "': use letters, digits, '.', '_', or '-'.");
        }
        return trimmed;
    }

    public static String validateModelId(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            throw new IllegalArgumentException("Model ID cannot be empty.");
        }
        String trimmed = modelId.trim();
        if (trimmed.length() > 256 || trimmed.chars().anyMatch(ch -> ch < 0x21 || ch == 0x7F)) {
            throw new IllegalArgumentException("Model ID must be 1–256 printable non-whitespace characters.");
        }
        return trimmed;
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Base URL cannot be empty.");
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Invalid base URL: " + raw, error);
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException("Base URL must be an HTTP(S) URL without credentials, query, or fragment.");
        }
        return trimmed;
    }

    private String resolveApiKeyEnvForDisplay(String providerId) {
        LlmProviderConfig config = resolvedProviders.get(providerId);
        if (config != null && config.apiKeyEnv() != null && !config.apiKeyEnv().isBlank()) {
            return config.apiKeyEnv();
        }
        return LlmBuiltinProviders.find(providerId)
                .map(LlmBuiltinProviders.BuiltinSpec::defaultApiKeyEnv)
                .orElseGet(() -> LlmBuiltinProviders.deriveApiKeyEnv(providerId));
    }

    private void reloadInternal(boolean initial) {
        boolean credsChanged = credentials.reloadIfChanged();
        LlmYamlFile.FileStamp currentStamp = LlmYamlFile.stamp(settingsFile);
        boolean settingsChanged = initial || !currentStamp.equals(lastSettingsStamp);
        if (settingsChanged) {
            lastSettingsStamp = currentStamp;
            if (!currentStamp.exists()) {
                settingsRoot = new LinkedHashMap<>();
            } else {
                try {
                    settingsRoot = LlmYamlFile.readMap(settingsFile);
                } catch (IOException ignored) {
                    // Retain last good configuration on transient external parse errors.
                }
            }
            resolvedProviders = buildProviders(settingsRoot);
        }
        if (!initial && (credsChanged || settingsChanged)) {
            bumpRevision();
        }
    }

    private void bumpRevision() {
        revision++;
    }

    @FunctionalInterface
    private interface SettingsMutation {
        void apply(Map<String, Object> root);
    }

    private void mutateSettings(SettingsMutation mutation) {
        try {
            LlmYamlFile.withFileLock(settingsFile, () -> {
                Map<String, Object> fresh = LlmYamlFile.readMap(settingsFile);
                mutation.apply(fresh);
                LlmYamlFile.writeAtomic(settingsFile, LlmYamlFile.dumpMap(fresh), false);
                settingsRoot = fresh;
                lastSettingsStamp = LlmYamlFile.stamp(settingsFile);
                resolvedProviders = buildProviders(settingsRoot);
                bumpRevision();
                return null;
            });
        } catch (IOException error) {
            throw new IllegalStateException("Failed to save settings.yaml: " + error.getMessage(), error);
        }
    }

    private Map<String, LlmProviderConfig> buildProviders(Map<String, Object> root) {
        Map<String, LlmProviderConfig> result = new LinkedHashMap<>();
        result.put(LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID, resolveDeepSeekOfficial(asStringMap(root.get(NS_DEEPSEEK))));

        Map<String, Object> piAi = asStringMap(root.get(NS_PI_AI));
        Map<String, Object> configuredProviders = asStringMap(piAi.get("providers"));
        for (Map.Entry<String, Object> entry : configuredProviders.entrySet()) {
            String providerId = entry.getKey();
            if (providerId == null || providerId.isBlank() || LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID.equals(providerId)) {
                continue;
            }
            LlmProviderConfig resolved = resolvePiAiProvider(providerId, asStringMap(entry.getValue()));
            if (resolved != null) {
                result.put(providerId, resolved);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private LlmProviderConfig resolveDeepSeekOfficial(Map<String, Object> section) {
        String protocolRaw = stringField(section, "protocol");
        LlmProtocol protocol = "chat-completions".equalsIgnoreCase(protocolRaw)
                ? LlmProtocol.OPENAI_COMPLETIONS
                : LlmProtocol.ANTHROPIC_MESSAGES;
        String envBaseUrl = envLookup.apply("DEEPSEEK_BASE_URL");
        String configuredBaseUrl = stringField(section, "baseURL");
        String baseUrl = configuredBaseUrl != null ? stripTrailingSlashes(configuredBaseUrl)
                : envBaseUrl != null && !envBaseUrl.isBlank() ? stripTrailingSlashes(envBaseUrl.trim())
                : protocol == LlmProtocol.OPENAI_COMPLETIONS
                ? LlmBuiltinProviders.DEEPSEEK_CHAT_BASE_URL
                : LlmBuiltinProviders.DEEPSEEK_MESSAGES_BASE_URL;
        String apiKeyEnv = stringField(section, "apiKeyEnv");
        if (apiKeyEnv == null || !LlmCredentialStore.isValidRef(apiKeyEnv)) {
            apiKeyEnv = LlmBuiltinProviders.DEEPSEEK_DEFAULT_API_KEY_ENV;
        }
        List<String> models = extractModelIds(section.get("models"));
        if (models.isEmpty()) {
            models = LlmBuiltinProviders.DEEPSEEK_DEFAULT_MODELS;
        }
        return new LlmProviderConfig(
                LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID,
                "DeepSeek",
                protocol,
                baseUrl,
                apiKeyEnv,
                models,
                Map.of(),
                true,
                true
        );
    }

    private LlmProviderConfig resolvePiAiProvider(String providerId, Map<String, Object> section) {
        Optional<LlmBuiltinProviders.BuiltinSpec> builtin = LlmBuiltinProviders.find(providerId);
        String apiRaw = stringField(section, "api");
        LlmProtocol protocol = apiRaw != null
                ? LlmProtocol.parseOrDefault(apiRaw, builtin.map(LlmBuiltinProviders.BuiltinSpec::protocol).orElse(LlmProtocol.OPENAI_COMPLETIONS))
                : builtin.map(LlmBuiltinProviders.BuiltinSpec::protocol).orElse(LlmProtocol.OPENAI_COMPLETIONS);

        String baseUrlRaw = stringField(section, "baseURL");
        String baseUrl = baseUrlRaw != null
                ? stripTrailingSlashes(baseUrlRaw)
                : builtin.map(LlmBuiltinProviders.BuiltinSpec::baseUrl).orElse(null);
        if (baseUrl == null || baseUrl.isBlank()) {
            return null;
        }

        String displayName = stringField(section, "displayName");
        if (displayName == null) {
            displayName = builtin.map(LlmBuiltinProviders.BuiltinSpec::displayName).orElse(providerId);
        }

        String apiKeyEnv = stringField(section, "apiKeyEnv");
        if (apiKeyEnv != null && !LlmCredentialStore.isValidRef(apiKeyEnv)) {
            apiKeyEnv = null;
        }

        LinkedHashSet<String> modelSet = new LinkedHashSet<>();
        List<String> configuredModels = extractModelIds(section.get("models"));
        if (!configuredModels.isEmpty()) {
            modelSet.addAll(configuredModels);
        } else if (builtin.isPresent()) {
            modelSet.addAll(builtin.get().defaultModels());
        }
        Map<String, Object> overrides = asStringMap(section.get("modelOverrides"));
        modelSet.addAll(overrides.keySet());

        Map<String, String> headers = new LinkedHashMap<>();
        Map<String, Object> rawHeaders = asStringMap(section.get("headers"));
        for (Map.Entry<String, Object> header : rawHeaders.entrySet()) {
            if (header.getValue() instanceof String value && !header.getKey().isBlank()) {
                headers.put(header.getKey(), value);
            }
        }

        return new LlmProviderConfig(
                providerId,
                displayName,
                protocol,
                baseUrl,
                apiKeyEnv,
                List.copyOf(modelSet),
                headers,
                false,
                builtin.isPresent()
        );
    }

    private static Map<String, Object> ensurePiAiProvidersMap(Map<String, Object> root) {
        Map<String, Object> piAi = asMutableStringMap(root.get(NS_PI_AI));
        Map<String, Object> providersMap = asMutableStringMap(piAi.get("providers"));
        piAi.put("providers", providersMap);
        root.put(NS_PI_AI, piAi);
        return providersMap;
    }

    private static List<String> extractModelIds(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (Object item : list) {
            if (item instanceof String str && !str.isBlank()) {
                ids.add(str.trim());
            } else if (item instanceof Map<?, ?> map) {
                Object id = map.get("id");
                if (id instanceof String str && !str.isBlank()) {
                    ids.add(str.trim());
                }
            }
        }
        return List.copyOf(ids);
    }

    private static List<Map<String, Object>> toYamlModelList(List<String> ids) {
        List<Map<String, Object>> result = new ArrayList<>(ids.size());
        for (String id : ids) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            result.add(item);
        }
        return result;
    }

    private static List<Map<String, Object>> mergeModelEntries(Object existingRaw, List<String> requestedIds) {
        Map<String, Map<String, Object>> existingById = new LinkedHashMap<>();
        if (existingRaw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> copy = asMutableStringMap(map);
                    Object id = copy.get("id");
                    if (id instanceof String str && !str.isBlank()) {
                        existingById.put(str.trim(), copy);
                    }
                }
            }
        }
        List<Map<String, Object>> merged = new ArrayList<>();
        for (String id : requestedIds) {
            Map<String, Object> preserved = existingById.get(id);
            if (preserved != null) {
                merged.add(preserved);
            } else {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", id);
                merged.add(entry);
            }
        }
        return merged;
    }

    private static List<Map<String, Object>> readExistingModelObjects(Object existingRaw, List<String> fallbackIds) {
        List<Map<String, Object>> list = new ArrayList<>();
        if (existingRaw instanceof List<?> rawList && !rawList.isEmpty()) {
            for (Object item : rawList) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> copy = asMutableStringMap(map);
                    if (copy.get("id") instanceof String str && !str.isBlank()) {
                        list.add(copy);
                    }
                } else if (item instanceof String str && !str.isBlank()) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("id", str.trim());
                    list.add(entry);
                }
            }
            if (!list.isEmpty()) return list;
        }
        return toYamlModelList(fallbackIds);
    }

    private static List<String> cleanModelIds(List<String> models) {
        if (models == null || models.isEmpty()) return List.of();
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String model : models) {
            if (model != null && !model.isBlank()) {
                set.add(validateModelId(model));
            }
        }
        return List.copyOf(set);
    }

    private static String stringField(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value instanceof String str && !str.isBlank()) {
            return str.trim();
        }
        return null;
    }

    private static Map<String, Object> asStringMap(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) return Map.of();
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() != null) copy.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return copy;
    }

    private static Map<String, Object> asMutableStringMap(Object raw) {
        return new LinkedHashMap<>(asStringMap(raw));
    }

    private static String stripTrailingSlashes(String url) {
        String value = url.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }
}
