package cn.omix.util.ai.agent;

import java.util.Locale;

/**
 * Available AI Agent backends. Any backend can serve any {@link AgentFrontendType}.
 */
public enum AgentBackendType {
    HARNESS("Harness", "DeepSeek Harness", "Node.js Harness + Omix 工具"),
    CODEX("Codex", "Codex Agent", "双通道 OAuth/API + Java 脚本与开发工具");

    private final String modeName;
    private final String displayName;
    private final String description;

    AgentBackendType(String modeName, String displayName, String description) {
        this.modeName = modeName;
        this.displayName = displayName;
        this.description = description;
    }

    public String modeName() {
        return modeName;
    }

    public String id() {
        return modeName.toLowerCase(Locale.ROOT);
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public static String[] modeNames() {
        AgentBackendType[] values = values();
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].modeName;
        }
        return names;
    }

    public static AgentBackendType parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "harness", "deepseek", "deepseek-harness", "dsh" -> HARNESS;
            case "codex", "codex-agent" -> CODEX;
            default -> null;
        };
    }

    public static AgentBackendType fromModeName(String modeName) {
        AgentBackendType parsed = parse(modeName);
        return parsed == null ? HARNESS : parsed;
    }
}
