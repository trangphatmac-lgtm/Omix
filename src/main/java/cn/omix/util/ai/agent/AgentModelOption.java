package cn.omix.util.ai.agent;

import java.util.List;

/**
 * Selectable model advertised by an {@link AgentBackend}.
 */
public record AgentModelOption(
        String id,
        String provider,
        String displayName,
        List<String> efforts,
        String defaultEffort
) {
    public AgentModelOption {
        id = id == null ? "" : id;
        provider = provider == null ? "" : provider;
        displayName = displayName == null || displayName.isBlank() ? id : displayName;
        efforts = efforts == null ? List.of() : List.copyOf(efforts);
    }

    public String selectionKey() {
        return provider.isEmpty() ? id : provider + "/" + id;
    }
}
