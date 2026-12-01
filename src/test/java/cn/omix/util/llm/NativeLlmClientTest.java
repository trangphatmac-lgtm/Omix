package cn.omix.util.llm;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class NativeLlmClientTest {

    @Test
    void speaksOpenAiChatCompletionsAndDisablesThinkingForDeepSeekOfficial() throws Exception {
        var auth = new AtomicReference<String>();
        var body = new AtomicReference<JsonObject>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject());
            byte[] reply = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"ok-openai\"}}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.createContext("/models", exchange -> {
            byte[] reply = "{\"data\":[{\"id\":\"m1\"},{\"id\":\"m2\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            var provider = new LlmProviderConfig("deepseek-official", "DeepSeek", LlmProtocol.OPENAI_COMPLETIONS,
                    baseUrl, "DEEPSEEK_API_KEY", List.of("deepseek-flash"), Map.of(), true, true);
            var client = new NativeLlmClient();
            var request = new LlmRequest("deepseek-official", "deepseek-flash", "sys", "usr", 256, Duration.ofSeconds(5), true, 4096);

            assertEquals("ok-openai", client.complete(provider, "sk-secret", request).get(5, TimeUnit.SECONDS));
            assertEquals("Bearer sk-secret", auth.get());
            assertEquals("disabled", body.get().getAsJsonObject("thinking").get("type").getAsString());
            assertEquals(List.of("m1", "m2"), client.discoverModels(provider, "sk-secret").get(5, TimeUnit.SECONDS));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void speaksOpenAiResponsesApi() throws Exception {
        var body = new AtomicReference<JsonObject>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/responses", exchange -> {
            body.set(JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject());
            byte[] reply = "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok-responses\"}]}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            var provider = new LlmProviderConfig("openai", "OpenAI", LlmProtocol.OPENAI_RESPONSES,
                    baseUrl, "OPENAI_API_KEY", List.of("gpt-4.1-mini"), Map.of(), false, true);
            var client = new NativeLlmClient();
            var request = new LlmRequest("openai", "gpt-4.1-mini", "sys-prompt", "hello", 256, Duration.ofSeconds(5), true, 4096);

            assertEquals("ok-responses", client.complete(provider, "sk-oa", request).get(5, TimeUnit.SECONDS));
            assertEquals("sys-prompt", body.get().get("instructions").getAsString());
            assertEquals("hello", body.get().get("input").getAsString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void speaksAnthropicMessagesAndSkipsThinkingBlocks() throws Exception {
        var apiKeyHeader = new AtomicReference<String>();
        var versionHeader = new AtomicReference<String>();
        var body = new AtomicReference<JsonObject>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/anthropic/v1/messages", exchange -> {
            apiKeyHeader.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            versionHeader.set(exchange.getRequestHeaders().getFirst("anthropic-version"));
            body.set(JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject());
            byte[] reply = "{\"stop_reason\":\"end_turn\",\"content\":[{\"type\":\"thinking\",\"thinking\":\"hidden\"},{\"type\":\"text\",\"text\":\"ok-anthropic\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/anthropic";
            var provider = new LlmProviderConfig("deepseek-official", "DeepSeek", LlmProtocol.ANTHROPIC_MESSAGES,
                    baseUrl, "DEEPSEEK_API_KEY", List.of("deepseek-flash"), Map.of(), true, true);
            var client = new NativeLlmClient();
            var request = new LlmRequest("deepseek-official", "deepseek-flash", "sys", "usr", 256, Duration.ofSeconds(5), true, 4096);

            assertEquals("ok-anthropic", client.complete(provider, "sk-ds-msg", request).get(5, TimeUnit.SECONDS));
            assertEquals("sk-ds-msg", apiKeyHeader.get());
            assertEquals("2023-06-01", versionHeader.get());
            assertEquals("disabled", body.get().getAsJsonObject("thinking").get("type").getAsString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void speaksGoogleGeminiAndSkipsThoughtParts() throws Exception {
        var keyHeader = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/models/gemini-2.5-flash:generateContent", exchange -> {
            keyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            exchange.getRequestBody().readAllBytes();
            byte[] reply = "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"think\",\"thought\":true},{\"text\":\"ok-gemini\"}]}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.createContext("/v1beta/models", exchange -> {
            byte[] reply = "{\"models\":[{\"name\":\"models/gemini-2.5-flash\"},{\"name\":\"models/gemini-2.5-pro\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta";
            var provider = new LlmProviderConfig("google", "Google", LlmProtocol.GOOGLE_GENERATIVE_AI,
                    baseUrl, "GOOGLE_API_KEY", List.of("gemini-2.5-flash"), Map.of(), false, true);
            var client = new NativeLlmClient();
            var request = new LlmRequest("google", "gemini-2.5-flash", "sys", "usr", 256, Duration.ofSeconds(5), true, 4096);

            assertEquals("ok-gemini", client.complete(provider, "g-key-123", request).get(5, TimeUnit.SECONDS));
            assertEquals("g-key-123", keyHeader.get());
            assertEquals(List.of("gemini-2.5-flash", "gemini-2.5-pro"),
                    client.discoverModels(provider, "g-key-123").get(5, TimeUnit.SECONDS));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void classifiesAuthRateLimitAndRejectsRedirectsWithoutLeakingSecret() throws Exception {
        var status = new java.util.concurrent.atomic.AtomicInteger(401);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            int code = status.get();
            if (code == 302) exchange.getResponseHeaders().add("Location", "http://127.0.0.1:9/leak");
            byte[] reply = "{\"error\":\"denied\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            var provider = new LlmProviderConfig("gw", "GW", LlmProtocol.OPENAI_COMPLETIONS,
                    baseUrl, "GW_API_KEY", List.of("m1"), Map.of(), false, false);
            var client = new NativeLlmClient();
            var request = new LlmRequest("gw", "m1", "sys", "usr", 256, Duration.ofSeconds(5), true, 4096);

            var authErr = assertThrows(ExecutionException.class,
                    () -> client.complete(provider, "sk-super-secret", request).get(5, TimeUnit.SECONDS));
            assertEquals(LlmException.Code.AUTH, ((LlmException) authErr.getCause()).code());
            assertFalse(authErr.getCause().getMessage().contains("sk-super-secret"));

            status.set(429);
            var rateErr = assertThrows(ExecutionException.class,
                    () -> client.complete(provider, "sk-super-secret", request).get(5, TimeUnit.SECONDS));
            assertEquals(LlmException.Code.RATE_LIMIT, ((LlmException) rateErr.getCause()).code());

            status.set(302);
            var redirectErr = assertThrows(ExecutionException.class,
                    () -> client.complete(provider, "sk-super-secret", request).get(5, TimeUnit.SECONDS));
            assertEquals(LlmException.Code.PROVIDER_FAILED, ((LlmException) redirectErr.getCause()).code());
        } finally {
            server.stop(0);
        }
    }
}
