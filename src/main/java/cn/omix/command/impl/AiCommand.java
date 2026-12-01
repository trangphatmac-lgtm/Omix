package cn.omix.command.impl;

import cn.omix.Client;
import cn.omix.command.Command;
import cn.omix.util.Util;
import cn.omix.util.ai.HarnessRuntime;
import cn.omix.util.llm.GameLlmService;
import cn.omix.util.llm.LlmBuiltinProviders;
import cn.omix.util.llm.LlmConfigManager;
import cn.omix.util.llm.LlmCredentialStore;
import cn.omix.util.llm.LlmProtocol;
import cn.omix.util.llm.LlmProviderConfig;
import im.webui.WebUiRuntime;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AiCommand extends Command {
    public AiCommand() {
        super(".ai [open/status/restart/apikey/provider/model/help]", "ai");
    }

    @Override
    public void execute(String[] arguments) {
        var web = WebUiRuntime.getInstance();
        String action = arguments.length == 1 ? "open" : arguments[1].toLowerCase(Locale.ROOT);
        try {
            switch (action) {
                case "open" -> {
                    requireMaxLength(arguments, 2);
                    sendHarnessLink(web);
                }
                case "restart" -> {
                    requireMaxLength(arguments, 2);
                    web.restartAi();
                    Util.logToChat("Restarting DeepSeek Harness…");
                }
                case "status" -> {
                    requireMaxLength(arguments, 2);
                    showStatus(web);
                }
                case "apikey" -> handleApiKey(arguments);
                case "provider" -> handleProvider(arguments);
                case "model" -> handleModel(arguments);
                case "help" -> showHelp();
                default -> showHelp();
            }
        } catch (IllegalArgumentException | IllegalStateException exception) {
            Util.logToChat("&c" + exception.getMessage());
        }
    }

    private void showStatus(WebUiRuntime web) {
        LlmConfigManager config = llmConfig();
        Map<String, LlmProviderConfig> providers = config.providers();
        long configuredKeys = providers.values().stream()
                .filter(provider -> config.hasApiKey(provider.id()))
                .count();
        Util.logToChat("Native Java LLM: &aREADY &f(" + providers.size() + " provider(s), "
                + configuredKeys + " ready for Translation/AutoL)");
        var runtime = web.getAiRuntime();
        Util.logToChat("DeepSeek Harness: " + runtime.getState() + " — " + runtime.getProgress().task());
        if (web.getAiFailure() != null) {
            Util.logToChat("&c" + web.getAiFailure().getMessage());
        }
    }

    private void handleApiKey(String[] arguments) {
        LlmConfigManager config = llmConfig();
        if (arguments.length == 2) {
            listApiKeys(config);
            return;
        }
        String third = arguments[2];
        String thirdLower = third.toLowerCase(Locale.ROOT);
        switch (thirdLower) {
            case "list" -> {
                requireMaxLength(arguments, 3);
                listApiKeys(config);
            }
            case "clear" -> {
                if (arguments.length > 4) {
                    throw new IllegalArgumentException("Usage: .ai apikey clear [provider]");
                }
                String target = arguments.length == 4 ? arguments[3] : LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID;
                clearApiKey(config, target);
            }
            case "set" -> {
                if (arguments.length == 4) {
                    saveApiKey(config, LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID, arguments[3]);
                } else if (arguments.length == 5) {
                    saveApiKey(config, arguments[3], arguments[4]);
                } else {
                    throw new IllegalArgumentException("Usage: .ai apikey set [provider] <key>");
                }
            }
            default -> {
                if (arguments.length == 3) {
                    if (config.isKnownProvider(third)) {
                        showSingleApiKey(config, third);
                    } else {
                        saveApiKey(config, LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID, third);
                    }
                } else if (arguments.length == 4) {
                    if (arguments[3].equalsIgnoreCase("clear")) {
                        clearApiKey(config, third);
                    } else {
                        saveApiKey(config, third, arguments[3]);
                    }
                } else {
                    throw new IllegalArgumentException("Usage: .ai apikey [provider] <key/clear>");
                }
            }
        }
    }

    private void listApiKeys(LlmConfigManager config) {
        Util.logToChat("&fUnified AI API keys (shared by Native Java LLM & DeepSeek Harness):");
        for (LlmProviderConfig provider : config.providers().values()) {
            LlmCredentialStore.Status status = config.describeApiKey(provider.id());
            Util.logRaw("&8» &b" + provider.id() + " &7(" + status.ref() + "): " + formatKeyStatus(status));
        }
        Util.logRaw("&8» &7Use &f.ai apikey [provider] <key> &7or &f.ai apikey clear [provider]&7.");
    }

    private void showSingleApiKey(LlmConfigManager config, String providerId) {
        LlmCredentialStore.Status status = config.describeApiKey(providerId);
        Util.logToChat("API key for &b" + providerId + " &f(" + status.ref() + "): " + formatKeyStatus(status));
    }

    private void saveApiKey(LlmConfigManager config, String providerId, String apiKey) {
        LlmCredentialStore.Status status = config.setApiKey(providerId, apiKey);
        WebUiRuntime.getInstance().notifyModulesChanged();
        Util.logToChat("API key updated for &b" + providerId + " &f(" + status.ref()
                + ") — synced to Native Java LLM and DeepSeek Harness.");
        if ("env".equals(status.source())) {
            Util.logToChat("&eNote: process environment variable " + status.ref()
                    + " currently overrides .credentials.yaml.");
        }
    }

    private void clearApiKey(LlmConfigManager config, String providerId) {
        boolean removed = config.clearApiKey(providerId);
        LlmCredentialStore.Status status = config.describeApiKey(providerId);
        WebUiRuntime.getInstance().notifyModulesChanged();
        if (removed) {
            Util.logToChat("Cleared stored API key for &b" + providerId + " &f(" + status.ref() + ").");
        } else {
            Util.logToChat("No stored API key was set for &b" + providerId + " &f(" + status.ref() + ").");
        }
        if ("env".equals(status.source())) {
            Util.logToChat("&eNote: process environment variable " + status.ref() + " is still active.");
        }
    }

    private void handleProvider(String[] arguments) {
        LlmConfigManager config = llmConfig();
        if (arguments.length == 2) {
            listProviders(config);
            return;
        }
        switch (arguments[2].toLowerCase(Locale.ROOT)) {
            case "list" -> {
                requireMaxLength(arguments, 3);
                listProviders(config);
            }
            case "add" -> {
                if (arguments.length < 5) {
                    throw new IllegalArgumentException(
                            "Usage: .ai provider add <id> <baseUrl> [protocol] [modelId...]");
                }
                String id = arguments[3];
                String baseUrl = arguments[4];
                LlmProtocol protocol = LlmProtocol.OPENAI_COMPLETIONS;
                int modelStart = 5;
                if (arguments.length >= 6) {
                    try {
                        protocol = LlmProtocol.parse(arguments[5]);
                        modelStart = 6;
                    } catch (IllegalArgumentException ignored) {
                        // Treat arg 5 as the first model ID when it is not a protocol name.
                    }
                }
                List<String> models = modelStart < arguments.length
                        ? Arrays.asList(Arrays.copyOfRange(arguments, modelStart, arguments.length))
                        : List.of();
                LlmProviderConfig saved = config.addOrUpdateProvider(id, baseUrl, protocol, models);
                WebUiRuntime.getInstance().notifyModulesChanged();
                Util.logToChat("Saved provider &b" + saved.id() + " &f[" + saved.protocol().id()
                        + "] -> &7" + saved.baseUrl() + " &f(" + saved.models().size() + " model(s)).");
            }
            case "baseurl" -> {
                if (arguments.length != 5) {
                    throw new IllegalArgumentException("Usage: .ai provider baseurl <provider> <url/default>");
                }
                String url = arguments[4].equalsIgnoreCase("default") ? null : arguments[4];
                LlmProviderConfig updated = config.setBaseUrl(arguments[3], url);
                WebUiRuntime.getInstance().notifyModulesChanged();
                Util.logToChat("Provider &b" + updated.id() + " &fbase URL set to &7" + updated.baseUrl());
            }
            case "remove" -> {
                if (arguments.length != 4) {
                    throw new IllegalArgumentException("Usage: .ai provider remove <provider>");
                }
                boolean removed = config.removeProvider(arguments[3]);
                WebUiRuntime.getInstance().notifyModulesChanged();
                Util.logToChat(removed
                        ? "Removed provider &b" + arguments[3] + "&f."
                        : "Provider &b" + arguments[3] + " &fwas not configured.");
            }
            default -> throw new IllegalArgumentException(
                    "Usage: .ai provider <list/add/baseurl/remove> ...");
        }
    }

    private void listProviders(LlmConfigManager config) {
        Util.logToChat("&fConfigured AI providers:");
        for (LlmProviderConfig provider : config.providers().values()) {
            LlmCredentialStore.Status status = config.describeApiKey(provider.id());
            Util.logRaw("&8» &b" + provider.id() + " &7[" + provider.protocol().id() + "] "
                    + provider.baseUrl() + " | key=" + formatKeyStatus(status)
                    + " &7| models=" + provider.models().size());
        }
    }

    private void handleModel(String[] arguments) {
        LlmConfigManager config = llmConfig();
        if (arguments.length == 2) {
            listModels(config, null);
            return;
        }
        switch (arguments[2].toLowerCase(Locale.ROOT)) {
            case "list" -> {
                if (arguments.length > 4) {
                    throw new IllegalArgumentException("Usage: .ai model list [provider]");
                }
                listModels(config, arguments.length == 4 ? arguments[3] : null);
            }
            case "add" -> {
                if (arguments.length != 5) {
                    throw new IllegalArgumentException("Usage: .ai model add <provider> <modelId>");
                }
                List<String> updated = config.addModel(arguments[3], arguments[4]);
                WebUiRuntime.getInstance().notifyModulesChanged();
                Util.logToChat("Added model &b" + arguments[4] + " &fto &b" + arguments[3]
                        + " &f(" + updated.size() + " total).");
            }
            case "remove" -> {
                if (arguments.length != 5) {
                    throw new IllegalArgumentException("Usage: .ai model remove <provider> <modelId>");
                }
                boolean removed = config.removeModel(arguments[3], arguments[4]);
                WebUiRuntime.getInstance().notifyModulesChanged();
                Util.logToChat(removed
                        ? "Removed model &b" + arguments[4] + " &ffrom &b" + arguments[3] + "&f."
                        : "Model &b" + arguments[4] + " &fwas not listed under &b" + arguments[3] + "&f.");
            }
            case "fetch" -> {
                if (arguments.length != 4) {
                    throw new IllegalArgumentException("Usage: .ai model fetch <provider>");
                }
                String providerId = arguments[3];
                GameLlmService service = llmService();
                Util.logToChat("Fetching models from &b" + providerId + "&f…");
                service.fetchRemoteModels(providerId).whenComplete((models, error) -> MinecraftClient.getInstance().execute(() -> {
                    if (error != null) {
                        Throwable cause = error.getCause() != null ? error.getCause() : error;
                        Util.logToChat("&cFailed to fetch models for " + providerId + ": " + cause.getMessage());
                        return;
                    }
                    WebUiRuntime.getInstance().notifyModulesChanged();
                    Util.logToChat("Discovered &a" + models.size() + " &fmodel(s) for &b" + providerId + "&f:");
                    int shown = Math.min(models.size(), 15);
                    for (int i = 0; i < shown; i++) {
                        Util.logRaw("&8» &7" + models.get(i));
                    }
                    if (models.size() > shown) {
                        Util.logRaw("&8» &7... " + (models.size() - shown) + " more");
                    }
                }));
            }
            default -> throw new IllegalArgumentException("Usage: .ai model <list/add/remove/fetch> ...");
        }
    }

    private void listModels(LlmConfigManager config, String providerFilter) {
        Map<String, List<String>> catalog = config.modelCatalog();
        if (providerFilter != null) {
            List<String> models = catalog.get(providerFilter);
            if (models == null) {
                throw new IllegalArgumentException("Provider not configured: " + providerFilter);
            }
            Util.logToChat("&fModels for &b" + providerFilter + " &f(" + models.size() + "):");
            for (String model : models) {
                Util.logRaw("&8» &7" + model);
            }
            return;
        }
        Util.logToChat("&fUnified AI model catalog:");
        for (Map.Entry<String, List<String>> entry : catalog.entrySet()) {
            String summary = entry.getValue().isEmpty()
                    ? "(none)"
                    : String.join(", ", entry.getValue().subList(0, Math.min(entry.getValue().size(), 8)))
                    + (entry.getValue().size() > 8 ? " ..." : "");
            Util.logRaw("&8» &b" + entry.getKey() + "&7: " + summary);
        }
    }

    private void sendHarnessLink(WebUiRuntime web) {
        try {
            var runtime = web.getAiRuntime();
            if (runtime.getState() != HarnessRuntime.State.READY) {
                Util.logToChat("Starting DeepSeek Harness… The browser link will appear when ready.");
            }
            runtime.startAsync().whenComplete((url, error) -> MinecraftClient.getInstance().execute(() -> {
                if (error != null) {
                    Util.logToChat("&cHarness is unavailable: " + error.getMessage());
                    return;
                }
                // Keep the authentication token in the click action, out of visible chat/log text.
                Text link = Text.literal(url.resolve("/").toString()).styled(style -> style
                        .withColor(Formatting.AQUA)
                        .withUnderline(true)
                        .withClickEvent(new ClickEvent.OpenUrl(url)));
                Util.logToChat(Text.empty()
                        .append(Text.literal("Harness: ").formatted(Formatting.WHITE))
                        .append(link));
            }));
        } catch (IllegalArgumentException | IllegalStateException exception) {
            Util.logToChat("&cHarness is unavailable: " + exception.getMessage());
        }
    }

    private static void showHelp() {
        Util.logToChat("&fAI commands (unified across Native Java LLM & DeepSeek Harness):");
        for (String line : List.of(
                ".ai [open] | status | restart — open/inspect/restart DeepSeek Harness Web UI",
                ".ai apikey [list] | [provider] <key> | set [provider] <key> | clear [provider]",
                ".ai provider list | add <id> <baseUrl> [protocol] [model...] | baseurl <provider> <url/default> | remove <id>",
                ".ai model list [provider] | add <provider> <modelId> | remove <provider> <modelId> | fetch <provider>"
        )) {
            Util.logRaw("&8» &7" + line);
        }
    }

    private static String formatKeyStatus(LlmCredentialStore.Status status) {
        if (!status.configured()) return "&cnot configured";
        return "&aconfigured &7(" + status.source() + ")";
    }

    private static void requireMaxLength(String[] arguments, int max) {
        if (arguments.length > max) {
            throw new IllegalArgumentException("Too many arguments. Run .ai help for usage.");
        }
    }

    private static LlmConfigManager llmConfig() {
        LlmConfigManager config = Client.instance.getLlmConfigManager();
        if (config == null) throw new IllegalStateException("LLM configuration manager has not initialized.");
        return config;
    }

    private static GameLlmService llmService() {
        GameLlmService service = Client.instance.getLlmService();
        if (service == null) throw new IllegalStateException("Native Java LLM service has not initialized.");
        return service;
    }

    @Override
    public List<String> getCompletions(String[] arguments) {
        LlmConfigManager config = Client.instance != null ? Client.instance.getLlmConfigManager() : null;
        List<String> providers = config != null ? config.knownProviderIds() : List.of(LlmBuiltinProviders.DEEPSEEK_OFFICIAL_ID);
        if (arguments.length == 2) {
            return List.of("open", "status", "restart", "apikey", "provider", "model", "help");
        }
        String sub = arguments[1].toLowerCase(Locale.ROOT);
        if (arguments.length == 3) {
            return switch (sub) {
                case "apikey" -> {
                    List<String> list = new ArrayList<>(List.of("list", "set", "clear"));
                    list.addAll(providers);
                    yield list;
                }
                case "provider" -> List.of("list", "add", "baseurl", "remove");
                case "model" -> List.of("list", "add", "remove", "fetch");
                default -> List.of();
            };
        }
        if (arguments.length == 4) {
            if ("apikey".equals(sub)) {
                if ("set".equalsIgnoreCase(arguments[2]) || "clear".equalsIgnoreCase(arguments[2])) {
                    return providers;
                }
                return List.of("clear");
            }
            if ("provider".equals(sub) && ("baseurl".equalsIgnoreCase(arguments[2]) || "remove".equalsIgnoreCase(arguments[2]))) {
                return providers;
            }
            if ("model".equals(sub) && List.of("list", "add", "remove", "fetch").contains(arguments[2].toLowerCase(Locale.ROOT))) {
                return providers;
            }
        }
        if (arguments.length == 5) {
            if ("provider".equals(sub) && "baseurl".equalsIgnoreCase(arguments[2])) {
                return List.of("default");
            }
            if ("model".equals(sub) && "remove".equalsIgnoreCase(arguments[2]) && config != null) {
                return config.provider(arguments[3]).map(LlmProviderConfig::models).orElse(List.of());
            }
        }
        if (arguments.length == 6 && "provider".equals(sub) && "add".equalsIgnoreCase(arguments[2])) {
            return List.of("openai-completions", "openai-responses", "anthropic-messages", "google-generative-ai");
        }
        return List.of();
    }
}
