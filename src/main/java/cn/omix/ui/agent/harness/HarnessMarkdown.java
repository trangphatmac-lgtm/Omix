package cn.omix.ui.agent.harness;

import cn.omix.util.ai.agent.AgentMessage;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Markdown block parser, inline span tokenizer (bold & inline code chips), Java/JSON syntax
 * tokenizer, and conversation turn/task grouper matching DeepSeek Harness UI layout.
 */
public final class HarnessMarkdown {
    private static final Set<String> KEYWORDS = Set.of(
            "package", "import", "public", "private", "protected", "class", "interface", "enum", "record",
            "final", "static", "volatile", "synchronized", "void", "return", "if", "else", "switch", "case",
            "default", "for", "while", "do", "break", "continue", "try", "catch", "finally", "throw", "throws",
            "new", "this", "super", "extends", "implements", "true", "false", "null", "var", "const", "let",
            "function", "async", "await", "export", "from", "boolean", "int", "long", "float", "double", "byte"
    );

    public enum BlockKind {
        HEADING,
        PARAGRAPH,
        BULLET,
        QUOTE,
        CODE,
        SPACER
    }

    public record InlineSpan(String text, boolean bold, boolean code) {
    }

    public record Block(BlockKind kind, int level, String prefix, List<InlineSpan> spans, String codeLang, String rawCode) {
    }

    public record CodeToken(String text, int kind) {
        public static final int PLAIN = 0;
        public static final int KEYWORD = 1;
        public static final int TYPE = 2;
        public static final int STRING = 3;
        public static final int COMMENT = 4;
        public static final int METHOD = 5;
    }

    public record PlanTask(String step, String status) {
        public boolean isCompleted() {
            return "completed".equalsIgnoreCase(status) || "done".equalsIgnoreCase(status);
        }

        public boolean isInProgress() {
            return "in_progress".equalsIgnoreCase(status) || "running".equalsIgnoreCase(status);
        }
    }

    /**
     * Groups flat {@link AgentMessage} lists into authentic DeepSeek Harness turns:
     * each turn starts with an optional USER message, followed by work steps (THINKING + CALLs),
     * followed by ASSISTANT replies.
     */
    public record TurnGroup(
            int turnNumber,
            AgentMessage userMessage,
            List<AgentMessage> workSteps,
            List<AgentMessage> assistantMessages,
            int durationSeconds
    ) {
    }

    private HarnessMarkdown() {
    }

    public static List<TurnGroup> groupTurns(List<AgentMessage> messages) {
        List<TurnGroup> turns = new ArrayList<>();
        if (messages == null || messages.isEmpty()) return turns;

        AgentMessage currentUser = null;
        List<AgentMessage> steps = new ArrayList<>();
        List<AgentMessage> replies = new ArrayList<>();
        int maxSec = 1;
        int turnNo = 1;

        for (AgentMessage msg : messages) {
            if (msg.role() == AgentMessage.Role.USER) {
                if (currentUser != null || !steps.isEmpty() || !replies.isEmpty()) {
                    turns.add(new TurnGroup(turnNo++, currentUser, List.copyOf(steps), List.copyOf(replies), maxSec));
                    steps.clear();
                    replies.clear();
                    maxSec = 1;
                }
                currentUser = msg;
            } else if (msg.role() == AgentMessage.Role.THINKING) {
                steps.add(msg);
                if (msg.meta() != null) {
                    try {
                        maxSec = Math.max(maxSec, Integer.parseInt(msg.meta().trim()));
                    } catch (NumberFormatException ignored) {
                    }
                }
            } else if (msg.role() == AgentMessage.Role.CALL) {
                if (!isPlanCall(msg)) {
                    steps.add(msg);
                }
            } else if (msg.role() == AgentMessage.Role.ASSISTANT) {
                replies.add(msg);
            }
        }
        if (currentUser != null || !steps.isEmpty() || !replies.isEmpty()) {
            turns.add(new TurnGroup(turnNo, currentUser, List.copyOf(steps), List.copyOf(replies), maxSec));
        }
        return turns;
    }

    public static boolean isPlanCall(AgentMessage msg) {
        if (msg == null || msg.role() != AgentMessage.Role.CALL) return false;
        String name = msg.callName();
        return "update_plan".equals(name) || "todo_write".equals(name);
    }

    public static List<PlanTask> extractLatestPlan(List<AgentMessage> messages) {
        if (messages == null || messages.isEmpty()) return List.of();
        for (int i = messages.size() - 1; i >= 0; i--) {
            AgentMessage msg = messages.get(i);
            String payload = msg.meta() != null && msg.meta().startsWith("{") ? msg.meta()
                    : isPlanCall(msg) ? msg.callArgs() : null;
            if (payload == null || payload.isBlank()) continue;
            try {
                JsonObject obj = JsonParser.parseString(payload).getAsJsonObject();
                JsonArray arr = obj.has("plan") && obj.get("plan").isJsonArray() ? obj.getAsJsonArray("plan")
                        : obj.has("todos") && obj.get("todos").isJsonArray() ? obj.getAsJsonArray("todos") : null;
                if (arr != null && !arr.isEmpty()) {
                    List<PlanTask> tasks = new ArrayList<>();
                    for (JsonElement el : arr) {
                        if (!el.isJsonObject()) continue;
                        JsonObject item = el.getAsJsonObject();
                        String step = item.has("step") ? item.get("step").getAsString()
                                : item.has("content") ? item.get("content").getAsString() : "";
                        String status = item.has("status") ? item.get("status").getAsString() : "pending";
                        if (!step.isBlank()) tasks.add(new PlanTask(step, status));
                    }
                    if (!tasks.isEmpty()) return List.copyOf(tasks);
                }
            } catch (Exception ignored) {
            }
        }
        return List.of();
    }

    public static List<Block> parseMarkdown(String raw) {
        List<Block> blocks = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return blocks;
        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("```")) {
                String lang = trimmed.substring(3).strip();
                if (lang.isEmpty()) lang = "text";
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].stripLeading().startsWith("```")) {
                    if (!code.isEmpty()) code.append('\n');
                    code.append(lines[i]);
                    i++;
                }
                if (i < lines.length) i++; // skip closing fence
                blocks.add(new Block(BlockKind.CODE, 0, "", List.of(), lang, code.toString()));
                continue;
            }
            if (trimmed.isEmpty()) {
                if (!blocks.isEmpty() && blocks.getLast().kind() != BlockKind.SPACER) {
                    blocks.add(new Block(BlockKind.SPACER, 0, "", List.of(), null, null));
                }
                i++;
                continue;
            }
            if (trimmed.startsWith("#")) {
                int hashes = 0;
                while (hashes < trimmed.length() && trimmed.charAt(hashes) == '#') hashes++;
                if (hashes <= 4 && hashes < trimmed.length() && trimmed.charAt(hashes) == ' ') {
                    String content = trimmed.substring(hashes + 1).strip();
                    blocks.add(new Block(BlockKind.HEADING, hashes, "", parseInline(content), null, null));
                    i++;
                    continue;
                }
            }
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ")) {
                String content = trimmed.substring(2).strip();
                blocks.add(new Block(BlockKind.BULLET, 0, "•", parseInline(content), null, null));
                i++;
                continue;
            }
            int dotIdx = numberedPrefixEnd(trimmed);
            if (dotIdx > 0) {
                String numPrefix = trimmed.substring(0, dotIdx);
                String content = trimmed.substring(dotIdx + 1).strip();
                blocks.add(new Block(BlockKind.BULLET, 0, numPrefix, parseInline(content), null, null));
                i++;
                continue;
            }
            if (trimmed.startsWith("> ") || trimmed.equals(">")) {
                String content = trimmed.length() > 2 ? trimmed.substring(2) : "";
                blocks.add(new Block(BlockKind.QUOTE, 0, "", parseInline(content), null, null));
                i++;
                continue;
            }
            blocks.add(new Block(BlockKind.PARAGRAPH, 0, "", parseInline(line), null, null));
            i++;
        }
        while (!blocks.isEmpty() && blocks.getLast().kind() == BlockKind.SPACER) {
            blocks.removeLast();
        }
        return blocks;
    }

    private static int numberedPrefixEnd(String s) {
        int i = 0;
        while (i < s.length() && i < 4 && Character.isDigit(s.charAt(i))) i++;
        if (i > 0 && i + 1 < s.length() && s.charAt(i) == '.' && s.charAt(i + 1) == ' ') {
            return i + 1;
        }
        return -1;
    }

    public static List<InlineSpan> parseInline(String line) {
        List<InlineSpan> spans = new ArrayList<>();
        if (line == null || line.isEmpty()) return spans;
        int i = 0;
        int n = line.length();
        StringBuilder plain = new StringBuilder();

        while (i < n) {
            char c = line.charAt(i);
            if (c == '`') {
                int end = line.indexOf('`', i + 1);
                if (end > i + 1) {
                    if (!plain.isEmpty()) {
                        spans.add(new InlineSpan(plain.toString(), false, false));
                        plain.setLength(0);
                    }
                    spans.add(new InlineSpan(line.substring(i + 1, end), false, true));
                    i = end + 1;
                    continue;
                }
            }
            if (c == '*' && i + 1 < n && line.charAt(i + 1) == '*') {
                int end = line.indexOf("**", i + 2);
                if (end > i + 2) {
                    if (!plain.isEmpty()) {
                        spans.add(new InlineSpan(plain.toString(), false, false));
                        plain.setLength(0);
                    }
                    spans.add(new InlineSpan(line.substring(i + 2, end), true, false));
                    i = end + 2;
                    continue;
                }
            }
            plain.append(c);
            i++;
        }
        if (!plain.isEmpty()) {
            spans.add(new InlineSpan(plain.toString(), false, false));
        }
        return spans;
    }

    public static List<CodeToken> tokenizeCodeLine(String line) {
        List<CodeToken> out = new ArrayList<>();
        if (line == null || line.isEmpty()) return out;
        int n = line.length();
        int i = 0;
        while (i < n) {
            char c = line.charAt(i);
            if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') {
                out.add(new CodeToken(line.substring(i), CodeToken.COMMENT));
                break;
            }
            if (c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                out.add(new CodeToken(line.substring(i), CodeToken.COMMENT));
                break;
            }
            if (c == '"' || c == '\'') {
                char quote = c;
                int j = i + 1;
                while (j < n) {
                    if (line.charAt(j) == '\\' && j + 1 < n) {
                        j += 2;
                    } else if (line.charAt(j) == quote) {
                        j++;
                        break;
                    } else {
                        j++;
                    }
                }
                out.add(new CodeToken(line.substring(i, j), CodeToken.STRING));
                i = j;
                continue;
            }
            if (Character.isJavaIdentifierStart(c)) {
                int j = i + 1;
                while (j < n && Character.isJavaIdentifierPart(line.charAt(j))) j++;
                String ident = line.substring(i, j);
                int kind = CodeToken.PLAIN;
                if (KEYWORDS.contains(ident)) {
                    kind = CodeToken.KEYWORD;
                } else if (Character.isUpperCase(ident.charAt(0))) {
                    kind = CodeToken.TYPE;
                } else if (j < n && line.charAt(j) == '(') {
                    kind = CodeToken.METHOD;
                }
                out.add(new CodeToken(ident, kind));
                i = j;
                continue;
            }
            int j = i + 1;
            while (j < n && !Character.isJavaIdentifierStart(line.charAt(j))
                    && line.charAt(j) != '"' && line.charAt(j) != '\''
                    && !(line.charAt(j) == '/' && j + 1 < n && line.charAt(j + 1) == '/')) {
                j++;
            }
            out.add(new CodeToken(line.substring(i, j), CodeToken.PLAIN));
            i = j;
        }
        return out;
    }
}
