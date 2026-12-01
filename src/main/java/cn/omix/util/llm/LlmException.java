package cn.omix.util.llm;

import java.util.Objects;

/** Controlled, secret-free failure emitted by the native Java LLM client and service. */
public final class LlmException extends RuntimeException {
    public enum Code {
        MISSING_API_KEY,
        PROVIDER_NOT_FOUND,
        AUTH,
        RATE_LIMIT,
        TIMEOUT,
        INVALID_REQUEST,
        INVALID_RESPONSE,
        PROVIDER_FAILED
    }

    private final Code code;

    public LlmException(Code code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public LlmException(Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = Objects.requireNonNull(code, "code");
    }

    public Code code() {
        return code;
    }
}
