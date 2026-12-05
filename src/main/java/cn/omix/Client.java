package cn.omix;

import cn.omix.command.CommandManager;
import cn.omix.config.ConfigManager;
import cn.omix.event.base.EventManager;
import cn.omix.fisproxy.FisProxyManager;
import cn.omix.management.FriendManager;
import cn.omix.management.PacketManager;
import cn.omix.management.RotationManager;
import cn.omix.management.TargetManager;
import cn.omix.module.ModuleManager;
import cn.omix.module.impl.exploits.disabler.MinibloxDisabler;
import cn.omix.ui.clickgui.ClickGuiScreen;
import cn.omix.ui.font.FontManager;
import cn.omix.util.IMinecraft;
import cn.omix.util.render.Render2D;
import cn.omix.util.render.Render3D;
import me.ksyz.accountmanager.AccountManager;
import im.webui.WebUiRuntime;
import lombok.Getter;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;

@Getter
public class Client implements IMinecraft {
    public static Client instance;
    public static Logger logger;

    public static String name = "Omix";
    public static String version = "261206-SNAPSHOT";

    private cn.omix.script.ScriptManager scriptManager;
    private cn.omix.util.ai.MinecraftGameBridge gameBridge;
    private cn.omix.util.ai.agent.AgentHub agentHub;
    private cn.omix.util.llm.LlmConfigManager llmConfigManager;
    private cn.omix.util.llm.GameLlmService llmService;
    private EventManager eventManager;
    private FisProxyManager fisProxyManager;
    private ModuleManager moduleManager;
    private CommandManager commandManager;
    private ConfigManager configManager;
    private RotationManager rotationManager;
    private TargetManager targetManager;
    private FriendManager friendManager;
    private FontManager fontManager;
    private PacketManager packetManager;
    private ClickGuiScreen clickGuiScreen;

    public void init() {

        // Why did you do that?
        PayloadTypeRegistry.playC2S().register(
                MinibloxDisabler.MovePayload.ID,
                MinibloxDisabler.MovePayload.CODEC
        );
        Render2D.init();
        cn.omix.ui.agent.render.AgentPipelines.init();
        Render3D.init();
        cn.omix.util.sigma.SigmaWorldRender.init();
        eventManager = new EventManager();
        fisProxyManager = new FisProxyManager(Path.of(name, "fisproxy.json"));
        Path aiHome = mc.runDirectory.toPath().resolve(name).resolve("ai").resolve("home");
        llmConfigManager = new cn.omix.util.llm.LlmConfigManager(aiHome);
        llmService = new cn.omix.util.llm.GameLlmService(llmConfigManager);
        moduleManager = new ModuleManager();
        cn.omix.util.sigma.SigmaProfileStorage.captureDefaults();
        commandManager = new CommandManager();
        configManager = new ConfigManager();
        rotationManager = new RotationManager();
        targetManager = new TargetManager();
        friendManager = new FriendManager();
        fontManager = new FontManager();
        eventManager.register(cn.omix.util.sigma.SigmaMapCache.get());
        packetManager = new PacketManager();
        clickGuiScreen = new ClickGuiScreen();
        AccountManager.init();
        try {
            scriptManager = new cn.omix.script.ScriptManager(mc.runDirectory.toPath().resolve("Omix/scripts"));
            scriptManager.start();
            gameBridge = new cn.omix.util.ai.MinecraftGameBridge();
        } catch (Exception error) { logger.error("Script/development service failed", error); }
        WebUiRuntime.getInstance().start();
        initAgentHub();
        cn.omix.music.TritiumMusic.register();
    }

    private void initAgentHub() {
        try {
            Path aiRoot = mc.runDirectory.toPath().resolve(name).resolve("ai");
            Path workspaceDir = mc.runDirectory.toPath().resolve("Workspace");
            var toolHost = gameBridge != null
                    ? gameBridge.asCodexToolHost()
                    : cn.omix.util.ai.codex.CodexGameToolHost.NONE;
            var codexBackend = new cn.omix.util.ai.codex.CodexAgentBackend(
                    aiRoot.resolve("codex"), workspaceDir, toolHost, mc::execute);
            var harnessBackend = new cn.omix.util.ai.agent.HarnessAgentBackend(
                    cn.omix.util.ai.agent.HarnessAgentBackend.fromRuntime(
                            () -> WebUiRuntime.getInstance().getAiRuntime(),
                            () -> gameBridge != null ? gameBridge.token() : ""));
            agentHub = new cn.omix.util.ai.agent.AgentHub(aiRoot, codexBackend, harnessBackend);
            if (gameBridge != null) gameBridge.setAgentDelegate(agentHub);
            agentHub.setFrontendOpener(frontend -> mc.execute(() -> openAgentFrontend(frontend)));
            agentHub.setSelectionListener((frontend, backend) -> mc.execute(() -> syncAiScreenModule(frontend, backend)));
            syncAiScreenModule(agentHub.activeFrontendType(), agentHub.activeBackendType());
        } catch (Exception error) {
            logger.error("AgentHub initialization failed", error);
        }
    }

    private void openAgentFrontend(cn.omix.util.ai.agent.AgentFrontendType frontend) {
        if (agentHub == null) return;
        switch (frontend) {
            case CODEX -> mc.setScreen(new cn.omix.ui.agent.CodexAgentScreen(agentHub));
            case ZCODE -> mc.setScreen(new cn.omix.ui.agent.ZCodeAgentScreen(agentHub));
            case HARNESS -> {
                var runtime = WebUiRuntime.getInstance();
                var result = runtime.openAiScreen();
                if (result == im.webui.screen.WebScreenOpenResult.QUEUED) {
                    cn.omix.util.Util.log("&eAI WebUI is loading: " + runtime.getState());
                } else if (result == im.webui.screen.WebScreenOpenResult.FAILED) {
                    Throwable failure = runtime.getFailure();
                    cn.omix.util.Util.log("&cAI WebUI failed"
                            + (failure == null || failure.getMessage() == null ? "" : ": " + failure.getMessage()));
                }
            }
        }
    }

    private void syncAiScreenModule(cn.omix.util.ai.agent.AgentFrontendType frontend,
                                    cn.omix.util.ai.agent.AgentBackendType backend) {
        if (moduleManager == null) return;
        var module = moduleManager.getModule(cn.omix.module.impl.render.AIScreen.class);
        if (module != null) module.syncFromHub(frontend, backend);
    }

    private boolean shuttingDown;
    public void shutdown() {
        if (shuttingDown) return;
        shuttingDown = true;
        if (configManager != null) configManager.saveAll();
        if (moduleManager != null) {
            var translation = moduleManager.getModule(cn.omix.module.impl.render.InGameTranslation.class);
            if (translation != null) translation.close();
        }
        if (agentHub != null) agentHub.close();
        if (gameBridge != null) gameBridge.close();
        if (scriptManager != null) scriptManager.close();
        cn.omix.music.TritiumMusic.close();
        WebUiRuntime.getInstance().stop();
        if (fisProxyManager != null) fisProxyManager.close();
        cn.omix.util.sigma.SigmaWaypoints.get().close();
        cn.omix.util.sigma.SigmaMapCache.get().close();
        cn.omix.util.sigma.SigmaRearView.get().release();
        cn.omix.util.sigma.SigmaMaskEffect.close();
        cn.omix.util.sigma.SigmaBlur.close();
        cn.omix.util.sigma.SigmaOwnerNames.close();
        AccountManager.save();
    }
}
