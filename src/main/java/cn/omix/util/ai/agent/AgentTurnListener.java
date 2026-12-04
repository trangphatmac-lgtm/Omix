package cn.omix.util.ai.agent;

/**
 * Streaming turn callback used when an external frontend (such as DeepSeek Harness Web UI)
 * drives a Java {@link AgentBackend} over the loopback bridge.
 */
public interface AgentTurnListener {
    default void onThinkingStart() {}

    default void onThinkingDelta(String delta) {}

    default void onThinkingEnd(long seconds) {}

    default void onTextDelta(String delta) {}

    default void onToolCall(String callId, String name, String argumentsJson) {}

    default void onToolResult(String callId, String name, String argumentsJson, String result, boolean isError) {}

    default void onPlanUpdate(String planArgumentsJson) {}

    default void onError(String message) {}

    default void onComplete(boolean cancelled, String finalError) {}
}
