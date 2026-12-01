package cn.omix.util.llm;

import java.time.Duration;
import java.util.Objects;

/** Immutable one-shot text completion request for native Java in-game LLM features. */
public record LlmRequest(
        String providerId,
        String modelId,
        String systemPrompt,
        String userPrompt,
        int maxTokens,
        Duration timeout,
        boolean disableThinking,
        int maxOutputChars
) {
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(15);

    public LlmRequest {
        if (providerId == null || providerId.isBlank() || providerId.length() > 256) {
            throw new LlmException(LlmException.Code.INVALID_REQUEST, "Invalid provider ID");
        }
        if (modelId == null || modelId.isBlank() || modelId.length() > 256) {
            throw new LlmException(LlmException.Code.INVALID_REQUEST, "Invalid model ID");
        }
        if (userPrompt == null || userPrompt.isEmpty()) {
            throw new LlmException(LlmException.Code.INVALID_REQUEST, "User prompt cannot be empty");
        }
        if (maxTokens < 1 || maxTokens > 128_000) {
            throw new LlmException(LlmException.Code.INVALID_REQUEST, "maxTokens out of range");
        }
        timeout = Objects.requireNonNullElse(timeout, DEFAULT_TIMEOUT);
        if (timeout.isZero() || timeout.isNegative()) {
            throw new LlmException(LlmException.Code.INVALID_REQUEST, "timeout must be positive");
        }
        if (maxOutputChars < 1) {
            throw new LlmException(LlmException.Code.INVALID_REQUEST, "maxOutputChars must be positive");
        }
    }
}
