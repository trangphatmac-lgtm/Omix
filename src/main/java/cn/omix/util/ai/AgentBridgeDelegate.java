package cn.omix.util.ai;

import cn.omix.util.ai.agent.AgentTurnListener;
import com.google.gson.JsonObject;

/**
 * Callback interface allowing {@link AiBridgeServer} to expose multi-backend/multi-frontend
 * control and streaming Codex Agent turn execution to DeepSeek Harness plugins.
 */
public interface AgentBridgeDelegate {
    JsonObject stateJson();

    JsonObject setBackend(String backend);

    JsonObject setFrontend(String frontend, boolean openNow);

    JsonObject selectCodexModel(String model, String effort);

    String startCodexTurn(String sessionId, String text, String model, String effort, AgentTurnListener listener);

    void cancelCodexTurn(String turnId);
}
