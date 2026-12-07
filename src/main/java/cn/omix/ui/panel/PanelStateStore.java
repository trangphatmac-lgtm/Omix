package cn.omix.ui.panel;

import cn.omix.Client;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persists theme and navigation state for the native NanoVG Panel ClickGUI
 * ({@code Omix/panel-clickgui.json}), matching the original Web ClickGUI's
 * {@code clickgui.theme.v1} and {@code clickgui.navigation.v1} storage.
 */
public final class PanelStateStore {
    public enum View {
        MODULES,
        CONFIGS
    }

    private final Path file;

    private boolean darkTheme = false;
    private View view = View.MODULES;
    private String activeCategory = "Combat";
    private String selectedModuleName = "";
    private String search = "";
    private String selectedConfig = "";
    private float moduleScroll = 0f;
    private float settingsScroll = 0f;
    private float configScroll = 0f;

    public PanelStateStore(Path file) {
        this.file = file;
        load();
    }

    public static PanelStateStore loadDefault() {
        Path base;
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            base = mc != null && mc.runDirectory != null
                    ? mc.runDirectory.toPath().resolve(Client.name)
                    : Path.of(Client.name);
        } catch (Throwable ignored) {
            base = Path.of("Omix");
        }
        return new PanelStateStore(base.resolve("panel-clickgui.json"));
    }

    public boolean isDarkTheme() {
        return darkTheme;
    }

    public void setDarkTheme(boolean darkTheme) {
        this.darkTheme = darkTheme;
    }

    public View getView() {
        return view;
    }

    public void setView(View view) {
        this.view = view == View.CONFIGS ? View.CONFIGS : View.MODULES;
    }

    public String getActiveCategory() {
        return activeCategory;
    }

    public void setActiveCategory(String activeCategory) {
        this.activeCategory = activeCategory == null || activeCategory.isBlank() ? "Combat" : activeCategory;
    }

    public String getSelectedModuleName() {
        return selectedModuleName;
    }

    public void setSelectedModuleName(String selectedModuleName) {
        this.selectedModuleName = selectedModuleName == null ? "" : selectedModuleName;
    }

    public String getSearch() {
        return search;
    }

    public void setSearch(String search) {
        this.search = search == null ? "" : search;
    }

    public String getSelectedConfig() {
        return selectedConfig;
    }

    public void setSelectedConfig(String selectedConfig) {
        this.selectedConfig = selectedConfig == null ? "" : selectedConfig;
    }

    public float getModuleScroll() {
        return moduleScroll;
    }

    public void setModuleScroll(float moduleScroll) {
        this.moduleScroll = sanitizeScroll(moduleScroll);
    }

    public float getSettingsScroll() {
        return settingsScroll;
    }

    public void setSettingsScroll(float settingsScroll) {
        this.settingsScroll = sanitizeScroll(settingsScroll);
    }

    public float getConfigScroll() {
        return configScroll;
    }

    public void setConfigScroll(float configScroll) {
        this.configScroll = sanitizeScroll(configScroll);
    }

    public void load() {
        if (file == null || !Files.isRegularFile(file)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.has("theme") && root.get("theme").isJsonPrimitive()) {
                darkTheme = "dark".equalsIgnoreCase(root.get("theme").getAsString());
            }
            if (root.has("view") && root.get("view").isJsonPrimitive()) {
                view = "configs".equalsIgnoreCase(root.get("view").getAsString()) ? View.CONFIGS : View.MODULES;
            }
            activeCategory = readString(root, "activeCategory", "Combat");
            selectedModuleName = readString(root, "selectedModuleName", "");
            search = readString(root, "search", "");
            selectedConfig = readString(root, "selectedConfig", "");
            moduleScroll = readScroll(root, "moduleScroll");
            settingsScroll = readScroll(root, "settingsScroll");
            configScroll = readScroll(root, "configScroll");
        } catch (Exception ignored) {
            // Keep defaults when stored file is corrupt or unavailable.
        }
    }

    public void save() {
        if (file == null) return;
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            JsonObject root = new JsonObject();
            root.addProperty("theme", darkTheme ? "dark" : "light");
            root.addProperty("view", view == View.CONFIGS ? "configs" : "modules");
            root.addProperty("activeCategory", activeCategory);
            root.addProperty("selectedModuleName", selectedModuleName);
            root.addProperty("search", search);
            root.addProperty("selectedConfig", selectedConfig);
            root.addProperty("moduleScroll", moduleScroll);
            root.addProperty("settingsScroll", settingsScroll);
            root.addProperty("configScroll", configScroll);
            Files.writeString(file, root.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    private static String readString(JsonObject obj, String key, String fallback) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return fallback;
        String value = obj.get(key).getAsString();
        return value == null ? fallback : value;
    }

    private static float readScroll(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return 0f;
        try {
            return sanitizeScroll(obj.get(key).getAsFloat());
        } catch (Exception ignored) {
            return 0f;
        }
    }

    private static float sanitizeScroll(float value) {
        return Float.isFinite(value) ? Math.max(0f, value) : 0f;
    }
}
