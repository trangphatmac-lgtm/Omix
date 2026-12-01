package cn.omix.util.llm;

import java.util.Locale;

/** Wire protocol spoken by a configured LLM provider route. */
public enum LlmProtocol {
    OPENAI_COMPLETIONS("openai-completions", true),
    OPENAI_RESPONSES("openai-responses", true),
    ANTHROPIC_MESSAGES("anthropic-messages", true),
    GOOGLE_GENERATIVE_AI("google-generative-ai", false);

    private final String id;
    private final boolean dshCustomSupported;

    LlmProtocol(String id, boolean dshCustomSupported) {
        this.id = id;
        this.dshCustomSupported = dshCustomSupported;
    }

    /** Canonical identifier used in settings.yaml under llm-pi-ai. */
    public String id() {
        return id;
    }

    /** Whether dsh llm-pi-ai supports declaring a hand-written custom route with this protocol. */
    public boolean dshCustomSupported() {
        return dshCustomSupported;
    }

    public static LlmProtocol parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Protocol cannot be empty.");
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "openai-completions", "chat-completions", "openai", "openai-chat" -> OPENAI_COMPLETIONS;
            case "openai-responses", "responses" -> OPENAI_RESPONSES;
            case "anthropic-messages", "anthropic", "messages" -> ANTHROPIC_MESSAGES;
            case "google-generative-ai", "google", "gemini" -> GOOGLE_GENERATIVE_AI;
            default -> throw new IllegalArgumentException(
                    "Unsupported protocol '" + raw + "'. Use openai-completions, openai-responses, anthropic-messages, or google-generative-ai.");
        };
    }

    public static LlmProtocol parseOrDefault(String raw, LlmProtocol fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return parse(raw);
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
