package cn.omix.module.impl.render;

import cn.omix.Client;
import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.util.Util;
import cn.omix.util.ai.agent.AgentBackendType;
import cn.omix.util.ai.agent.AgentFrontendType;
import cn.omix.util.ai.agent.AgentHub;
import im.webui.WebUiRuntime;
import im.webui.screen.WebScreenOpenResult;
import org.lwjgl.glfw.GLFW;

public final class AIScreen extends Module {
    private final ModeValue frontend = new ModeValue("Frontend", "Harness", "Harness", "Codex", "ZCode");
    private final ModeValue backend = new ModeValue("Backend", "Harness", "Harness", "Codex");
    private volatile boolean syncing;

    public AIScreen() {
        super("AIScreen", Category.Render);
        setKey(GLFW.GLFW_KEY_PERIOD);
        frontend.onChange((oldVal, newVal) -> {
            if (syncing) return;
            AgentHub hub = Client.instance != null ? Client.instance.getAgentHub() : null;
            if (hub != null) hub.setActiveFrontend(AgentFrontendType.fromModeName(newVal), false);
        });
        backend.onChange((oldVal, newVal) -> {
            if (syncing) return;
            AgentHub hub = Client.instance != null ? Client.instance.getAgentHub() : null;
            if (hub != null) hub.setActiveBackend(AgentBackendType.fromModeName(newVal), false);
        });
    }

    public void syncFromHub(AgentFrontendType targetFrontend, AgentBackendType targetBackend) {
        syncing = true;
        try {
            if (targetFrontend != null) frontend.setValue(targetFrontend.modeName());
            if (targetBackend != null) backend.setValue(targetBackend.modeName());
        } finally {
            syncing = false;
        }
        WebUiRuntime.getInstance().notifyModulesChanged();
    }

    @Override
    public void onEnable() {
        AgentHub hub = Client.instance != null ? Client.instance.getAgentHub() : null;
        if (hub != null) {
            hub.setActiveBackend(AgentBackendType.fromModeName(backend.getValue()), false);
            hub.openFrontend(AgentFrontendType.fromModeName(frontend.getValue()));
        } else {
            WebUiRuntime runtime = WebUiRuntime.getInstance();
            WebScreenOpenResult result = runtime.openAiScreen();
            if (result == WebScreenOpenResult.QUEUED) {
                Util.log("&eAI WebUI is loading: " + runtime.getState());
            } else if (result == WebScreenOpenResult.FAILED) {
                Throwable failure = runtime.getFailure();
                Util.log("&cAI WebUI failed"
                        + (failure == null || failure.getMessage() == null ? "" : ": " + failure.getMessage()));
            }
        }
        toggle();
    }
}
