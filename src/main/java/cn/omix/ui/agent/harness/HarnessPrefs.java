package cn.omix.ui.agent.harness;

import cn.omix.Client;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Persisted user preferences for the native NanoVG DeepSeek Harness frontend
 * ({@code Omix/ai/harness-ui.json}), mirroring original Harness Settings options.
 */
public final class HarnessPrefs {
    public enum Appearance {
        LIGHT("浅色"),
        DARK("深色"),
        SYSTEM("跟随系统");

        private final String label;

        Appearance(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum AccessMode {
        WORKSPACE_EDIT("工作区内修改"),
        READ_ONLY("只读浏览"),
        FULL_ACCESS("完全访问");

        private final String label;

        AccessMode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum PresetMode {
        STANDARD("标准模式", "standard", "新任务默认", "处理代码、Java 脚本和游戏工具，适合大多数任务。Agent 会按需调用检索、脚本编译和游戏桥接工具。"),
        PTC("PTC 模式", "ptc", "内置", "包含标准模式的所有能力，更适合批量调用工具，并对结果进行筛选、整理、去重、统计或汇总的任务。"),
        MINIMAL("极简模式", "minimal", "内置", "精简上下文开销，优先直接回答或单步调用关键工具，适合快速问答和对比模型基础表现。"),
        CREATIVE("创造模式", "cordis", "内置", "用对话定制客户端能力：让 Agent 编写新 Java 脚本、动态注册 custom_ 工具并实时热加载到游戏中。");

        private final String title;
        private final String id;
        private final String tag;
        private final String description;

        PresetMode(String title, String id, String tag, String description) {
            this.title = title;
            this.id = id;
            this.tag = tag;
            this.description = description;
        }

        public String title() {
            return title;
        }

        public String id() {
            return id;
        }

        public String tag() {
            return tag;
        }

        public String description() {
            return description;
        }
    }

    public record AutomationTask(String id, String title, String description, String schedule, String prompt, boolean enabled) {
    }

    private Appearance appearance = Appearance.SYSTEM;
    private int chatFontSize = 14;
    private AccessMode accessMode = AccessMode.WORKSPACE_EDIT;
    private PresetMode presetMode = PresetMode.STANDARD;
    private boolean detailedSteps = true;
    private boolean autoCollapseSteps = true;
    private boolean codeWrap = true;
    private boolean sidebarExpanded = true;
    private boolean showArchivedSessions = false;
    private boolean teamCollab = false;
    private final Set<String> pinnedSessionIds = new LinkedHashSet<>();
    private final List<AutomationTask> automations = new ArrayList<>();

    private final Path file;

    public HarnessPrefs(Path file) {
        this.file = file;
        load();
    }

    public static HarnessPrefs loadDefault() {
        Path base;
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            base = mc != null && mc.runDirectory != null
                    ? mc.runDirectory.toPath().resolve(Client.name).resolve("ai")
                    : Path.of(Client.name, "ai");
        } catch (Throwable t) {
            base = Path.of("Omix", "ai");
        }
        return new HarnessPrefs(base.resolve("harness-ui.json"));
    }

    public HarnessTheme theme() {
        return appearance == Appearance.LIGHT ? HarnessTheme.LIGHT : HarnessTheme.DARK;
    }

    public Appearance appearance() {
        return appearance;
    }

    public void setAppearance(Appearance appearance) {
        if (appearance != null && this.appearance != appearance) {
            this.appearance = appearance;
            save();
        }
    }

    public int chatFontSize() {
        return chatFontSize;
    }

    public void setChatFontSize(int size) {
        int clamped = Math.max(12, Math.min(18, size));
        if (this.chatFontSize != clamped) {
            this.chatFontSize = clamped;
            save();
        }
    }

    public AccessMode accessMode() {
        return accessMode;
    }

    public void setAccessMode(AccessMode mode) {
        if (mode != null && this.accessMode != mode) {
            this.accessMode = mode;
            save();
        }
    }

    public PresetMode presetMode() {
        return presetMode;
    }

    public void setPresetMode(PresetMode mode) {
        if (mode != null && this.presetMode != mode) {
            this.presetMode = mode;
            save();
        }
    }

    public boolean detailedSteps() {
        return detailedSteps;
    }

    public void setDetailedSteps(boolean detailedSteps) {
        this.detailedSteps = detailedSteps;
        save();
    }

    public boolean autoCollapseSteps() {
        return autoCollapseSteps;
    }

    public void setAutoCollapseSteps(boolean autoCollapseSteps) {
        this.autoCollapseSteps = autoCollapseSteps;
        save();
    }

    public boolean codeWrap() {
        return codeWrap;
    }

    public void setCodeWrap(boolean codeWrap) {
        this.codeWrap = codeWrap;
        save();
    }

    public boolean sidebarExpanded() {
        return sidebarExpanded;
    }

    public void setSidebarExpanded(boolean sidebarExpanded) {
        this.sidebarExpanded = sidebarExpanded;
        save();
    }

    public boolean showArchivedSessions() {
        return showArchivedSessions;
    }

    public void setShowArchivedSessions(boolean showArchivedSessions) {
        this.showArchivedSessions = showArchivedSessions;
        save();
    }

    public boolean teamCollab() {
        return teamCollab;
    }

    public void setTeamCollab(boolean teamCollab) {
        this.teamCollab = teamCollab;
        save();
    }

    public boolean isPinned(String sessionId) {
        return sessionId != null && pinnedSessionIds.contains(sessionId);
    }

    public void togglePin(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return;
        if (!pinnedSessionIds.remove(sessionId)) {
            pinnedSessionIds.add(sessionId);
        }
        save();
    }

    public List<AutomationTask> automations() {
        return List.copyOf(automations);
    }

    public void addAutomation(AutomationTask task) {
        if (task == null) return;
        automations.removeIf(t -> t.id().equals(task.id()));
        automations.add(task);
        save();
    }

    public void toggleAutomation(String id) {
        for (int i = 0; i < automations.size(); i++) {
            AutomationTask t = automations.get(i);
            if (t.id().equals(id)) {
                automations.set(i, new AutomationTask(t.id(), t.title(), t.description(), t.schedule(), t.prompt(), !t.enabled()));
                save();
                return;
            }
        }
    }

    public void removeAutomation(String id) {
        if (automations.removeIf(t -> t.id().equals(id))) {
            save();
        }
    }

    private void load() {
        if (file == null || !Files.isRegularFile(file)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.has("appearance")) {
                try {
                    appearance = Appearance.valueOf(root.get("appearance").getAsString());
                } catch (IllegalArgumentException ignored) {
                }
            }
            if (root.has("chatFontSize")) {
                chatFontSize = Math.max(12, Math.min(18, root.get("chatFontSize").getAsInt()));
            }
            if (root.has("accessMode")) {
                try {
                    accessMode = AccessMode.valueOf(root.get("accessMode").getAsString());
                } catch (IllegalArgumentException ignored) {
                }
            }
            if (root.has("presetMode")) {
                try {
                    presetMode = PresetMode.valueOf(root.get("presetMode").getAsString());
                } catch (IllegalArgumentException ignored) {
                }
            }
            if (root.has("detailedSteps")) detailedSteps = root.get("detailedSteps").getAsBoolean();
            if (root.has("autoCollapseSteps")) autoCollapseSteps = root.get("autoCollapseSteps").getAsBoolean();
            if (root.has("codeWrap")) codeWrap = root.get("codeWrap").getAsBoolean();
            if (root.has("sidebarExpanded")) sidebarExpanded = root.get("sidebarExpanded").getAsBoolean();
            if (root.has("showArchivedSessions")) showArchivedSessions = root.get("showArchivedSessions").getAsBoolean();
            if (root.has("teamCollab")) teamCollab = root.get("teamCollab").getAsBoolean();
            if (root.has("pinned") && root.get("pinned").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("pinned")) {
                    if (el.isJsonPrimitive()) pinnedSessionIds.add(el.getAsString());
                }
            }
            if (root.has("automations") && root.get("automations").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("automations")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject o = el.getAsJsonObject();
                    automations.add(new AutomationTask(
                            o.has("id") ? o.get("id").getAsString() : String.valueOf(System.nanoTime()),
                            o.has("title") ? o.get("title").getAsString() : "任务",
                            o.has("description") ? o.get("description").getAsString() : "",
                            o.has("schedule") ? o.get("schedule").getAsString() : "手动 / 按需",
                            o.has("prompt") ? o.get("prompt").getAsString() : "",
                            !o.has("enabled") || o.get("enabled").getAsBoolean()
                    ));
                }
            }
        } catch (Exception ignored) {
        }
    }

    public void save() {
        if (file == null) return;
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("appearance", appearance.name());
            root.addProperty("chatFontSize", chatFontSize);
            root.addProperty("accessMode", accessMode.name());
            root.addProperty("presetMode", presetMode.name());
            root.addProperty("detailedSteps", detailedSteps);
            root.addProperty("autoCollapseSteps", autoCollapseSteps);
            root.addProperty("codeWrap", codeWrap);
            root.addProperty("sidebarExpanded", sidebarExpanded);
            root.addProperty("showArchivedSessions", showArchivedSessions);
            root.addProperty("teamCollab", teamCollab);
            JsonArray pinned = new JsonArray();
            for (String id : pinnedSessionIds) pinned.add(id);
            root.add("pinned", pinned);
            JsonArray autos = new JsonArray();
            for (AutomationTask t : automations) {
                JsonObject o = new JsonObject();
                o.addProperty("id", t.id());
                o.addProperty("title", t.title());
                o.addProperty("description", t.description());
                o.addProperty("schedule", t.schedule());
                o.addProperty("prompt", t.prompt());
                o.addProperty("enabled", t.enabled());
                autos.add(o);
            }
            root.add("automations", autos);
            Files.writeString(file, root.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }
}
