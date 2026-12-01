package cn.omix.util.llm;

import com.google.gson.*;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/**
 * Native Java HTTP LLM client supporting OpenAI Chat Completions, OpenAI Responses,
 * Anthropic Messages (including DeepSeek Messages), and Google Gemini without Node.js.
 *
 * <p>Redirects are disabled so credentials can never leak across origins, cancellations propagate
 * directly to the underlying {@link HttpClient#sendAsync} exchange, and error messages omit secrets.
 */
public final class NativeLlmClient {
    private static final int MAX_HTTP_BODY_CHARS = 2_000_000;
    private static final Duration MODEL_DISCOVERY_TIMEOUT = Duration.ofSeconds(10);
    private static final String ANTHROPIC_VERSION = "2023-06-01";

    private final HttpClient http;

    public NativeLlmClient() {
        this(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build());
    }

    public NativeLlmClient(HttpClient http) {
        this.http = Objects.requireNonNull(http, "http");
    }

    public CompletableFuture<String> complete(LlmProviderConfig provider, String apiKey, LlmRequest request) {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(request, "request");
        HttpRequest httpRequest;
        try {
            httpRequest = buildCompletionRequest(provider, apiKey, request);
        } catch (LlmException failure) {
            return CompletableFuture.failedFuture(failure);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(new LlmException(LlmException.Code.INVALID_REQUEST, "Failed to build LLM request"));
        }

        return mapCancellable(
                http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)),
                response -> parseCompletionResponse(provider.protocol(), response, request.maxOutputChars())
        );
    }

    public CompletableFuture<List<String>> discoverModels(LlmProviderConfig provider, String apiKey) {
        Objects.requireNonNull(provider, "provider");
        HttpRequest httpRequest;
        try {
            httpRequest = buildModelDiscoveryRequest(provider, apiKey);
        } catch (LlmException failure) {
            return CompletableFuture.failedFuture(failure);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(new LlmException(LlmException.Code.INVALID_REQUEST, "Failed to build model list request"));
        }

        return mapCancellable(
                http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)),
                response -> parseModelDiscoveryResponse(provider.protocol(), response)
        );
    }

    private HttpRequest buildCompletionRequest(LlmProviderConfig provider, String apiKey, LlmRequest request) {
        URI uri = switch (provider.protocol()) {
            case OPENAI_COMPLETIONS -> resolvePath(provider.baseUrl(), "/chat/completions", "/chat/completions");
            case OPENAI_RESPONSES -> resolvePath(provider.baseUrl(), "/responses", "/responses");
            case ANTHROPIC_MESSAGES -> resolveAnthropicPath(provider.baseUrl(), "/messages");
            case GOOGLE_GENERATIVE_AI -> resolveGeminiGenerateUri(provider.baseUrl(), request.modelId());
        };
        JsonObject payload = switch (provider.protocol()) {
            case OPENAI_COMPLETIONS -> buildOpenAiCompletionsBody(provider, request);
            case OPENAI_RESPONSES -> buildOpenAiResponsesBody(request);
            case ANTHROPIC_MESSAGES -> buildAnthropicMessagesBody(provider, request);
            case GOOGLE_GENERATIVE_AI -> buildGeminiBody(request);
        };

        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(request.timeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8));
        applyAuthAndHeaders(builder, provider, apiKey);
        return builder.build();
    }

    private HttpRequest buildModelDiscoveryRequest(LlmProviderConfig provider, String apiKey) {
        URI uri = switch (provider.protocol()) {
            case OPENAI_COMPLETIONS, OPENAI_RESPONSES -> resolvePath(provider.baseUrl(), "/models", "/models");
            case ANTHROPIC_MESSAGES -> resolveAnthropicPath(provider.baseUrl(), "/models");
            case GOOGLE_GENERATIVE_AI -> resolvePath(provider.baseUrl(), "/models", "/models");
        };
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(MODEL_DISCOVERY_TIMEOUT)
                .header("Accept", "application/json")
                .GET();
        applyAuthAndHeaders(builder, provider, apiKey);
        return builder.build();
    }

    private static void applyAuthAndHeaders(HttpRequest.Builder builder, LlmProviderConfig provider, String apiKey) {
        for (Map.Entry<String, String> entry : provider.headers().entrySet()) {
            String key = entry.getKey();
            if (key.equalsIgnoreCase("authorization") || key.equalsIgnoreCase("x-api-key")
                    || key.equalsIgnoreCase("x-goog-api-key") || key.equalsIgnoreCase("content-type")) {
                continue;
            }
            builder.header(key, entry.getValue());
        }
        switch (provider.protocol()) {
            case OPENAI_COMPLETIONS, OPENAI_RESPONSES -> {
                if (apiKey != null && !apiKey.isBlank()) {
                    builder.header("Authorization", "Bearer " + apiKey);
                }
            }
            case ANTHROPIC_MESSAGES -> {
                builder.header("anthropic-version", ANTHROPIC_VERSION);
                if (apiKey != null && !apiKey.isBlank()) {
                    builder.header("x-api-key", apiKey);
                }
            }
            case GOOGLE_GENERATIVE_AI -> {
                if (apiKey != null && !apiKey.isBlank()) {
                    builder.header("x-goog-api-key", apiKey);
                }
            }
        }
    }

    private static JsonObject buildOpenAiCompletionsBody(LlmProviderConfig provider, LlmRequest request) {
        JsonObject body = new JsonObject();
        body.addProperty("model", request.modelId());
        JsonArray messages = new JsonArray();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            JsonObject system = new JsonObject();
            system.addProperty("role", "system");
            system.addProperty("content", request.systemPrompt());
            messages.add(system);
        }
        JsonObject user = new JsonObject();
        user.addProperty("role", "user");
        user.addProperty("content", request.userPrompt());
        messages.add(user);
        body.add("messages", messages);
        body.addProperty("max_tokens", request.maxTokens());
        body.addProperty("stream", false);
        if (provider.deepseekOfficial() && request.disableThinking()) {
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "disabled");
            body.add("thinking", thinking);
        }
        return body;
    }

    private static JsonObject buildOpenAiResponsesBody(LlmRequest request) {
        JsonObject body = new JsonObject();
        body.addProperty("model", request.modelId());
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            body.addProperty("instructions", request.systemPrompt());
        }
        body.addProperty("input", request.userPrompt());
        body.addProperty("max_output_tokens", request.maxTokens());
        body.addProperty("stream", false);
        return body;
    }

    private static JsonObject buildAnthropicMessagesBody(LlmProviderConfig provider, LlmRequest request) {
        JsonObject body = new JsonObject();
        body.addProperty("model", request.modelId());
        body.addProperty("max_tokens", request.maxTokens());
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            body.addProperty("system", request.systemPrompt());
        }
        JsonArray messages = new JsonArray();
        JsonObject user = new JsonObject();
        user.addProperty("role", "user");
        user.addProperty("content", request.userPrompt());
        messages.add(user);
        body.add("messages", messages);
        body.addProperty("stream", false);
        if (provider.deepseekOfficial() && request.disableThinking()) {
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "disabled");
            body.add("thinking", thinking);
        }
        return body;
    }

    private static JsonObject buildGeminiBody(LlmRequest request) {
        JsonObject body = new JsonObject();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            JsonObject systemPart = new JsonObject();
            systemPart.addProperty("text", request.systemPrompt());
            JsonArray systemParts = new JsonArray();
            systemParts.add(systemPart);
            JsonObject systemInstruction = new JsonObject();
            systemInstruction.add("parts", systemParts);
            body.add("systemInstruction", systemInstruction);
        }
        JsonObject userPart = new JsonObject();
        userPart.addProperty("text", request.userPrompt());
        JsonArray userParts = new JsonArray();
        userParts.add(userPart);
        JsonObject content = new JsonObject();
        content.addProperty("role", "user");
        content.add("parts", userParts);
        JsonArray contents = new JsonArray();
        contents.add(content);
        body.add("contents", contents);

        JsonObject generationConfig = new JsonObject();
        generationConfig.addProperty("maxOutputTokens", request.maxTokens());
        body.add("generationConfig", generationConfig);
        return body;
    }

    private static String parseCompletionResponse(LlmProtocol protocol, HttpResponse<String> response, int maxOutputChars) {
        JsonObject root = requireJsonSuccess(response);
        String text = switch (protocol) {
            case OPENAI_COMPLETIONS -> extractOpenAiCompletionsText(root);
            case OPENAI_RESPONSES -> extractOpenAiResponsesText(root);
            case ANTHROPIC_MESSAGES -> extractAnthropicMessagesText(root);
            case GOOGLE_GENERATIVE_AI -> extractGeminiText(root);
        };
        if (text == null || text.isEmpty() || text.length() > maxOutputChars) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Empty or oversized model output");
        }
        return text;
    }

    private static String extractOpenAiCompletionsText(JsonObject root) {
        JsonArray choices = arrayField(root, "choices");
        if (choices == null || choices.isEmpty() || !choices.get(0).isJsonObject()) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Missing choices in completion response");
        }
        JsonObject choice = choices.get(0).getAsJsonObject();
        String finishReason = stringField(choice, "finish_reason");
        if (finishReason != null && !"stop".equalsIgnoreCase(finishReason)) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Incomplete finish_reason: " + finishReason);
        }
        JsonObject message = objectField(choice, "message");
        if (message == null) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Missing message in completion choice");
        }
        JsonArray toolCalls = arrayField(message, "tool_calls");
        if (toolCalls != null && !toolCalls.isEmpty()) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Unexpected tool call in text completion");
        }
        JsonElement content = message.get("content");
        if (content == null || content.isJsonNull()) return "";
        if (content.isJsonPrimitive()) return content.getAsString();
        if (content.isJsonArray()) {
            StringBuilder out = new StringBuilder();
            for (JsonElement part : content.getAsJsonArray()) {
                if (!part.isJsonObject()) continue;
                JsonObject obj = part.getAsJsonObject();
                String type = stringField(obj, "type");
                if (type == null || "text".equals(type) || "output_text".equals(type)) {
                    String piece = stringField(obj, "text");
                    if (piece != null) out.append(piece);
                }
            }
            return out.toString();
        }
        throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Unsupported message content format");
    }

    private static String extractOpenAiResponsesText(JsonObject root) {
        String status = stringField(root, "status");
        if (status != null && !"completed".equalsIgnoreCase(status)) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Incomplete response status: " + status);
        }
        String direct = stringField(root, "output_text");
        if (direct != null && !direct.isEmpty()) {
            return direct;
        }
        JsonArray output = arrayField(root, "output");
        if (output == null || output.isEmpty()) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Missing output in Responses API payload");
        }
        StringBuilder out = new StringBuilder();
        for (JsonElement item : output) {
            if (!item.isJsonObject()) continue;
            JsonObject obj = item.getAsJsonObject();
            String type = stringField(obj, "type");
            if ("function_call".equals(type)) {
                throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Unexpected tool call in Responses output");
            }
            JsonArray content = arrayField(obj, "content");
            if (content == null) continue;
            for (JsonElement part : content) {
                if (!part.isJsonObject()) continue;
                JsonObject partObj = part.getAsJsonObject();
                String partType = stringField(partObj, "type");
                if ("output_text".equals(partType) || "text".equals(partType)) {
                    String piece = stringField(partObj, "text");
                    if (piece != null) out.append(piece);
                }
            }
        }
        return out.toString();
    }

    private static String extractAnthropicMessagesText(JsonObject root) {
        String stopReason = stringField(root, "stop_reason");
        if (stopReason != null && !"end_turn".equals(stopReason) && !"stop_sequence".equals(stopReason)) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Incomplete stop_reason: " + stopReason);
        }
        JsonArray content = arrayField(root, "content");
        if (content == null || content.isEmpty()) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Missing content blocks in Messages response");
        }
        StringBuilder out = new StringBuilder();
        for (JsonElement block : content) {
            if (!block.isJsonObject()) continue;
            JsonObject obj = block.getAsJsonObject();
            String type = stringField(obj, "type");
            if ("tool_use".equals(type)) {
                throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Unexpected tool_use block in text completion");
            }
            if ("text".equals(type)) {
                String piece = stringField(obj, "text");
                if (piece != null) out.append(piece);
            }
        }
        return out.toString();
    }

    private static String extractGeminiText(JsonObject root) {
        JsonArray candidates = arrayField(root, "candidates");
        if (candidates == null || candidates.isEmpty() || !candidates.get(0).isJsonObject()) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Missing candidates in Gemini response");
        }
        JsonObject candidate = candidates.get(0).getAsJsonObject();
        String finishReason = stringField(candidate, "finishReason");
        if (finishReason != null && !"STOP".equalsIgnoreCase(finishReason)) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Incomplete Gemini finishReason: " + finishReason);
        }
        JsonObject content = objectField(candidate, "content");
        JsonArray parts = content == null ? null : arrayField(content, "parts");
        if (parts == null || parts.isEmpty()) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Missing parts in Gemini response");
        }
        StringBuilder out = new StringBuilder();
        for (JsonElement part : parts) {
            if (!part.isJsonObject()) continue;
            JsonObject obj = part.getAsJsonObject();
            if (obj.has("functionCall") && !obj.get("functionCall").isJsonNull()) {
                throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Unexpected functionCall in Gemini response");
            }
            if (obj.has("thought") && obj.get("thought").isJsonPrimitive() && obj.get("thought").getAsBoolean()) {
                continue;
            }
            String piece = stringField(obj, "text");
            if (piece != null) out.append(piece);
        }
        return out.toString();
    }

    private static List<String> parseModelDiscoveryResponse(LlmProtocol protocol, HttpResponse<String> response) {
        JsonObject root = requireJsonSuccess(response);
        LinkedHashSet<String> models = new LinkedHashSet<>();
        if (protocol == LlmProtocol.GOOGLE_GENERATIVE_AI) {
            JsonArray arr = arrayField(root, "models");
            if (arr != null) {
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) continue;
                    String name = stringField(el.getAsJsonObject(), "name");
                    if (name == null || name.isBlank()) continue;
                    models.add(name.startsWith("models/") ? name.substring("models/".length()) : name);
                }
            }
            return List.copyOf(models);
        }

        JsonArray data = arrayField(root, "data");
        if (data != null) {
            for (JsonElement el : data) {
                if (!el.isJsonObject()) continue;
                String id = stringField(el.getAsJsonObject(), "id");
                if (id != null && !id.isBlank()) models.add(id);
            }
        }
        JsonObject map = objectField(root, "models");
        if (map != null) {
            for (String key : map.keySet()) {
                if (key != null && !key.isBlank()) models.add(key);
            }
        }
        return List.copyOf(models);
    }

    private static JsonObject requireJsonSuccess(HttpResponse<String> response) {
        int status = response.statusCode();
        if (status == 401 || status == 403) {
            throw new LlmException(LlmException.Code.AUTH, "Provider authentication failed (HTTP " + status + ")");
        }
        if (status == 429) {
            throw new LlmException(LlmException.Code.RATE_LIMIT, "Provider rate limit exceeded (HTTP 429)");
        }
        if (status >= 300 && status < 400) {
            throw new LlmException(LlmException.Code.PROVIDER_FAILED, "Provider redirect rejected (HTTP " + status + ")");
        }
        if (status != 200) {
            throw new LlmException(LlmException.Code.PROVIDER_FAILED, "Provider HTTP " + status);
        }
        String body = response.body();
        if (body == null || body.isBlank() || body.length() > MAX_HTTP_BODY_CHARS) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Empty or oversized provider response");
        }
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (!parsed.isJsonObject()) {
                throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Provider response is not a JSON object");
            }
            return parsed.getAsJsonObject();
        } catch (JsonParseException error) {
            throw new LlmException(LlmException.Code.INVALID_RESPONSE, "Invalid JSON from provider", error);
        }
    }

    private static URI resolvePath(String baseUrl, String suffix, String alreadyEndsWith) {
        String root = stripTrailingSlashes(baseUrl);
        if (root.endsWith(alreadyEndsWith)) return URI.create(root);
        return URI.create(root + suffix);
    }

    private static URI resolveAnthropicPath(String baseUrl, String resource) {
        String root = stripTrailingSlashes(baseUrl);
        if (root.endsWith("/v1" + resource)) return URI.create(root);
        if (root.endsWith("/v1")) return URI.create(root + resource);
        return URI.create(root + "/v1" + resource);
    }

    private static URI resolveGeminiGenerateUri(String baseUrl, String modelId) {
        String root = stripTrailingSlashes(baseUrl);
        String cleanModel = modelId.startsWith("models/") ? modelId.substring("models/".length()) : modelId;
        String encoded = URLEncoder.encode(cleanModel, StandardCharsets.UTF_8).replace("+", "%20");
        return URI.create(root + "/models/" + encoded + ":generateContent");
    }

    private static String stripTrailingSlashes(String value) {
        String result = value.trim();
        while (result.endsWith("/")) result = result.substring(0, result.length() - 1);
        return result;
    }

    private static String stringField(JsonObject obj, String key) {
        if (!obj.has(key)) return null;
        JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
    }

    private static JsonArray arrayField(JsonObject obj, String key) {
        if (!obj.has(key)) return null;
        JsonElement el = obj.get(key);
        return el != null && el.isJsonArray() ? el.getAsJsonArray() : null;
    }

    private static JsonObject objectField(JsonObject obj, String key) {
        if (!obj.has(key)) return null;
        JsonElement el = obj.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    /** Propagate cancellation to the underlying HTTP future and normalize transport errors. */
    private static <T, R> CompletableFuture<R> mapCancellable(CompletableFuture<T> source, Function<T, R> convert) {
        CompletableFuture<R> result = new CompletableFuture<>();
        source.whenComplete((value, error) -> {
            if (error != null) {
                result.completeExceptionally(classifyFailure(error));
            } else {
                try {
                    result.complete(convert.apply(value));
                } catch (Throwable failure) {
                    result.completeExceptionally(classifyFailure(failure));
                }
            }
        });
        result.whenComplete((value, error) -> {
            if (result.isCancelled()) source.cancel(true);
        });
        return result;
    }

    private static Throwable classifyFailure(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && (current instanceof CompletionException || current instanceof ExecutionException)) {
            current = current.getCause();
        }
        if (current instanceof LlmException || current instanceof CancellationException) {
            return current;
        }
        if (current instanceof HttpTimeoutException) {
            return new LlmException(LlmException.Code.TIMEOUT, "LLM request timed out", current);
        }
        return new LlmException(LlmException.Code.PROVIDER_FAILED, "LLM transport failure", current);
    }
}
