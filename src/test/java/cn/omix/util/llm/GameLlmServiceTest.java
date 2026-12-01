package cn.omix.util.llm;

import cn.omix.util.translation.TranslationQueue;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GameLlmServiceTest {

    @Test
    void translatesBatchesAndValidatesMarkersDirectlyInJava(@TempDir Path home) throws Exception {
        var responseText = new AtomicReference<>("{\"items\":[{\"id\":\"k1\",\"text\":\"[[s0]]击杀: [[p0]][[/s0]]\"}]}");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            JsonObject msg = new JsonObject();
            msg.addProperty("content", responseText.get());
            JsonObject choice = new JsonObject();
            choice.addProperty("finish_reason", "stop");
            choice.add("message", msg);
            JsonObject root = new JsonObject();
            var arr = new com.google.gson.JsonArray();
            arr.add(choice);
            root.add("choices", arr);
            byte[] reply = root.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.start();
        try {
            var config = new LlmConfigManager(home, key -> null);
            config.addOrUpdateProvider("local-test", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                    LlmProtocol.OPENAI_COMPLETIONS, List.of("fast"));
            config.setApiKey("local-test", "sk-test");
            var service = new GameLlmService(config);

            var ctx = new TranslationQueue.Context("hypixel", "local-test", "fast", "zh-Hans", config.revision());
            var item = new TranslationQueue.Item("k1", "scoreboard", "[[s0]]Kills: [[p0]][[/s0]]");

            var translated = service.translate(ctx, List.of(item)).get(5, TimeUnit.SECONDS);
            assertEquals("[[s0]]击杀: [[p0]][[/s0]]", translated.get("k1"));

            // Accepts markdown-fenced JSON if content is still strictly valid
            responseText.set("```json\n{\"items\":[{\"id\":\"k1\",\"text\":\"[[s0]]击杀: [[p0]][[/s0]]\"}]}\n```");
            assertEquals("[[s0]]击杀: [[p0]][[/s0]]", service.translate(ctx, List.of(item)).get(5, TimeUnit.SECONDS).get("k1"));

            // Rejects missing placeholder markers
            responseText.set("{\"items\":[{\"id\":\"k1\",\"text\":\"[[s0]]击杀[[/s0]]\"}]}");
            var broken = assertThrows(ExecutionException.class,
                    () -> service.translate(ctx, List.of(item)).get(5, TimeUnit.SECONDS));
            assertEquals(LlmException.Code.INVALID_RESPONSE, ((LlmException) broken.getCause()).code());

            // Rejects control characters and formatting codes
            responseText.set("{\"items\":[{\"id\":\"k1\",\"text\":\"[[s0]]§c击杀: [[p0]][[/s0]]\"}]}");
            var formatted = assertThrows(ExecutionException.class,
                    () -> service.translate(ctx, List.of(item)).get(5, TimeUnit.SECONDS));
            assertEquals(LlmException.Code.INVALID_RESPONSE, ((LlmException) formatted.getCause()).code());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void sendsReducedAndAggressiveChatRepliesAndStripsForbiddenChars(@TempDir Path home) throws Exception {
        var capturedSystem = new AtomicReference<String>();
        var capturedUser = new AtomicReference<String>();
        var modelOutput = new AtomicReference<>("  §c手速跟上\n再说。 ");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            JsonObject req = JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            var msgs = req.getAsJsonArray("messages");
            capturedSystem.set(msgs.get(0).getAsJsonObject().get("content").getAsString());
            capturedUser.set(msgs.get(1).getAsJsonObject().get("content").getAsString());

            JsonObject msg = new JsonObject();
            msg.addProperty("content", modelOutput.get());
            JsonObject choice = new JsonObject();
            choice.addProperty("finish_reason", "stop");
            choice.add("message", msg);
            JsonObject root = new JsonObject();
            var arr = new com.google.gson.JsonArray();
            arr.add(choice);
            root.add("choices", arr);
            byte[] reply = root.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            try (var out = exchange.getResponseBody()) { out.write(reply); }
        });
        server.start();
        try {
            var config = new LlmConfigManager(home, key -> null);
            config.addOrUpdateProvider("local-test", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                    LlmProtocol.OPENAI_COMPLETIONS, List.of("fast"));
            config.setApiKey("local-test", "sk-test");
            var service = new GameLlmService(config);

            String reduced = service.chatReply("local-test", "fast", "Player_1", "g?\"你好", false)
                    .get(5, TimeUnit.SECONDS);
            assertEquals("手速跟上再说。", reduced);
            assertTrue(capturedSystem.get().contains("略带调侃"));
            JsonObject userJson = JsonParser.parseString(capturedUser.get()).getAsJsonObject();
            assertEquals("Player_1", userJson.get("sender").getAsString());
            assertEquals("g?\"你好", userJson.get("message").getAsString());

            modelOutput.set("菜就多练。");
            String aggressive = service.chatReply("local-test", "fast", "Player_1", "挂", true)
                    .get(5, TimeUnit.SECONDS);
            assertEquals("菜就多练。", aggressive);
            assertTrue(capturedSystem.get().contains("犀利"));

            modelOutput.set("   ");
            var empty = assertThrows(ExecutionException.class,
                    () -> service.chatReply("local-test", "fast", "Player_1", "挂", false).get(5, TimeUnit.SECONDS));
            assertEquals(LlmException.Code.INVALID_RESPONSE, ((LlmException) empty.getCause()).code());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void failsFastWithMissingApiKeyErrorWhenUnconfigured(@TempDir Path home) {
        var config = new LlmConfigManager(home, key -> null);
        var service = new GameLlmService(config);

        var err = assertThrows(ExecutionException.class,
                () -> service.chatReply("deepseek-official", "deepseek-flash", "Player_1", "挂", false)
                        .get(5, TimeUnit.SECONDS));
        LlmException llmErr = assertInstanceOf(LlmException.class, err.getCause());
        assertEquals(LlmException.Code.MISSING_API_KEY, llmErr.code());
        assertTrue(llmErr.getMessage().contains(".ai apikey"));
    }
}
