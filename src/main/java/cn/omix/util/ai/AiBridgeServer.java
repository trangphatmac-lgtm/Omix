package cn.omix.util.ai;

import cn.omix.util.ai.agent.AgentTurnListener;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Node-only loopback bridge. Deliberately exposes neither browser CORS nor model credentials. */
final class AiBridgeServer implements AutoCloseable {
    private final String token = Base64.getUrlEncoder().withoutPadding().encodeToString(new SecureRandom().generateSeed(32));
    private final HttpServer server;
    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private final GameToolSessions sessions;
    private final java.util.Map<String, Long> leases = new ConcurrentHashMap<>();
    private final ScheduledExecutorService reaper = Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon().name("Omix-Agent-Leases").unstarted(r));
    private final Supplier<CompletableFuture<JsonObject>> snapshot;
    private final Supplier<String> reference;
    private volatile AgentBridgeDelegate agentDelegate;

    AiBridgeServer(GameToolSessions sessions, Supplier<CompletableFuture<JsonObject>> snapshot,
                   Supplier<String> reference) throws IOException {
        this.sessions = sessions;
        this.snapshot = snapshot;
        this.reference = reference;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 32);
        server.setExecutor(requests);
        server.createContext("/", this::handle);
        server.start();
        reaper.scheduleAtFixedRate(() -> {
            long now = System.currentTimeMillis();
            leases.forEach((agent, expires) -> { if (expires < now && leases.remove(agent, expires)) sessions.forget(agent); });
        }, 10, 10, TimeUnit.SECONDS);
    }

    String endpoint() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    String token() { return token; }
    void setAgentDelegate(AgentBridgeDelegate delegate) { this.agentDelegate = delegate; }

    private void handle(HttpExchange exchange) throws IOException {
        String callId = null;
        try (exchange) {
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            String host = exchange.getRequestHeaders().getFirst("Host");
            if (!MessageDigest.isEqual(("Bearer " + token).getBytes(StandardCharsets.UTF_8),
                    (authorization == null ? "" : authorization).getBytes(StandardCharsets.UTF_8))
                    || !(("127.0.0.1:" + server.getAddress().getPort()).equals(host))
                    || exchange.getRequestHeaders().containsKey("Origin")) {
                send(exchange, 403, error("Forbidden"));
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            JsonObject reply = new JsonObject();
            try {
                if (method.equals("POST") && path.equals("/v2/sessions")) {
                    if (leases.size() >= 64) throw new IllegalStateException("Too many Agent sessions");
                    String agent = java.util.UUID.randomUUID().toString();
                    leases.put(agent, System.currentTimeMillis() + 60000);
                    reply.addProperty("agentId", agent); reply.addProperty("leaseMillis", 60000);
                } else if (method.equals("POST") && path.matches("/v2/agents/[^/]+/heartbeat")) {
                    renew(path.split("/")[3]); reply.addProperty("ok", true);
                } else if (method.equals("GET") && (path.equals("/v1/snapshot") || path.equals("/v2/snapshot"))) {
                    reply = snapshot.get().get(10, TimeUnit.SECONDS);
                } else if (method.equals("GET") && (path.equals("/v1/reference") || path.equals("/v2/reference"))) {
                    reply.addProperty("text", reference.get());
                } else if (method.equals("POST") && (path.equals("/v1/calls") || path.equals("/v2/calls"))) {
                    byte[] bytes = exchange.getRequestBody().readNBytes(1048577);
                    if (bytes.length > 1048576) throw new IllegalArgumentException("Request exceeds 1 MiB.");
                    JsonObject body = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
                    callId = identifier(body, "id");
                    String agent = identifier(body, "agentId");
                    if (path.startsWith("/v2/")) renew(agent);
                    String name = identifier(body, "name");
                    long epoch = body.get("worldEpoch").getAsBigDecimal().longValueExact();
                    var value = sessions.submit(callId, agent, epoch, name, body.getAsJsonObject("arguments"))
                            .get(30, TimeUnit.SECONDS);
                    reply.addProperty("ok", true);
                    reply.add("value", value);
                } else if (method.equals("DELETE") && (path.startsWith("/v1/calls/") || path.startsWith("/v2/calls/"))) {
                    sessions.cancel(path.substring("/v1/calls/".length()));
                    reply.addProperty("ok", true);
                } else if (method.equals("POST") && path.matches("/v[12]/agents/[^/]+/release")) {
                    String agent = path.split("/")[3];
                    if (path.startsWith("/v2/")) { leases.remove(agent); sessions.forget(agent); }
                    else sessions.release(agent);
                    reply.addProperty("ok", true);
                } else if (path.startsWith("/v2/agent/")) {
                    if (handleAgentRoute(exchange, method, path)) {
                        return;
                    }
                    send(exchange, 404, error("Unknown agent bridge route."));
                    return;
                } else {
                    send(exchange, 404, error("Unknown bridge route."));
                    return;
                }
            } catch (Exception exception) {
                if (callId != null && (exception instanceof TimeoutException || exception instanceof InterruptedException)) sessions.cancel(callId);
                Throwable cause = exception;
                while (cause.getCause() != null) cause = cause.getCause();
                reply = error(cause instanceof CancellationException ? "Game call cancelled; already submitted actions are not undone."
                        : cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage());
            }
            try { send(exchange, 200, reply); }
            catch (IOException exception) { if (callId != null) sessions.cancel(callId); }
        }
    }

    private boolean handleAgentRoute(HttpExchange exchange, String method, String path) throws IOException {
        AgentBridgeDelegate delegate = this.agentDelegate;
        if (delegate == null) {
            send(exchange, 503, error("Agent hub is not ready."));
            return true;
        }
        try {
            if (method.equals("GET") && path.equals("/v2/agent/state")) {
                send(exchange, 200, delegate.stateJson());
                return true;
            }
            if (method.equals("POST") && path.equals("/v2/agent/backend")) {
                JsonObject body = readJsonBody(exchange);
                send(exchange, 200, delegate.setBackend(optString(body, "backend")));
                return true;
            }
            if (method.equals("POST") && path.equals("/v2/agent/frontend")) {
                JsonObject body = readJsonBody(exchange);
                boolean open = body.has("open") && body.get("open").isJsonPrimitive() && body.get("open").getAsBoolean();
                send(exchange, 200, delegate.setFrontend(optString(body, "frontend"), open));
                return true;
            }
            if (method.equals("POST") && path.equals("/v2/agent/codex/select-model")) {
                JsonObject body = readJsonBody(exchange);
                send(exchange, 200, delegate.selectCodexModel(optString(body, "model"), optString(body, "effort")));
                return true;
            }
            if (method.equals("DELETE") && path.startsWith("/v2/agent/codex/turns/")) {
                String turnId = path.substring("/v2/agent/codex/turns/".length());
                delegate.cancelCodexTurn(turnId);
                JsonObject ok = new JsonObject();
                ok.addProperty("ok", true);
                send(exchange, 200, ok);
                return true;
            }
            if (method.equals("POST") && path.equals("/v2/agent/codex/turns")) {
                JsonObject body = readJsonBody(exchange);
                streamCodexTurn(exchange, delegate, body);
                return true;
            }
            return false;
        } catch (Exception exception) {
            Throwable cause = exception;
            while (cause.getCause() != null) cause = cause.getCause();
            send(exchange, 200, error(cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage()));
            return true;
        }
    }

    private void streamCodexTurn(HttpExchange exchange, AgentBridgeDelegate delegate, JsonObject body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/x-ndjson; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        Object writeLock = new Object();
        CountDownLatch finished = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean broken = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicReference<String> turnIdRef = new java.util.concurrent.atomic.AtomicReference<>();

        java.util.function.Consumer<JsonObject> emit = event -> {
            if (broken.get()) return;
            synchronized (writeLock) {
                if (broken.get()) return;
                try {
                    out.write((event.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (IOException io) {
                    broken.set(true);
                    String id = turnIdRef.get();
                    if (id != null && !id.isEmpty()) delegate.cancelCodexTurn(id);
                    finished.countDown();
                }
            }
        };

        String turnId = delegate.startCodexTurn(
                optString(body, "sessionId"),
                optString(body, "text"),
                optString(body, "model"),
                optString(body, "effort"),
                new AgentTurnListener() {
                    @Override public void onThinkingStart() {
                        JsonObject e = new JsonObject(); e.addProperty("type", "thinking_start"); emit.accept(e);
                    }
                    @Override public void onThinkingDelta(String delta) {
                        JsonObject e = new JsonObject(); e.addProperty("type", "thinking_delta"); e.addProperty("delta", delta); emit.accept(e);
                    }
                    @Override public void onThinkingEnd(long seconds) {
                        JsonObject e = new JsonObject(); e.addProperty("type", "thinking_end"); e.addProperty("seconds", seconds); emit.accept(e);
                    }
                    @Override public void onTextDelta(String delta) {
                        JsonObject e = new JsonObject(); e.addProperty("type", "text_delta"); e.addProperty("delta", delta); emit.accept(e);
                    }
                    @Override public void onToolCall(String callId, String name, String argumentsJson) {
                        JsonObject e = new JsonObject(); e.addProperty("type", "tool_call");
                        e.addProperty("callId", callId); e.addProperty("name", name); e.addProperty("arguments", argumentsJson);
                        emit.accept(e);
                    }
                    @Override public void onToolResult(String callId, String name, String argumentsJson, String result, boolean isError) {
                        JsonObject e = new JsonObject(); e.addProperty("type", "tool_result");
                        e.addProperty("callId", callId); e.addProperty("name", name);
                        e.addProperty("arguments", argumentsJson); e.addProperty("result", result); e.addProperty("isError", isError);
                        emit.accept(e);
                    }
                    @Override public void onPlanUpdate(String planArgumentsJson) {
                        JsonObject e = new JsonObject(); e.addProperty("type", "plan_update"); e.addProperty("arguments", planArgumentsJson); emit.accept(e);
                    }
                    @Override public void onError(String message) {
                        JsonObject e = new JsonObject(); e.addProperty("type", "error"); e.addProperty("message", message); emit.accept(e);
                    }
                    @Override public void onComplete(boolean cancelled, String finalError) {
                        JsonObject e = new JsonObject(); e.addProperty("type", "done"); e.addProperty("cancelled", cancelled);
                        if (finalError != null) e.addProperty("error", finalError);
                        emit.accept(e);
                        finished.countDown();
                    }
                }
        );
        turnIdRef.set(turnId);
        if (turnId != null && !turnId.isEmpty()) {
            JsonObject started = new JsonObject();
            started.addProperty("type", "turn_started");
            started.addProperty("turnId", turnId);
            emit.accept(started);
        }
        try {
            finished.await(15, TimeUnit.MINUTES);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (turnId != null && !turnId.isEmpty()) delegate.cancelCodexTurn(turnId);
        }
    }

    private static JsonObject readJsonBody(HttpExchange exchange) throws IOException {
        byte[] bytes = exchange.getRequestBody().readNBytes(1048577);
        if (bytes.length > 1048576) throw new IllegalArgumentException("Request exceeds 1 MiB.");
        if (bytes.length == 0) return new JsonObject();
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String optString(JsonObject obj, String key) {
        return obj != null && obj.has(key) && obj.get(key).isJsonPrimitive()
                ? obj.get(key).getAsString() : null;
    }

    private void renew(String agent) {
        if (leases.computeIfPresent(agent, (key, expires) -> expires >= System.currentTimeMillis() ? System.currentTimeMillis() + 60000 : null) == null) {
            sessions.forget(agent);
            throw new IllegalStateException("Agent lease expired; open a new session before executing tools.");
        }
    }
    private static String identifier(JsonObject body, String field) {
        var value = body.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || !value.getAsString().matches("[A-Za-z0-9_.:-]{1,200}"))
            throw new IllegalArgumentException("Invalid " + field);
        return value.getAsString();
    }
    private static JsonObject error(String message) {
        JsonObject result = new JsonObject();
        result.addProperty("ok", false);
        result.addProperty("error", message);
        return result;
    }
    private static void send(HttpExchange exchange, int status, JsonObject body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
    @Override public void close() {
        reaper.shutdownNow(); leases.clear(); sessions.close();
        server.stop(0);
        requests.shutdownNow();
    }
}
