package cn.omix.util.ai.agent;

/**
 * Optional quota / rate-limit usage snapshot exposed by an {@link AgentBackend}
 * (populated by ChatGPT Codex OAuth response headers when available).
 */
public record AgentUsage(
        String plan,
        int primaryUsedPercent,
        int primaryWindowMinutes,
        long primaryResetAt,
        int secondaryUsedPercent,
        boolean hasCredits,
        String creditBalance
) {
}
