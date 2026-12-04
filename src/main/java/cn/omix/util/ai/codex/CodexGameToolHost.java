package cn.omix.util.ai.codex;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.concurrent.CompletableFuture;

/**
 * Bridge contract connecting {@link CodexDevTools} to Omix's Java script tools,
 * Minecraft game tools, and dynamic custom script tools without hard-coding a Minecraft dependency.
 */
public interface CodexGameToolHost {
    record Snapshot(long worldEpoch, JsonArray openAiTools, String gameContext, String toolContext) {
        public static final Snapshot EMPTY = new Snapshot(0L, new JsonArray(), "", "");
    }

    CompletableFuture<Snapshot> captureSnapshot();

    CompletableFuture<JsonElement> execute(String callId, String agentId, long worldEpoch,
                                           String name, JsonObject arguments);

    void cancelCall(String callId);

    void releaseAgent(String agentId);

    String clientReference();

    CodexGameToolHost NONE = new CodexGameToolHost() {
        @Override
        public CompletableFuture<Snapshot> captureSnapshot() {
            return CompletableFuture.completedFuture(Snapshot.EMPTY);
        }

        @Override
        public CompletableFuture<JsonElement> execute(String callId, String agentId, long worldEpoch,
                                                      String name, JsonObject arguments) {
            return CompletableFuture.failedFuture(new IllegalStateException("Game/script bridge unavailable"));
        }

        @Override
        public void cancelCall(String callId) {
        }

        @Override
        public void releaseAgent(String agentId) {
        }

        @Override
        public String clientReference() {
            return "";
        }
    };
}
