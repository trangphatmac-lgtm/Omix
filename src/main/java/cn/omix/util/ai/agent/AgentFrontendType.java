package cn.omix.util.ai.agent;

import java.util.Locale;

/**
 * Available AI Agent frontends. Any frontend can be paired with any {@link AgentBackendType}.
 */
public enum AgentFrontendType {
    HARNESS("Harness", "DeepSeek Harness", "Native"),
    CODEX("Codex", "Codex", "Native"),
    ZCODE("ZCode", "ZCode", "Native");

    private final String modeName;
    private final String displayName;
    private final String badge;

    AgentFrontendType(String modeName, String displayName, String badge) {
        this.modeName = modeName;
        this.displayName = displayName;
        this.badge = badge;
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

    public String badge() {
        return badge;
    }

    public static String[] modeNames() {
        AgentFrontendType[] values = values();
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].modeName;
        }
        return names;
    }

    public static AgentFrontendType parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "harness", "deepseek", "deepseek-harness", "dsh", "web", "webui" -> HARNESS;
            case "codex", "codex-gui" -> CODEX;
            case "zcode", "z-code", "zcode-gui" -> ZCODE;
            default -> null;
        };
    }

    public static AgentFrontendType fromModeName(String modeName) {
        AgentFrontendType parsed = parse(modeName);
        return parsed == null ? HARNESS : parsed;
    }
}
