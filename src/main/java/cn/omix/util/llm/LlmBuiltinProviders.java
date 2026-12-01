package cn.omix.util.llm;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Built-in provider defaults aligned with DeepSeek Harness (llm-deepseek and llm-pi-ai)
 * so both Java-native LLM calls and dsh resolve the same routes without duplicate setup.
 */
public final class LlmBuiltinProviders {
    public static final String DEEPSEEK_OFFICIAL_ID = "deepseek-official";
    public static final String DEEPSEEK_DEFAULT_API_KEY_ENV = "DEEPSEEK_API_KEY";
    public static final String DEEPSEEK_MESSAGES_BASE_URL = "https://api.deepseek.com/anthropic";
    public static final String DEEPSEEK_CHAT_BASE_URL = "https://api.deepseek.com";

    public static final List<String> DEEPSEEK_DEFAULT_MODELS = List.of(
            "deepseek-flash",
            "deepseek-v4-flash",
            "deepseek-v4-pro",
            "deepseek-v4-flash-vision-exp",
            "deepseek-chat",
            "deepseek-reasoner"
    );

    public record BuiltinSpec(
            String id,
            String displayName,
            LlmProtocol protocol,
            String baseUrl,
            String defaultApiKeyEnv,
            List<String> defaultModels
    ) {
        public BuiltinSpec {
            defaultModels = List.copyOf(defaultModels);
        }
    }

    private static final Map<String, BuiltinSpec> CATALOG;

    static {
        Map<String, BuiltinSpec> map = new LinkedHashMap<>();
        register(map, new BuiltinSpec(
                DEEPSEEK_OFFICIAL_ID, "DeepSeek", LlmProtocol.ANTHROPIC_MESSAGES,
                DEEPSEEK_MESSAGES_BASE_URL, DEEPSEEK_DEFAULT_API_KEY_ENV, DEEPSEEK_DEFAULT_MODELS));
        register(map, new BuiltinSpec(
                "deepseek", "DeepSeek", LlmProtocol.OPENAI_COMPLETIONS,
                "https://api.deepseek.com", "DEEPSEEK_API_KEY",
                List.of("deepseek-chat", "deepseek-reasoner", "deepseek-v4-flash", "deepseek-v4-pro")));
        register(map, new BuiltinSpec(
                "openai", "OpenAI", LlmProtocol.OPENAI_RESPONSES,
                "https://api.openai.com/v1", "OPENAI_API_KEY",
                List.of("gpt-4.1-mini", "gpt-4.1", "gpt-4o-mini", "gpt-4o", "gpt-5-mini", "gpt-5")));
        register(map, new BuiltinSpec(
                "anthropic", "Anthropic", LlmProtocol.ANTHROPIC_MESSAGES,
                "https://api.anthropic.com", "ANTHROPIC_API_KEY",
                List.of("claude-haiku-4-5", "claude-sonnet-4-5", "claude-opus-4-5")));
        register(map, new BuiltinSpec(
                "google", "Google Gemini", LlmProtocol.GOOGLE_GENERATIVE_AI,
                "https://generativelanguage.googleapis.com/v1beta", "GOOGLE_API_KEY",
                List.of("gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-2.5-pro")));
        register(map, new BuiltinSpec(
                "openrouter", "OpenRouter", LlmProtocol.OPENAI_COMPLETIONS,
                "https://openrouter.ai/api/v1", "OPENROUTER_API_KEY",
                List.of("deepseek/deepseek-chat", "openai/gpt-4o-mini", "anthropic/claude-haiku-4.5", "google/gemini-2.5-flash")));
        register(map, new BuiltinSpec(
                "groq", "Groq", LlmProtocol.OPENAI_COMPLETIONS,
                "https://api.groq.com/openai/v1", "GROQ_API_KEY",
                List.of("llama-3.1-8b-instant", "llama-3.3-70b-versatile", "openai/gpt-oss-120b")));
        register(map, new BuiltinSpec(
                "xai", "xAI", LlmProtocol.OPENAI_RESPONSES,
                "https://api.x.ai/v1", "XAI_API_KEY",
                List.of("grok-4.3", "grok-4.5", "grok-4.6")));
        register(map, new BuiltinSpec(
                "moonshotai", "Moonshot AI", LlmProtocol.OPENAI_COMPLETIONS,
                "https://api.moonshot.ai/v1", "MOONSHOTAI_API_KEY",
                List.of("kimi-k2-0905-preview", "kimi-k2-0711-preview", "kimi-k2-thinking")));
        register(map, new BuiltinSpec(
                "moonshotai-cn", "Moonshot AI (CN)", LlmProtocol.OPENAI_COMPLETIONS,
                "https://api.moonshot.cn/v1", "MOONSHOTAI_CN_API_KEY",
                List.of("kimi-k2-0905-preview", "kimi-k2-0711-preview", "kimi-k2-thinking")));
        register(map, new BuiltinSpec(
                "minimax", "MiniMax", LlmProtocol.ANTHROPIC_MESSAGES,
                "https://api.minimax.io/anthropic", "MINIMAX_API_KEY",
                List.of("MiniMax-M2.7-highspeed", "MiniMax-M2.7", "MiniMax-M3")));
        register(map, new BuiltinSpec(
                "minimax-cn", "MiniMax (CN)", LlmProtocol.ANTHROPIC_MESSAGES,
                "https://api.minimaxi.com/anthropic", "MINIMAX_CN_API_KEY",
                List.of("MiniMax-M2.7-highspeed", "MiniMax-M2.7", "MiniMax-M3")));
        register(map, new BuiltinSpec(
                "kimi-coding", "Kimi Coding", LlmProtocol.ANTHROPIC_MESSAGES,
                "https://api.kimi.com/coding", "KIMI_CODING_API_KEY",
                List.of("kimi-for-coding", "k3", "k3-256k")));
        register(map, new BuiltinSpec(
                "qwen-token-plan", "Qwen Token Plan", LlmProtocol.OPENAI_COMPLETIONS,
                "https://token-plan.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1", "QWEN_TOKEN_PLAN_API_KEY",
                List.of("deepseek-v4-flash", "deepseek-v3.2", "MiniMax-M2.5")));
        register(map, new BuiltinSpec(
                "qwen-token-plan-cn", "Qwen Token Plan (CN)", LlmProtocol.OPENAI_COMPLETIONS,
                "https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1", "QWEN_TOKEN_PLAN_CN_API_KEY",
                List.of("deepseek-v4-flash", "deepseek-v3.2", "MiniMax-M2.5")));
        register(map, new BuiltinSpec(
                "zai", "Z.AI", LlmProtocol.OPENAI_COMPLETIONS,
                "https://api.z.ai/api/coding/paas/v4", "ZAI_API_KEY",
                List.of("glm-4.7", "glm-5-turbo", "glm-5.2")));
        register(map, new BuiltinSpec(
                "zai-coding-cn", "Z.AI Coding (CN)", LlmProtocol.OPENAI_COMPLETIONS,
                "https://open.bigmodel.cn/api/coding/paas/v4", "ZAI_CODING_CN_API_KEY",
                List.of("glm-4.7", "glm-5-turbo", "glm-4.6v")));
        register(map, new BuiltinSpec(
                "together", "Together AI", LlmProtocol.OPENAI_COMPLETIONS,
                "https://api.together.ai/v1", "TOGETHER_API_KEY",
                List.of("Qwen/Qwen2.5-7B-Instruct-Turbo", "MiniMaxAI/MiniMax-M2.7", "MiniMaxAI/MiniMax-M3")));
        register(map, new BuiltinSpec(
                "nvidia", "NVIDIA NIM", LlmProtocol.OPENAI_COMPLETIONS,
                "https://integrate.api.nvidia.com/v1", "NVIDIA_API_KEY",
                List.of("deepseek-ai/deepseek-v4-flash-0731", "deepseek-ai/deepseek-v4-pro-0813", "google/gemma-3-12b-it")));
        register(map, new BuiltinSpec(
                "cerebras", "Cerebras", LlmProtocol.OPENAI_COMPLETIONS,
                "https://api.cerebras.ai/v1", "CEREBRAS_API_KEY",
                List.of("gemma-4-31b", "gpt-oss-120b")));
        register(map, new BuiltinSpec(
                "xiaomi", "Xiaomi MiMo", LlmProtocol.OPENAI_COMPLETIONS,
                "https://api.xiaomimimo.com/v1", "XIAOMI_API_KEY",
                List.of("mimo-v2.5", "mimo-v2.5-pro", "mimo-v2.5-pro-ultraspeed")));
        register(map, new BuiltinSpec(
                "fireworks", "Fireworks AI", LlmProtocol.ANTHROPIC_MESSAGES,
                "https://api.fireworks.ai/inference", "FIREWORKS_API_KEY",
                List.of("accounts/fireworks/models/deepseek-v4-flash-0731", "accounts/fireworks/models/deepseek-v4-pro-0813")));
        CATALOG = Collections.unmodifiableMap(map);
    }

    private LlmBuiltinProviders() {}

    private static void register(Map<String, BuiltinSpec> map, BuiltinSpec spec) {
        map.put(spec.id(), spec);
    }

    public static Optional<BuiltinSpec> find(String providerId) {
        if (providerId == null || providerId.isBlank()) return Optional.empty();
        return Optional.ofNullable(CATALOG.get(providerId));
    }

    public static Map<String, BuiltinSpec> all() {
        return CATALOG;
    }

    /**
     * Derive the canonical credential reference for a provider route, matching
     * {@code @deepseek-ai/dsh-client-ui-settings-models}'s {@code <ROUTE>_API_KEY} rule.
     */
    public static String deriveApiKeyEnv(String providerId) {
        if (DEEPSEEK_OFFICIAL_ID.equals(providerId)) {
            return DEEPSEEK_DEFAULT_API_KEY_ENV;
        }
        String stem = providerId.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_");
        while (stem.startsWith("_")) stem = stem.substring(1);
        while (stem.endsWith("_")) stem = stem.substring(0, stem.length() - 1);
        if (stem.isEmpty()) stem = "PROVIDER";
        if (Character.isDigit(stem.charAt(0))) stem = "P_" + stem;
        return stem + "_API_KEY";
    }
}
