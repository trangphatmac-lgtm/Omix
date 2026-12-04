package cn.omix.util.ai.agent;

/**
 * Runtime availability state of an {@link AgentBackend}.
 */
public enum AgentBackendState {
    /** Missing credentials/account or no configured model. */
    UNCONFIGURED,
    /** Backend runtime is starting up (e.g. Node.js Harness boot). */
    STARTING,
    /** Ready to accept a user message. */
    IDLE,
    /** Currently executing a model/tool turn. */
    THINKING,
    /** Failed to initialize or connect. */
    FAILED
}
