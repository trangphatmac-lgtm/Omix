package cn.omix.util.ai.codex;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Multi-protocol HTTP client for the Codex Agent's generic API channel:
 * OpenAI Chat Completions, OpenAI Responses, Anthropic Messages, and Google Gemini.
 */
public final class CodexApiProviderClient {
    public record Completion(String text, String reasoning, List<CodexApiToolCall> calls) {
        public Completion(String text, List<CodexApiToolCall> calls) {
            this(text, "", calls);
        }
    }

    private CodexApiProviderClient() {
    }

    public static Completion complete(CodexApiProviderConfig config, String system,
                                      List<CodexApiMessage> history, JsonArray tools) throws IOException {
        return complete(CodexHttp.client(), config, system, history, tools);
    }

    public static Completion complete(HttpClient httpClient, CodexApiProviderConfig config, String system,
                                      List<CodexApiMessage> history, JsonArray tools) throws IOException {
        JsonObject body = switch (config.protocol()) {
            case OPENAI_CHAT -> openAiChatBody(config, system, history, tools);
            case OPENAI_RESPONSES -> openAiResponsesBody(config, system, history, tools);
            case ANTHROPIC_MESSAGES -> anthropicBody(config, system, history, tools);
            case GEMINI -> geminiBody(config, system, history, tools);
        };
        URI endpoint = switch (config.protocol()) {
            case OPENAI_CHAT -> endpoint(config.baseUrl(), "/chat/completions");
            case OPENAI_RESPONSES -> endpoint(config.baseUrl(), "/responses");
            case ANTHROPIC_MESSAGES -> anthropicEndpoint(config.baseUrl(), "/messages");
            case GEMINI -> geminiGenerateEndpoint(config.baseUrl(), config.selectedModel());
        };
        JsonObject response = postWithReasoningFallback(httpClient, config, endpoint, body);
        return switch (config.protocol()) {
            case OPENAI_CHAT -> parseOpenAiChat(response);
            case OPENAI_RESPONSES -> parseOpenAiResponses(response);
            case ANTHROPIC_MESSAGES -> parseAnthropic(response);
            case GEMINI -> parseGemini(response);
        };
    }

    public static List<CodexApiModel> fetchModels(CodexApiProviderConfig config) throws IOException {
        return fetchModels(CodexHttp.client(), config);
    }

    public static List<CodexApiModel> fetchModels(HttpClient httpClient, CodexApiProviderConfig config) throws IOException {
        URI endpoint = switch (config.protocol()) {
            case OPENAI_CHAT, OPENAI_RESPONSES -> endpoint(config.baseUrl(), "/models");
            case ANTHROPIC_MESSAGES -> anthropicEndpoint(config.baseUrl(), "/models");
            case GEMINI -> geminiModelsEndpoint(config.baseUrl());
        };
        JsonObject response = get(httpClient, config, endpoint);
        return switch (config.protocol()) {
            case OPENAI_CHAT, OPENAI_RESPONSES -> parseOpenAiModels(response);
            case ANTHROPIC_MESSAGES -> parseAnthropicModels(response);
            case GEMINI -> parseGeminiModels(response);
        };
    }

    private static JsonObject openAiChatBody(CodexApiProviderConfig config, String system,
                                             List<CodexApiMessage> history, JsonArray tools) {
        JsonObject body = new JsonObject();
        body.addProperty("model", config.selectedModel());
        body.addProperty("stream", false);
        JsonArray messages = new JsonArray();
        if (system != null && !system.isBlank()) {
            JsonObject message = new JsonObject();
            message.addProperty("role", "system");
            message.addProperty("content", system);
            messages.add(message);
        }
        for (CodexApiMessage item : history) {
            JsonObject message = new JsonObject();
            if ("tool".equals(item.role())) {
                message.addProperty("role", "tool");
                message.addProperty("tool_call_id", item.toolCallId());
                message.addProperty("content", item.content());
            } else if ("assistant".equals(item.role()) && !item.calls().isEmpty()) {
                message.addProperty("role", "assistant");
                message.addProperty("content", item.content());
                JsonArray calls = new JsonArray();
                for (CodexApiToolCall call : item.calls()) {
                    JsonObject entry = new JsonObject();
                    entry.addProperty("id", call.id());
                    entry.addProperty("type", "function");
                    JsonObject function = new JsonObject();
                    function.addProperty("name", call.name());
                    function.addProperty("arguments", call.arguments());
                    entry.add("function", function);
                    calls.add(entry);
                }
                message.add("tool_calls", calls);
            } else {
                message.addProperty("role", item.role());
                message.addProperty("content", item.content());
            }
            messages.add(message);
        }
        body.add("messages", messages);
        JsonArray chatTools = new JsonArray();
        for (JsonElement element : tools) {
            if (!element.isJsonObject()) continue;
            JsonObject definition = element.getAsJsonObject();
            JsonObject tool = new JsonObject();
            tool.addProperty("type", "function");
            JsonObject function = new JsonObject();
            function.addProperty("name", string(definition, "name", ""));
            function.addProperty("description", string(definition, "description", ""));
            function.add("parameters", definition.has("parameters")
                    ? definition.get("parameters") : new JsonObject());
            tool.add("function", function);
            chatTools.add(tool);
        }
        if (!chatTools.isEmpty()) {
            body.add("tools", chatTools);
            body.addProperty("tool_choice", "auto");
        }
        String effort = normalizeEffort(config.effort());
        if (!isEffortOff(effort)) {
            body.addProperty("reasoning_effort", openAiChatEffort(effort));
        }
        return body;
    }

    private static JsonObject openAiResponsesBody(CodexApiProviderConfig config, String system,
                                                  List<CodexApiMessage> history, JsonArray tools) {
        JsonObject body = new JsonObject();
        body.addProperty("model", config.selectedModel());
        if (system != null && !system.isBlank()) body.addProperty("instructions", system);
        JsonArray input = new JsonArray();
        for (CodexApiMessage item : history) {
            if ("tool".equals(item.role())) {
                JsonObject output = new JsonObject();
                output.addProperty("type", "function_call_output");
                output.addProperty("call_id", item.toolCallId());
                output.addProperty("output", item.content());
                input.add(output);
            } else if ("assistant".equals(item.role()) && !item.calls().isEmpty()) {
                if (!item.content().isBlank()) input.add(responseMessage("assistant", item.content()));
                for (CodexApiToolCall call : item.calls()) {
                    JsonObject function = new JsonObject();
                    function.addProperty("type", "function_call");
                    function.addProperty("call_id", call.id());
                    function.addProperty("name", call.name());
                    function.addProperty("arguments", call.arguments());
                    input.add(function);
                }
            } else {
                input.add(responseMessage(item.role(), item.content()));
            }
        }
        body.add("input", input);
        if (!tools.isEmpty()) {
            body.add("tools", tools);
            body.addProperty("tool_choice", "auto");
        }
        body.addProperty("store", false);
        String effort = normalizeEffort(config.effort());
        if (!isEffortOff(effort)) {
            JsonObject reasoning = new JsonObject();
            reasoning.addProperty("effort", effort);
            reasoning.addProperty("summary", "auto");
            body.add("reasoning", reasoning);
        }
        return body;
    }

    private static JsonObject responseMessage(String role, String text) {
        JsonObject message = new JsonObject();
        message.addProperty("type", "message");
        message.addProperty("role", role);
        JsonObject content = new JsonObject();
        content.addProperty("type", "assistant".equals(role) ? "output_text" : "input_text");
        content.addProperty("text", text);
        JsonArray contents = new JsonArray();
        contents.add(content);
        message.add("content", contents);
        return message;
    }

    private static JsonObject anthropicBody(CodexApiProviderConfig config, String system,
                                            List<CodexApiMessage> history, JsonArray tools) {
        JsonObject body = new JsonObject();
        body.addProperty("model", config.selectedModel());
        body.addProperty("max_tokens", 8192);
        if (system != null && !system.isBlank()) body.addProperty("system", system);
        JsonArray messages = new JsonArray();
        for (CodexApiMessage item : history) {
            String role = "assistant".equals(item.role()) ? "assistant" : "user";
            JsonArray content = new JsonArray();
            if ("tool".equals(item.role())) {
                JsonObject block = new JsonObject();
                block.addProperty("type", "tool_result");
                block.addProperty("tool_use_id", item.toolCallId());
                block.addProperty("content", item.content());
                content.add(block);
            } else if ("assistant".equals(item.role())) {
                if (!item.content().isBlank()) {
                    JsonObject text = new JsonObject();
                    text.addProperty("type", "text");
                    text.addProperty("text", item.content());
                    content.add(text);
                }
                for (CodexApiToolCall call : item.calls()) {
                    JsonObject tool = new JsonObject();
                    tool.addProperty("type", "tool_use");
                    tool.addProperty("id", call.id());
                    tool.addProperty("name", call.name());
                    tool.add("input", parseObject(call.arguments()));
                    content.add(tool);
                }
            } else {
                JsonObject text = new JsonObject();
                text.addProperty("type", "text");
                text.addProperty("text", item.content());
                content.add(text);
            }
            if (content.isEmpty()) continue;
            JsonObject last = messages.isEmpty() ? null : messages.get(messages.size() - 1).getAsJsonObject();
            if (last != null && role.equals(string(last, "role", ""))) {
                JsonArray existing = last.getAsJsonArray("content");
                for (JsonElement block : content) existing.add(block);
            } else {
                JsonObject message = new JsonObject();
                message.addProperty("role", role);
                message.add("content", content);
                messages.add(message);
            }
        }
        body.add("messages", messages);
        JsonArray anthropicTools = new JsonArray();
        for (JsonElement element : tools) {
            if (!element.isJsonObject()) continue;
            JsonObject definition = element.getAsJsonObject();
            JsonObject tool = new JsonObject();
            tool.addProperty("name", string(definition, "name", ""));
            tool.addProperty("description", string(definition, "description", ""));
            tool.add("input_schema", definition.has("parameters")
                    ? definition.get("parameters") : new JsonObject());
            anthropicTools.add(tool);
        }
        if (!anthropicTools.isEmpty()) body.add("tools", anthropicTools);
        applyAnthropicReasoning(body, config);
        return body;
    }

    private static void applyAnthropicReasoning(JsonObject body, CodexApiProviderConfig config) {
        String effort = normalizeEffort(config.effort());
        boolean deepseekEndpoint = isDeepSeekTarget(config);
        if (isEffortOff(effort)) {
            if (deepseekEndpoint) {
                JsonObject thinking = new JsonObject();
                thinking.addProperty("type", "disabled");
                body.add("thinking", thinking);
            }
            return;
        }
        if (deepseekEndpoint) {
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "enabled");
            body.add("thinking", thinking);
            JsonObject outputConfig = new JsonObject();
            outputConfig.addProperty("effort", switch (effort) {
                case "minimal", "low" -> "low";
                case "xhigh", "max" -> "max";
                default -> "high";
            });
            body.add("output_config", outputConfig);
            return;
        }
        int budget = thinkingBudgetForEffort(effort);
        JsonObject thinking = new JsonObject();
        thinking.addProperty("type", "enabled");
        thinking.addProperty("budget_tokens", budget);
        body.add("thinking", thinking);
        body.addProperty("max_tokens", Math.max(8192, budget + 8192));
    }

    private static JsonObject geminiBody(CodexApiProviderConfig config, String system,
                                         List<CodexApiMessage> history, JsonArray tools) {
        JsonObject body = new JsonObject();
        if (system != null && !system.isBlank()) {
            JsonObject instruction = new JsonObject();
            JsonObject part = new JsonObject();
            part.addProperty("text", system);
            JsonArray parts = new JsonArray();
            parts.add(part);
            instruction.add("parts", parts);
            body.add("systemInstruction", instruction);
        }
        JsonArray contents = new JsonArray();
        for (CodexApiMessage item : history) {
            String role = "assistant".equals(item.role()) ? "model" : "user";
            JsonArray parts = new JsonArray();
            if ("tool".equals(item.role())) {
                JsonObject function = new JsonObject();
                function.addProperty("name", item.toolName());
                JsonObject response = new JsonObject();
                response.addProperty("result", item.content());
                function.add("response", response);
                JsonObject part = new JsonObject();
                part.add("functionResponse", function);
                parts.add(part);
            } else {
                if (!item.content().isBlank()) {
                    JsonObject part = new JsonObject();
                    part.addProperty("text", item.content());
                    parts.add(part);
                }
                for (CodexApiToolCall call : item.calls()) {
                    JsonObject function = new JsonObject();
                    function.addProperty("name", call.name());
                    function.add("args", parseObject(call.arguments()));
                    JsonObject part = new JsonObject();
                    part.add("functionCall", function);
                    parts.add(part);
                }
            }
            if (parts.isEmpty()) continue;
            JsonObject last = contents.isEmpty() ? null : contents.get(contents.size() - 1).getAsJsonObject();
            if (last != null && role.equals(string(last, "role", ""))) {
                JsonArray existing = last.getAsJsonArray("parts");
                for (JsonElement part : parts) existing.add(part);
            } else {
                JsonObject content = new JsonObject();
                content.addProperty("role", role);
                content.add("parts", parts);
                contents.add(content);
            }
        }
        body.add("contents", contents);
        JsonArray declarations = new JsonArray();
        for (JsonElement element : tools) {
            if (!element.isJsonObject()) continue;
            JsonObject definition = element.getAsJsonObject();
            JsonObject declaration = new JsonObject();
            declaration.addProperty("name", string(definition, "name", ""));
            declaration.addProperty("description", string(definition, "description", ""));
            declaration.add("parameters", sanitizeGeminiSchema(definition.has("parameters")
                    ? definition.get("parameters") : new JsonObject()));
            declarations.add(declaration);
        }
        if (!declarations.isEmpty()) {
            JsonObject tool = new JsonObject();
            tool.add("functionDeclarations", declarations);
            JsonArray toolArray = new JsonArray();
            toolArray.add(tool);
            body.add("tools", toolArray);
        }
        applyGeminiReasoning(body, config);
        return body;
    }

    private static void applyGeminiReasoning(JsonObject body, CodexApiProviderConfig config) {
        String effort = normalizeEffort(config.effort());
        JsonObject generationConfig = new JsonObject();
        JsonObject thinkingConfig = new JsonObject();
        if (isEffortOff(effort)) {
            thinkingConfig.addProperty("thinkingBudget", 0);
        } else if (isGemini3Model(config.selectedModel())) {
            thinkingConfig.addProperty("includeThoughts", true);
            thinkingConfig.addProperty("thinkingLevel", switch (effort) {
                case "minimal", "low" -> "LOW";
                case "medium" -> "MEDIUM";
                default -> "HIGH";
            });
        } else {
            thinkingConfig.addProperty("includeThoughts", true);
            thinkingConfig.addProperty("thinkingBudget", thinkingBudgetForEffort(effort));
        }
        generationConfig.add("thinkingConfig", thinkingConfig);
        body.add("generationConfig", generationConfig);
    }

    private static String normalizeEffort(String raw) {
        if (raw == null || raw.isBlank()) return "high";
        String lower = raw.strip().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "ultra" -> "max";
            case "very_high" -> "xhigh";
            default -> lower;
        };
    }

    private static boolean isEffortOff(String effort) {
        return "off".equals(effort) || "none".equals(effort) || "disabled".equals(effort);
    }

    private static String openAiChatEffort(String effort) {
        return switch (effort) {
            case "minimal", "low", "medium", "high", "xhigh" -> effort;
            case "max" -> "xhigh";
            default -> "high";
        };
    }

    private static int thinkingBudgetForEffort(String effort) {
        return switch (effort) {
            case "minimal" -> 1024;
            case "low" -> 2048;
            case "medium" -> 8192;
            case "xhigh" -> 24576;
            case "max" -> 32768;
            default -> 16384;
        };
    }

    private static boolean isDeepSeekTarget(CodexApiProviderConfig config) {
        String url = config.baseUrl() == null ? "" : config.baseUrl().toLowerCase(Locale.ROOT);
        String model = config.selectedModel() == null ? "" : config.selectedModel().toLowerCase(Locale.ROOT);
        return url.contains("deepseek") || model.contains("deepseek");
    }

    private static boolean isGemini3Model(String model) {
        return model != null && model.toLowerCase(Locale.ROOT).contains("gemini-3");
    }

    private static JsonObject postWithReasoningFallback(HttpClient httpClient, CodexApiProviderConfig config,
                                                        URI endpoint, JsonObject body) throws IOException {
        JsonObject current = body.deepCopy();
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                return post(httpClient, config, endpoint, current);
            } catch (IOException error) {
                JsonObject next = downgradeReasoningBody(config, current, error.getMessage());
                if (next == null) throw error;
                current = next;
            }
        }
        return post(httpClient, config, endpoint, current);
    }

    private static JsonObject downgradeReasoningBody(CodexApiProviderConfig config, JsonObject body, String errorMessage) {
        if (errorMessage == null || !errorMessage.startsWith("HTTP 400:")) return null;
        String lower = errorMessage.toLowerCase(Locale.ROOT);
        boolean mentionsReasoning = lower.contains("reasoning") || lower.contains("thinking")
                || lower.contains("effort") || lower.contains("output_config") || lower.contains("budget")
                || lower.contains("summary") || lower.contains("unsupported") || lower.contains("unknown")
                || lower.contains("unrecognized") || lower.contains("extra_forbidden") || lower.contains("invalid");
        if (!mentionsReasoning) return null;

        JsonObject copy = body.deepCopy();
        return switch (config.protocol()) {
            case OPENAI_CHAT -> {
                if (!copy.has("reasoning_effort")) yield null;
                String current = string(copy, "reasoning_effort", "");
                if ("xhigh".equals(current) || "max".equals(current)) {
                    copy.addProperty("reasoning_effort", "high");
                    yield copy;
                }
                copy.remove("reasoning_effort");
                yield copy;
            }
            case OPENAI_RESPONSES -> {
                if (!copy.has("reasoning") || !copy.get("reasoning").isJsonObject()) yield null;
                JsonObject reasoning = copy.getAsJsonObject("reasoning");
                String current = string(reasoning, "effort", "");
                if ("max".equals(current)) {
                    reasoning.addProperty("effort", "xhigh");
                    yield copy;
                }
                if ("xhigh".equals(current)) {
                    reasoning.addProperty("effort", "high");
                    yield copy;
                }
                if (reasoning.has("summary")) {
                    reasoning.remove("summary");
                    yield copy;
                }
                copy.remove("reasoning");
                yield copy;
            }
            case ANTHROPIC_MESSAGES -> {
                if (copy.has("output_config")) {
                    copy.remove("output_config");
                    JsonObject thinking = copy.has("thinking") && copy.get("thinking").isJsonObject()
                            ? copy.getAsJsonObject("thinking") : null;
                    if (thinking != null && "enabled".equals(string(thinking, "type", ""))
                            && !thinking.has("budget_tokens")) {
                        int budget = thinkingBudgetForEffort(normalizeEffort(config.effort()));
                        thinking.addProperty("budget_tokens", budget);
                        copy.addProperty("max_tokens", Math.max(8192, budget + 8192));
                    }
                    yield copy;
                }
                if (copy.has("thinking")) {
                    copy.remove("thinking");
                    copy.addProperty("max_tokens", 8192);
                    yield copy;
                }
                yield null;
            }
            case GEMINI -> {
                if (!copy.has("generationConfig") || !copy.get("generationConfig").isJsonObject()) yield null;
                JsonObject gen = copy.getAsJsonObject("generationConfig");
                if (!gen.has("thinkingConfig") || !gen.get("thinkingConfig").isJsonObject()) yield null;
                JsonObject tc = gen.getAsJsonObject("thinkingConfig");
                if (tc.has("thinkingLevel")) {
                    tc.remove("thinkingLevel");
                    tc.addProperty("thinkingBudget", thinkingBudgetForEffort(normalizeEffort(config.effort())));
                    yield copy;
                }
                gen.remove("thinkingConfig");
                if (gen.entrySet().isEmpty()) copy.remove("generationConfig");
                yield copy;
            }
        };
    }

    /** Strips JSON Schema keys Gemini's functionDeclarations rejects (e.g. additionalProperties). */
    private static JsonElement sanitizeGeminiSchema(JsonElement element) {
        if (element == null || element.isJsonNull()) return new JsonObject();
        if (element.isJsonArray()) {
            JsonArray out = new JsonArray();
            for (JsonElement item : element.getAsJsonArray()) out.add(sanitizeGeminiSchema(item));
            return out;
        }
        if (!element.isJsonObject()) return element.deepCopy();
        JsonObject out = new JsonObject();
        for (var entry : element.getAsJsonObject().entrySet()) {
            if ("additionalProperties".equals(entry.getKey())) continue;
            out.add(entry.getKey(), sanitizeGeminiSchema(entry.getValue()));
        }
        return out;
    }

    private static Completion parseOpenAiChat(JsonObject root) {
        JsonArray choices = array(root, "choices");
        if (choices.isEmpty() || !choices.get(0).isJsonObject()) return new Completion("", "", List.of());
        JsonObject message = object(choices.get(0).getAsJsonObject(), "message");
        String text = string(message, "content", "");
        String reasoning = string(message, "reasoning_content", string(message, "reasoning", ""));
        List<CodexApiToolCall> calls = new ArrayList<>();
        JsonArray toolCalls = array(message, "tool_calls");
        for (int i = 0; i < toolCalls.size(); i++) {
            if (!toolCalls.get(i).isJsonObject()) continue;
            JsonObject tool = toolCalls.get(i).getAsJsonObject();
            JsonObject function = object(tool, "function");
            calls.add(new CodexApiToolCall(string(tool, "id", "call_" + i), string(function, "name", ""),
                    string(function, "arguments", "{}")));
        }
        return new Completion(text, reasoning, calls);
    }

    private static Completion parseOpenAiResponses(JsonObject root) {
        StringBuilder text = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        List<CodexApiToolCall> calls = new ArrayList<>();
        JsonArray output = array(root, "output");
        for (JsonElement element : output) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            String type = string(item, "type", "");
            if ("message".equals(type)) {
                for (JsonElement contentElement : array(item, "content")) {
                    if (!contentElement.isJsonObject()) continue;
                    JsonObject content = contentElement.getAsJsonObject();
                    if ("output_text".equals(string(content, "type", ""))) {
                        text.append(string(content, "text", ""));
                    }
                }
            } else if ("reasoning".equals(type)) {
                for (JsonElement summaryElement : array(item, "summary")) {
                    if (!summaryElement.isJsonObject()) continue;
                    JsonObject summary = summaryElement.getAsJsonObject();
                    String part = string(summary, "text", "");
                    if (!part.isEmpty()) {
                        if (!reasoning.isEmpty()) reasoning.append('\n');
                        reasoning.append(part);
                    }
                }
            } else if ("function_call".equals(type)) {
                calls.add(new CodexApiToolCall(string(item, "call_id", string(item, "id", "call")),
                        string(item, "name", ""), string(item, "arguments", "{}")));
            }
        }
        return new Completion(text.toString(), reasoning.toString(), calls);
    }

    private static Completion parseAnthropic(JsonObject root) {
        StringBuilder text = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        List<CodexApiToolCall> calls = new ArrayList<>();
        JsonArray content = array(root, "content");
        for (int i = 0; i < content.size(); i++) {
            if (!content.get(i).isJsonObject()) continue;
            JsonObject block = content.get(i).getAsJsonObject();
            String type = string(block, "type", "");
            if ("text".equals(type)) {
                text.append(string(block, "text", ""));
            } else if ("thinking".equals(type)) {
                String part = string(block, "thinking", "");
                if (!part.isEmpty()) {
                    if (!reasoning.isEmpty()) reasoning.append('\n');
                    reasoning.append(part);
                }
            } else if ("tool_use".equals(type)) {
                JsonElement input = block.has("input") ? block.get("input") : new JsonObject();
                calls.add(new CodexApiToolCall(string(block, "id", "call_" + i), string(block, "name", ""),
                        input.toString()));
            }
        }
        return new Completion(text.toString(), reasoning.toString(), calls);
    }

    private static Completion parseGemini(JsonObject root) {
        JsonArray candidates = array(root, "candidates");
        if (candidates.isEmpty() || !candidates.get(0).isJsonObject()) return new Completion("", "", List.of());
        JsonObject content = object(candidates.get(0).getAsJsonObject(), "content");
        StringBuilder text = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        List<CodexApiToolCall> calls = new ArrayList<>();
        JsonArray parts = array(content, "parts");
        for (int i = 0; i < parts.size(); i++) {
            if (!parts.get(i).isJsonObject()) continue;
            JsonObject part = parts.get(i).getAsJsonObject();
            boolean thought = part.has("thought") && part.get("thought").isJsonPrimitive()
                    && part.get("thought").getAsBoolean();
            if (part.has("text") && part.get("text").isJsonPrimitive()) {
                if (thought) reasoning.append(part.get("text").getAsString());
                else text.append(part.get("text").getAsString());
            }
            if (part.has("functionCall") && part.get("functionCall").isJsonObject()) {
                JsonObject call = part.getAsJsonObject("functionCall");
                JsonElement args = call.has("args") ? call.get("args") : new JsonObject();
                calls.add(new CodexApiToolCall("gemini_" + i, string(call, "name", ""), args.toString()));
            }
        }
        return new Completion(text.toString(), reasoning.toString(), calls);
    }

    private static List<CodexApiModel> parseOpenAiModels(JsonObject root) {
        List<CodexApiModel> models = new ArrayList<>();
        for (JsonElement element : array(root, "data")) {
            if (!element.isJsonObject()) continue;
            JsonObject model = element.getAsJsonObject();
            String id = string(model, "id", "");
            if (id.isBlank()) continue;
            int context = integer(model, "context_length", integer(model, "context_window",
                    integer(model, "max_input_tokens", 0)));
            models.add(new CodexApiModel(id, string(model, "display_name", string(model, "name", id)), context));
        }
        models.sort(Comparator.comparing(CodexApiModel::id));
        return models;
    }

    private static List<CodexApiModel> parseAnthropicModels(JsonObject root) {
        List<CodexApiModel> models = new ArrayList<>();
        for (JsonElement element : array(root, "data")) {
            if (!element.isJsonObject()) continue;
            JsonObject model = element.getAsJsonObject();
            String id = string(model, "id", "");
            if (id.isBlank()) continue;
            models.add(new CodexApiModel(id, string(model, "display_name", id),
                    integer(model, "context_window", integer(model, "max_input_tokens", 0))));
        }
        return models;
    }

    private static List<CodexApiModel> parseGeminiModels(JsonObject root) {
        List<CodexApiModel> models = new ArrayList<>();
        for (JsonElement element : array(root, "models")) {
            if (!element.isJsonObject()) continue;
            JsonObject model = element.getAsJsonObject();
            String id = string(model, "name", "");
            if (id.startsWith("models/")) id = id.substring("models/".length());
            if (id.isBlank()) continue;
            models.add(new CodexApiModel(id, string(model, "displayName", id), integer(model, "inputTokenLimit", 0)));
        }
        return models;
    }

    private static JsonObject get(HttpClient httpClient, CodexApiProviderConfig config, URI endpoint) throws IOException {
        HttpRequest.Builder builder = request(config, endpoint);
        return send(httpClient, builder.GET().build());
    }

    private static JsonObject post(HttpClient httpClient, CodexApiProviderConfig config,
                                   URI endpoint, JsonObject body) throws IOException {
        HttpRequest.Builder builder = request(config, endpoint);
        builder.header("Content-Type", "application/json");
        builder.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        return send(httpClient, builder.build());
    }

    private static HttpRequest.Builder request(CodexApiProviderConfig config, URI endpoint) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(600))
                .header("Accept", "application/json");
        switch (config.protocol()) {
            case OPENAI_CHAT, OPENAI_RESPONSES -> builder.header("Authorization", "Bearer " + config.apiKey());
            case ANTHROPIC_MESSAGES -> builder
                    .header("x-api-key", config.apiKey())
                    .header("anthropic-version", "2023-06-01");
            case GEMINI -> builder.header("x-goog-api-key", config.apiKey());
        }
        return builder;
    }

    private static JsonObject send(HttpClient httpClient, HttpRequest request) throws IOException {
        try {
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String hint = response.statusCode() == 404
                        ? "（" + request.uri().getPath() + " 不存在：协议和 Base URL 不匹配？例如 /anthropic 结尾的地址要选 Anthropic 协议）"
                        : "";
                throw new IOException("HTTP " + response.statusCode() + ": "
                        + errorMessage(response.body()) + hint);
            }
            try {
                JsonElement parsed = JsonParser.parseString(response.body());
                if (parsed.isJsonObject()) return parsed.getAsJsonObject();
            } catch (Exception ignored) {
            }
            throw new IOException("API 返回的不是 JSON 对象: " + truncate(response.body(), 300));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求被中断", e);
        }
    }

    private static String errorMessage(String body) {
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            if (json.has("error")) {
                JsonElement error = json.get("error");
                if (error.isJsonObject()) return string(error.getAsJsonObject(), "message", truncate(body, 300));
                if (error.isJsonPrimitive()) return error.getAsString();
            }
            return string(json, "message", truncate(body, 300));
        } catch (Exception e) {
            return truncate(body, 300);
        }
    }

    private static URI endpoint(String baseUrl, String suffix) throws IOException {
        String base = stripSlash(baseUrl);
        if (base.endsWith(suffix)) return uri(base);
        if (base.endsWith("/v1")) return uri(base + suffix);
        return uri(base + "/v1" + suffix);
    }

    private static URI anthropicEndpoint(String baseUrl, String suffix) throws IOException {
        String base = stripSlash(baseUrl);
        if (base.endsWith(suffix)) return uri(base);
        if (base.endsWith("/v1")) return uri(base + suffix);
        return uri(base + "/v1" + suffix);
    }

    private static URI geminiModelsEndpoint(String baseUrl) throws IOException {
        return uri(geminiBase(baseUrl) + "/models");
    }

    private static URI geminiGenerateEndpoint(String baseUrl, String model) throws IOException {
        String name = model.startsWith("models/") ? model.substring("models/".length()) : model;
        return uri(geminiBase(baseUrl) + "/models/" + URLEncoder.encode(name, StandardCharsets.UTF_8)
                + ":generateContent");
    }

    private static String geminiBase(String baseUrl) throws IOException {
        String base = stripSlash(baseUrl);
        if (base.endsWith("/models")) base = base.substring(0, base.length() - "/models".length());
        if (base.endsWith(":generateContent")) {
            throw new IOException("Gemini Base URL 应填写到 /v1beta，不要包含 :generateContent");
        }
        return base;
    }

    private static String stripSlash(String value) {
        String result = value == null ? "" : value.strip();
        while (result.endsWith("/")) result = result.substring(0, result.length() - 1);
        return result;
    }

    private static URI uri(String value) throws IOException {
        try {
            return URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IOException("无效的 API URL: " + value, e);
        }
    }

    private static JsonObject parseObject(String json) {
        try {
            JsonElement element = JsonParser.parseString(json);
            return element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    private static JsonArray array(JsonObject json, String key) {
        return json != null && json.has(key) && json.get(key).isJsonArray()
                ? json.getAsJsonArray(key) : new JsonArray();
    }

    private static JsonObject object(JsonObject json, String key) {
        return json != null && json.has(key) && json.get(key).isJsonObject()
                ? json.getAsJsonObject(key) : new JsonObject();
    }

    private static String string(JsonObject json, String key, String fallback) {
        return json != null && json.has(key) && json.get(key).isJsonPrimitive()
                ? json.get(key).getAsString() : fallback;
    }

    private static int integer(JsonObject json, String key, int fallback) {
        try {
            return json != null && json.has(key) && json.get(key).isJsonPrimitive()
                    ? json.get(key).getAsInt() : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static String truncate(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }
}
