package cn.omix.ui.agent.harness;

import cn.omix.Client;
import cn.omix.script.ScriptManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Workspace directory file tree scanner, file preview loader, Omix Java script status snapshot,
 * and recommended automation templates for the native DeepSeek Harness UI.
 */
public final class HarnessWorkspaceModel {
    public record FileNode(String name, String relativePath, Path path, boolean directory, int depth, long sizeBytes) {
    }

    public record ScriptInfo(String id, boolean loaded, boolean changed, List<String> tools, String jobState) {
    }

    public record AutomationTemplate(char icon, String title, String description, String schedule, String prompt) {
    }

    public static final List<AutomationTemplate> RECOMMENDED_AUTOMATIONS = List.of(
            new AutomationTemplate('\uE1EB', "游戏与脚本每日简报",
                    "汇总当前玩家状态、背包物品与 Workspace/scripts 已加载脚本的运行情况。",
                    "进入世界时 / 按需",
                    "请检查当前游戏状态（玩家坐标、生命值、背包摘要）并列出所有已加载的 Java 脚本状态。"),
            new AutomationTemplate('\uE20B', "脚本编译报错巡检",
                    "扫描 Workspace/scripts 下的 Java 脚本编译任务与异常日志，给出修复方案。",
                    "每次修改后",
                    "请调用 script_status 检查所有 Java 脚本是否有未加载或修改未生效的项，并排查潜在问题。"),
            new AutomationTemplate('\uE4B2', "协议数据包流量诊断",
                    "抓取最近的 Minecraft C2S / S2C 数据包日志，分析异常发包或反作弊回弹特征。",
                    "按需诊断",
                    "请读取最近的游戏数据包日志（getpacketlogs），分析收发包频率与是否存在异常回弹。"),
            new AutomationTemplate('\uE4FE', "自定义工具扩展巡检",
                    "检查脚本动态注册的 custom_ 工具列表及参数定义，确保与当前世界代际同步。",
                    "每日 10:00",
                    "请列出当前所有可用的游戏桥接工具与 custom_ 动态脚本工具，并说明各自用途。"),
            new AutomationTemplate('\uE0DC', "工作区文件结构整理",
                    "浏览 Workspace 工作区目录结构，整理未归档的测试脚本与文档说明。",
                    "每周五 17:00",
                    "请检查 Workspace 目录下的文件与脚本列表，输出一份清晰的工作区模块说明。"),
            new AutomationTemplate('\uE299', "客户端模块配置建议",
                    "结合当前游戏环境与模块状态，提供渲染与移动模块的参数调优建议。",
                    "按需触发",
                    "请查看当前客户端环境与模块参考文档，针对当前场景给出合理的模块配置建议。")
    );

    private final Path workspaceRoot;
    private final Set<String> expandedDirs = new HashSet<>(Set.of("scripts"));
    private List<FileNode> cachedTree = List.of();
    private long treeFetchedAt;

    private List<ScriptInfo> cachedScripts = List.of();
    private long scriptsFetchedAt;

    private String previewTitle = "";
    private String previewSubtitle = "";
    private String previewLang = "text";
    private String previewContent = "";

    public HarnessWorkspaceModel() {
        Path root;
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            root = mc != null && mc.runDirectory != null
                    ? mc.runDirectory.toPath().resolve("Workspace")
                    : Path.of("Workspace");
        } catch (Throwable t) {
            root = Path.of("Workspace");
        }
        this.workspaceRoot = root.toAbsolutePath().normalize();
    }

    public Path workspaceRoot() {
        return workspaceRoot;
    }

    public String workspaceDisplayPath() {
        String raw = workspaceRoot.toString();
        return raw.length() > 42 ? "…" + raw.substring(raw.length() - 41) : raw;
    }

    public boolean isDirExpanded(String relativePath) {
        return expandedDirs.contains(relativePath);
    }

    public void toggleDir(String relativePath) {
        if (!expandedDirs.remove(relativePath)) {
            expandedDirs.add(relativePath);
        }
        invalidateTree();
    }

    public void invalidateTree() {
        treeFetchedAt = 0L;
    }

    public List<FileNode> fileTree(String filterQuery) {
        long now = System.currentTimeMillis();
        if (now - treeFetchedAt > 2000L) {
            treeFetchedAt = now;
            cachedTree = scanDirectory();
        }
        if (filterQuery == null || filterQuery.isBlank()) {
            return cachedTree;
        }
        String q = filterQuery.trim().toLowerCase(Locale.ROOT);
        List<FileNode> filtered = new ArrayList<>();
        for (FileNode node : cachedTree) {
            if (node.relativePath().toLowerCase(Locale.ROOT).contains(q)) {
                filtered.add(node);
            }
        }
        return filtered;
    }

    private List<FileNode> scanDirectory() {
        List<FileNode> out = new ArrayList<>();
        if (!Files.isDirectory(workspaceRoot)) return out;
        walkDir(workspaceRoot, "", 0, out);
        return List.copyOf(out);
    }

    private void walkDir(Path dir, String prefix, int depth, List<FileNode> out) {
        if (depth > 4 || out.size() >= 250) return;
        List<Path> children;
        try (Stream<Path> stream = Files.list(dir)) {
            children = stream
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return !name.startsWith(".") && !"node_modules".equals(name) && !"build".equals(name);
                    })
                    .sorted(Comparator
                            .comparing((Path p) -> !Files.isDirectory(p))
                            .thenComparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .toList();
        } catch (Exception e) {
            return;
        }
        for (Path child : children) {
            if (out.size() >= 250) break;
            String name = child.getFileName().toString();
            String rel = prefix.isEmpty() ? name : prefix + "/" + name;
            boolean isDir = Files.isDirectory(child);
            long size = 0L;
            if (!isDir) {
                try {
                    size = Files.size(child);
                } catch (Exception ignored) {
                }
            }
            out.add(new FileNode(name, rel, child, isDir, depth, size));
            if (isDir && expandedDirs.contains(rel)) {
                walkDir(child, rel, depth + 1, out);
            }
        }
    }

    public void openFilePreview(FileNode node) {
        if (node == null || node.directory()) return;
        previewTitle = node.name();
        previewSubtitle = node.relativePath() + " · " + formatBytes(node.sizeBytes());
        previewLang = detectLang(node.name());
        try {
            byte[] bytes = Files.readAllBytes(node.path());
            int limit = Math.min(bytes.length, 32 * 1024);
            String content = new String(bytes, 0, limit, StandardCharsets.UTF_8);
            if (bytes.length > limit) {
                content += "\n// … (已截断，共 " + formatBytes(bytes.length) + ")";
            }
            previewContent = content;
        } catch (Exception e) {
            previewContent = "// 无法读取文件: " + e.getMessage();
        }
    }

    public void openCustomPreview(String title, String subtitle, String lang, String content) {
        this.previewTitle = title == null ? "" : title;
        this.previewSubtitle = subtitle == null ? "" : subtitle;
        this.previewLang = lang == null ? "json" : lang;
        this.previewContent = content == null ? "" : content;
    }

    public boolean hasPreview() {
        return !previewTitle.isEmpty();
    }

    public String previewTitle() {
        return previewTitle;
    }

    public String previewSubtitle() {
        return previewSubtitle;
    }

    public String previewLang() {
        return previewLang;
    }

    public String previewContent() {
        return previewContent;
    }

    public List<ScriptInfo> scripts() {
        long now = System.currentTimeMillis();
        if (now - scriptsFetchedAt < 800L) return cachedScripts;
        scriptsFetchedAt = now;
        ScriptManager mgr = Client.instance != null ? Client.instance.getScriptManager() : null;
        if (mgr == null) return List.of();
        try {
            JsonObject status = mgr.status();
            List<ScriptInfo> list = new ArrayList<>();
            if (status.has("scripts") && status.get("scripts").isJsonArray()) {
                for (JsonElement el : status.getAsJsonArray("scripts")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject o = el.getAsJsonObject();
                    String id = o.has("id") ? o.get("id").getAsString() : "";
                    boolean loaded = o.has("loaded") && o.get("loaded").getAsBoolean();
                    boolean changed = o.has("changed") && o.get("changed").getAsBoolean();
                    String jobState = o.has("latestJobState") && !o.get("latestJobState").isJsonNull()
                            ? o.get("latestJobState").getAsString() : null;
                    List<String> tools = new ArrayList<>();
                    if (o.has("tools") && o.get("tools").isJsonArray()) {
                        JsonArray arr = o.getAsJsonArray("tools");
                        for (JsonElement t : arr) {
                            if (t.isJsonObject() && t.getAsJsonObject().has("name")) {
                                tools.add(t.getAsJsonObject().get("name").getAsString());
                            }
                        }
                    }
                    if (!id.isBlank()) list.add(new ScriptInfo(id, loaded, changed, List.copyOf(tools), jobState));
                }
            }
            cachedScripts = List.copyOf(list);
        } catch (Exception ignored) {
        }
        return cachedScripts;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String detectLang(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".java")) return "java";
        if (lower.endsWith(".json")) return "json";
        if (lower.endsWith(".md")) return "markdown";
        if (lower.endsWith(".yml") || lower.endsWith(".yaml")) return "yaml";
        if (lower.endsWith(".js") || lower.endsWith(".mjs") || lower.endsWith(".ts")) return "js";
        return "text";
    }
}
