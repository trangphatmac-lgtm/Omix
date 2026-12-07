package im.webui;

import cn.omix.Client;
import cn.omix.ui.panel.PanelClickGuiScreen;
import cn.omix.ui.script.ScriptManagerScreen;
import com.google.gson.JsonObject;
import im.webui.interop.ClickGuiInteropBridge;
import im.webui.interop.InteropResponse;
import im.webui.interop.InteropServer;
import im.webui.interop.PersistentLocalStorage;
import im.webui.screen.WebScreenOpenResult;
import im.webui.screen.WebScreenType;
import im.webui.theme.WebThemeManager;
import io.netty.handler.codec.http.HttpResponseStatus;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Headless local HTTP + WebSocket interop server powering {@code .webpanel},
 * script custom web pages (opened in the system browser), and offline script docs.
 * No embedded Chromium / MCEF runtime is used.
 */
public final class WebUiRuntime {
    private static final WebUiRuntime INSTANCE = new WebUiRuntime();

    private final WebThemeManager themeManager = new WebThemeManager();
    private volatile WebUiState state = WebUiState.NEW;
    private volatile Throwable failure;
    private InteropServer interopServer;
    private PersistentLocalStorage localStorage;

    private WebUiRuntime() {
    }

    public static WebUiRuntime getInstance() {
        return INSTANCE;
    }

    public WebUiState getState() {
        return state;
    }

    public Throwable getFailure() {
        return failure;
    }

    public InteropServer getInteropServer() {
        if (interopServer == null) {
            throw new IllegalStateException("WebUI interop server has not started");
        }
        return interopServer;
    }

    public void notifyModulesChanged() {
        if (interopServer != null) {
            interopServer.broadcast("modulesChanged", new JsonObject());
        }
    }

    public WebThemeManager getThemeManager() {
        return themeManager;
    }

    public String getWebPanelUrl() {
        return getInteropServer().getAuthenticatedBaseUrl()
                + "#/" + WebScreenType.CLICK_GUI.routeName();
    }

    public String getScriptPageUrl(String id, long generation) {
        String encodedId = URLEncoder.encode(id, StandardCharsets.UTF_8);
        return getInteropServer().getAuthenticatedUrl(
                "/api/v1/scripts/page?id=" + encodedId + "&generation=" + generation
        );
    }

    public String getScriptDocsUrl() {
        return getInteropServer().getAuthenticatedUrl("/script-docs/index.html");
    }

    public void openScriptDocsInBrowser() {
        openExternalUrl(getScriptDocsUrl());
    }

    public void openExternalUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("URL is empty");
        }
        Util.getOperatingSystem().open(URI.create(url));
    }

    public void start() {
        if (state != WebUiState.NEW && state != WebUiState.STOPPED) {
            return;
        }
        try {
            Path webUiDirectory = Path.of(
                    MinecraftClient.getInstance().runDirectory.getPath(),
                    "Omix",
                    "webui"
            );
            localStorage = new PersistentLocalStorage(
                    webUiDirectory.resolve("local-storage.json")
            );
            localStorage.load();
            interopServer = new InteropServer(() -> "none", ignored -> {});
            interopServer.start();
            new ClickGuiInteropBridge(interopServer);
            new cn.omix.util.script.ScriptInteropBridge(interopServer);
            registerStorageRoutes();
            themeManager.useBundled(interopServer.getAuthenticatedBaseUrl());
            state = WebUiState.READY;
        } catch (Throwable throwable) {
            fail(throwable);
        }
    }

    public WebScreenOpenResult openScreen(String routeName) {
        WebScreenType type = WebScreenType.byName(routeName);
        if (type == null) {
            Client.logger.warn("Unknown WebUI screen route: {}", routeName);
            return WebScreenOpenResult.FAILED;
        }
        return openScreen(type);
    }

    public WebScreenOpenResult openScreen(WebScreenType type) {
        if (type == null) {
            return WebScreenOpenResult.FAILED;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (type.equals(WebScreenType.SCRIPTS)) {
            client.setScreen(new ScriptManagerScreen());
            return WebScreenOpenResult.OPENED;
        }
        if (type.equals(WebScreenType.CLICK_GUI)) {
            client.setScreen(new PanelClickGuiScreen());
            return WebScreenOpenResult.OPENED;
        }
        if (state != WebUiState.READY || interopServer == null) {
            Client.logger.error("Cannot open external page {} while runtime is {}", type.routeName(), state);
            return WebScreenOpenResult.FAILED;
        }
        try {
            openExternalUrl(themeManager.getScreenUrl(type));
            return WebScreenOpenResult.OPENED;
        } catch (Throwable throwable) {
            Client.logger.error("Failed to open external browser for route {}", type.routeName(), throwable);
            return WebScreenOpenResult.FAILED;
        }
    }

    public void stop() {
        if (state == WebUiState.STOPPED) {
            return;
        }
        if (interopServer != null) {
            interopServer.stop();
        }
        state = WebUiState.STOPPED;
    }

    private void fail(Throwable throwable) {
        failure = throwable;
        state = WebUiState.FAILED;
        Client.logger.error("WebUI interop server failed", throwable);
    }

    private void registerStorageRoutes() {
        var routes = interopServer.getRoutes();
        routes.get("/api/v1/client/localStorage/all", ignored ->
                InteropResponse.json(HttpResponseStatus.OK, localStorage.all()));
        routes.put("/api/v1/client/localStorage/all", request -> {
            try {
                localStorage.replace(request.body());
                return InteropResponse.noContent();
            } catch (Exception exception) {
                Client.logger.error("Failed to replace WebUI local storage", exception);
                return InteropResponse.text(HttpResponseStatus.INTERNAL_SERVER_ERROR, "Storage write failed");
            }
        });
        routes.get("/api/v1/client/localStorage", request -> {
            String key = firstQueryValue(request.query(), "key");
            if (key == null) {
                return InteropResponse.text(HttpResponseStatus.BAD_REQUEST, "Missing key");
            }
            var value = localStorage.get(key);
            if (value == null) {
                return InteropResponse.text(HttpResponseStatus.NOT_FOUND, "No value");
            }
            JsonObject response = new JsonObject();
            response.add("value", value);
            return InteropResponse.json(HttpResponseStatus.OK, response);
        });
        routes.put("/api/v1/client/localStorage", request -> {
            JsonObject body = request.body();
            if (!body.has("key") || !body.has("value")) {
                return InteropResponse.text(HttpResponseStatus.BAD_REQUEST, "Missing key or value");
            }
            try {
                localStorage.put(body.get("key").getAsString(), body.get("value"));
                return InteropResponse.noContent();
            } catch (Exception exception) {
                Client.logger.error("Failed to write WebUI local storage", exception);
                return InteropResponse.text(HttpResponseStatus.INTERNAL_SERVER_ERROR, "Storage write failed");
            }
        });
        routes.post("/api/v1/client/closeScreen", ignored -> InteropResponse.noContent());
        routes.delete("/api/v1/client/localStorage", request -> {
            String key = firstQueryValue(request.query(), "key");
            if (key == null) {
                return InteropResponse.text(HttpResponseStatus.BAD_REQUEST, "Missing key");
            }
            try {
                return localStorage.delete(key)
                        ? InteropResponse.noContent()
                        : InteropResponse.text(HttpResponseStatus.NOT_FOUND, "No value");
            } catch (Exception exception) {
                Client.logger.error("Failed to delete WebUI local storage", exception);
                return InteropResponse.text(HttpResponseStatus.INTERNAL_SERVER_ERROR, "Storage write failed");
            }
        });
    }

    private static String firstQueryValue(java.util.Map<String, java.util.List<String>> query, String key) {
        java.util.List<String> values = query.get(key);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }
}
