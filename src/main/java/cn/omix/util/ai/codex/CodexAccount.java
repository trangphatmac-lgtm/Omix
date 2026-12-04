package cn.omix.util.ai.codex;

import cn.omix.security.SafeStorage;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Imported Codex OAuth account used against the ChatGPT Codex Responses backend.
 * Accepts both the official {@code ~/.codex/auth.json} shape ({@code tokens.{...}}) and
 * sub2api exports ({@code accounts[].credentials.{...}}). Persisted tokens are encrypted on
 * disk via {@link SafeStorage} while reading legacy plaintext transparently.
 */
public final class CodexAccount {
    public static final String DEFAULT_CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann";

    private final String accessToken;
    private final String refreshToken;
    private final String idToken;
    private final String accountId;
    private final String clientId;
    private final String email;
    private final String plan;
    private final long expiresAt;
    private final String model;
    private final String effort;

    private CodexAccount(String accessToken, String refreshToken, String idToken, String accountId,
                         String clientId, String email, String plan, long expiresAt,
                         String model, String effort) {
        this.accessToken = accessToken;
        this.refreshToken = refreshToken;
        this.idToken = idToken;
        this.accountId = accountId;
        this.clientId = clientId;
        this.email = email;
        this.plan = plan;
        this.expiresAt = expiresAt;
        this.model = model;
        this.effort = effort;
    }

    /** Parses either supported OAuth export format, or returns null when neither matches. */
    public static CodexAccount parse(String json) {
        if (json == null || json.isBlank()) return null;
        JsonObject root;
        try {
            root = JsonParser.parseString(json).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
        if (root.has("tokens") && root.get("tokens").isJsonObject()) {
            JsonObject tokens = root.getAsJsonObject("tokens");
            String access = string(tokens, "access_token");
            if (access == null || access.isBlank()) return null;
            JsonObject claims = claims(access);
            return new CodexAccount(access, string(tokens, "refresh_token"), string(tokens, "id_token"),
                    string(tokens, "account_id"), DEFAULT_CLIENT_ID,
                    email(claims), plan(claims), expiry(claims), null, null);
        }
        if (root.has("accounts") && root.get("accounts").isJsonArray()) {
            for (var element : root.getAsJsonArray("accounts")) {
                if (!element.isJsonObject()) continue;
                JsonObject entry = element.getAsJsonObject();
                if (!"openai".equals(string(entry, "platform"))) continue;
                if (!entry.has("credentials") || !entry.get("credentials").isJsonObject()) continue;
                JsonObject credentials = entry.getAsJsonObject("credentials");
                String access = string(credentials, "access_token");
                if (access == null || access.isBlank()) continue;
                JsonObject claims = claims(access);
                return new CodexAccount(access, string(credentials, "refresh_token"), string(credentials, "id_token"),
                        string(credentials, "chatgpt_account_id"),
                        stringOr(credentials, "client_id", DEFAULT_CLIENT_ID),
                        stringOr(credentials, "email", email(claims)),
                        stringOr(credentials, "plan_type", plan(claims)), expiry(claims), null, null);
            }
        }
        return null;
    }

    /** Rebuilds an account from persisted JSON produced by {@link #toJson()}. */
    public static CodexAccount fromJson(JsonObject json) {
        String access = decryptOptional(string(json, "access_token"));
        if (access == null || access.isBlank()) return null;
        String refresh = decryptOptional(string(json, "refresh_token"));
        String idTok = decryptOptional(string(json, "id_token"));
        return new CodexAccount(access, refresh, idTok,
                string(json, "account_id"), stringOr(json, "client_id", DEFAULT_CLIENT_ID),
                string(json, "email"), string(json, "plan"),
                json.has("expires_at") && json.get("expires_at").isJsonPrimitive()
                        ? json.get("expires_at").getAsLong() : expiry(claims(access)),
                stringOr(json, "model", null), stringOr(json, "effort", null));
    }

    public CodexAccount withTokens(String access, String refresh, String idToken) {
        return new CodexAccount(access, refresh, idToken, accountId, clientId, email, plan,
                expiry(claims(access)), model, effort);
    }

    public CodexAccount withModel(String model, String effort) {
        return new CodexAccount(accessToken, refreshToken, idToken, accountId, clientId, email, plan,
                expiresAt, model != null ? model : this.model, effort != null ? effort : this.effort);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("type", "omix-codex-account");
        json.addProperty("access_token", encryptOptional(accessToken));
        json.addProperty("refresh_token", encryptOptional(refreshToken));
        json.addProperty("id_token", encryptOptional(idToken));
        json.addProperty("account_id", accountId);
        json.addProperty("client_id", clientId);
        json.addProperty("email", email);
        json.addProperty("plan", plan);
        json.addProperty("expires_at", expiresAt);
        json.addProperty("model", model);
        json.addProperty("effort", effort);
        return json;
    }

    public String accessToken() {
        return accessToken;
    }

    public String refreshToken() {
        return refreshToken;
    }

    public String idToken() {
        return idToken;
    }

    public String accountId() {
        return accountId;
    }

    public String clientId() {
        return clientId;
    }

    public String email() {
        return email;
    }

    public String plan() {
        return plan;
    }

    public long expiresAt() {
        return expiresAt;
    }

    public String model() {
        return model;
    }

    public String effort() {
        return effort;
    }

    private static String encryptOptional(String value) {
        if (value == null || value.isBlank()) return value;
        return SafeStorage.encrypt(value, SafeStorage.Mode.HEAVY);
    }

    private static String decryptOptional(String stored) {
        if (stored == null || stored.isBlank()) return stored;
        try {
            return SafeStorage.decrypt(stored);
        } catch (IllegalArgumentException ignored) {
            return stored;
        }
    }

    private static JsonObject claims(String jwt) {
        if (jwt == null) return null;
        String[] parts = jwt.split("\\.");
        if (parts.length < 2) return null;
        try {
            return JsonParser.parseString(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    private static String email(JsonObject claims) {
        return string(claims, "email");
    }

    private static String plan(JsonObject claims) {
        if (claims == null || !claims.has("https://api.openai.com/auth")) return null;
        JsonObject auth = claims.getAsJsonObject("https://api.openai.com/auth");
        return string(auth, "chatgpt_plan_type");
    }

    private static long expiry(JsonObject claims) {
        return claims != null && claims.has("exp") ? claims.get("exp").getAsLong() : 0L;
    }

    private static String string(JsonObject json, String key) {
        return json != null && json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : null;
    }

    private static String stringOr(JsonObject json, String key, String fallback) {
        String value = string(json, key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
