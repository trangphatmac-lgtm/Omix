package cn.omix.util.ai.codex;

public record CodexApiToolCall(String id, String name, String arguments) {
    public CodexApiToolCall {
        if (id == null || id.isBlank()) id = "call_" + Math.abs((name + arguments).hashCode());
        if (arguments == null || arguments.isBlank()) arguments = "{}";
    }
}
