package cn.omix.util.ai.agent;

/**
 * Canonical conversation item rendered by any Agent frontend.
 */
public record AgentMessage(
        Role role,
        String text,
        boolean error,
        String meta,
        String callName,
        String callArgs,
        String callResult
) {
    public enum Role {
        USER,
        ASSISTANT,
        CALL,
        THINKING
    }

    public AgentMessage(Role role, String text, boolean error, String meta) {
        this(role, text, error, meta, null, null, null);
    }

    public static AgentMessage user(String text) {
        return new AgentMessage(Role.USER, text == null ? "" : text, false, null, null, null, null);
    }

    public static AgentMessage assistant(String text, boolean error, String meta) {
        return new AgentMessage(Role.ASSISTANT, text == null ? "" : text, error, meta, null, null, null);
    }

    public static AgentMessage thinking(String text, String secondsMeta) {
        return new AgentMessage(Role.THINKING, text == null ? "" : text, false, secondsMeta, null, null, null);
    }

    public static AgentMessage call(String displayText, boolean error, String meta,
                                    String callName, String callArgs, String callResult) {
        return new AgentMessage(Role.CALL, displayText == null ? "" : displayText, error, meta,
                callName, callArgs, callResult);
    }
}
