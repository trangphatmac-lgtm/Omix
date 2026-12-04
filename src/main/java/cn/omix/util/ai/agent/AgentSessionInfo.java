package cn.omix.util.ai.agent;

/**
 * Summary row for a conversation session owned by an {@link AgentBackend}.
 */
public record AgentSessionInfo(
        String id,
        String title,
        long updatedAt,
        boolean archived,
        boolean running
) {
}
