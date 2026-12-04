package cn.omix.util.ai.codex;

import cn.omix.util.llm.LlmProtocol;

import java.util.Locale;

/**
 * Generic API protocols supported by the Codex Agent backend's second model channel.
 */
public enum CodexApiProtocol {
    OPENAI_CHAT("OpenAI Chat Completions", "https://api.openai.com/v1"),
    OPENAI_RESPONSES("OpenAI Responses", "https://api.openai.com/v1"),
    ANTHROPIC_MESSAGES("Anthropic Messages", "https://api.anthropic.com/v1"),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta");

    private final String displayName;
    private final String defaultBaseUrl;

    CodexApiProtocol(String displayName, String defaultBaseUrl) {
        this.displayName = displayName;
        this.defaultBaseUrl = defaultBaseUrl;
    }

    public String displayName() {
        return displayName;
    }

    public String defaultBaseUrl() {
        return defaultBaseUrl;
    }

    public static CodexApiProtocol detect(String baseUrl) {
        if (baseUrl == null) return null;
        String url = baseUrl.toLowerCase(Locale.ROOT);
        if (url.contains("/anthropic") || url.contains("anthropic.com")) return ANTHROPIC_MESSAGES;
        if (url.contains("generativelanguage") || url.endsWith("/v1beta")) return GEMINI;
        if (url.endsWith("/responses")) return OPENAI_RESPONSES;
        return null;
    }

    public static CodexApiProtocol from(String name) {
        if (name == null) return OPENAI_CHAT;
        String normalized = name.toLowerCase(Locale.ROOT);
        for (CodexApiProtocol protocol : values()) {
            if (protocol.name().toLowerCase(Locale.ROOT).equals(normalized)
                    || protocol.displayName.toLowerCase(Locale.ROOT).equals(normalized)) {
                return protocol;
            }
        }
        return OPENAI_CHAT;
    }

    public static CodexApiProtocol fromUnified(LlmProtocol protocol) {
        if (protocol == null) return OPENAI_CHAT;
        return switch (protocol) {
            case OPENAI_COMPLETIONS -> OPENAI_CHAT;
            case OPENAI_RESPONSES -> OPENAI_RESPONSES;
            case ANTHROPIC_MESSAGES -> ANTHROPIC_MESSAGES;
            case GOOGLE_GENERATIVE_AI -> GEMINI;
        };
    }
}
