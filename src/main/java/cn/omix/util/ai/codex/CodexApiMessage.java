package cn.omix.util.ai.codex;

import java.util.List;

public record CodexApiMessage(String role, String content, String toolCallId, String toolName,
                              List<CodexApiToolCall> calls) {
    public CodexApiMessage {
        if (content == null) content = "";
        if (calls == null) calls = List.of();
    }

    public static CodexApiMessage user(String text) {
        return new CodexApiMessage("user", text, null, null, List.of());
    }

    public static CodexApiMessage assistant(String text, List<CodexApiToolCall> calls) {
        return new CodexApiMessage("assistant", text, null, null, calls);
    }

    public static CodexApiMessage tool(String callId, String name, String result) {
        return new CodexApiMessage("tool", result, callId, name, List.of());
    }
}
