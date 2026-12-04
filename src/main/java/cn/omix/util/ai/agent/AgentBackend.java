package cn.omix.util.ai.agent;

import java.util.List;

/**
 * Backend contract shared by DeepSeek Harness and Codex Agent.
 * All frontends (DeepSeek Harness Web UI, Codex GUI, ZCode GUI) program against this interface.
 */
public interface AgentBackend extends AutoCloseable {
    AgentBackendType type();

    void ensureLoaded();

    void refresh();

    AgentBackendState state();

    /** Human-readable status detail for banners/loading states. */
    String statusDetail();

    /** Short provider / channel label (e.g. "Codex", "OpenAI Chat Completions", "DeepSeek Harness"). */
    String providerName();

    /** Extended provider / endpoint / runtime detail. */
    String providerDetail();

    /** Selectable models exposed by this backend. */
    List<AgentModelOption> models();

    /** Canonical selected model key matching {@link AgentModelOption#selectionKey()}. */
    String selectedModelKey();

    /** Human-friendly display name of the selected model. */
    String selectedModelDisplay();

    void selectModel(String selectionKey);

    /** Ordered list of reasoning effort IDs supported by the currently selected model. */
    List<String> supportedEfforts();

    String effort();

    String defaultEffort();

    void setEffort(String effort);

    default int effortIndex() {
        List<String> efforts = supportedEfforts();
        if (efforts.isEmpty()) return 0;
        String current = effort();
        for (int i = 0; i < efforts.size(); i++) {
            if (efforts.get(i).equalsIgnoreCase(current)) return i;
        }
        String fallback = defaultEffort();
        for (int i = 0; i < efforts.size(); i++) {
            if (efforts.get(i).equalsIgnoreCase(fallback)) return i;
        }
        return Math.min(2, efforts.size() - 1);
    }

    static String effortLabel(String effort) {
        if (effort == null || effort.isBlank()) return "默认";
        return switch (effort.toLowerCase(java.util.Locale.ROOT)) {
            case "none", "off", "disabled" -> "关闭";
            case "minimal" -> "极低";
            case "low" -> "轻度";
            case "medium" -> "中等";
            case "high" -> "高";
            case "xhigh", "very_high" -> "极高";
            case "max", "ultra" -> "Ultra";
            default -> effort;
        };
    }

    default AgentUsage usage() {
        return null;
    }

    default void probeUsage(Runnable onDone) {
        if (onDone != null) onDone.run();
    }

    default boolean supportsCodexOAuth() {
        return false;
    }

    default boolean supportsApiSettings() {
        return false;
    }

    List<AgentSessionInfo> sessions();

    List<AgentSessionInfo> archivedSessions();

    String currentSessionId();

    boolean isRunningSession(String sessionId);

    boolean isThinkingCurrent();

    List<AgentMessage> messages();

    void newSession();

    void openSession(String sessionId);

    void renameSession(String sessionId, String title);

    String archiveSession(String sessionId);

    String unarchiveSession(String sessionId);

    default void clearCurrentSession() {
        newSession();
    }

    void send(String text);

    void cancel();

    String pollFinishedNotice();

    /** Lists short names of tools exposed by this backend for UI inspection. */
    default List<String> toolNames() {
        return List.of();
    }

    @Override
    default void close() {
    }
}
