package tritium.desktop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

public final class DesktopCookieStore {
    private DesktopCookieStore() {
    }

    public static String load(Path cookieFile) throws IOException {
        if (!Files.exists(cookieFile)) {
            return "";
        }

        List<String> cookieLines = Files.readAllLines(cookieFile, StandardCharsets.UTF_8);
        if (cookieLines.isEmpty()) {
            return "";
        }
        return cookieLines.getFirst().trim();
    }

    /** One-time import from YesMusicPlayer, leaving an existing Tritium login alone. */
    static void importLegacyLogin(Path storage, Path cookieFile) {
        if (Files.exists(cookieFile) || !Files.isRegularFile(storage)) return;
        Path marker = cookieFile.resolveSibling(".omix-music-login-imported");
        if (Files.exists(marker)) return;
        try (var reader = Files.newBufferedReader(storage, StandardCharsets.UTF_8)) {
            var json = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
            String login = readCookie(json, "MUSIC_U");
            if (login.isEmpty()) return;
            String csrf = readCookie(json, "__csrf");
            Files.createDirectories(cookieFile.getParent());
            Files.writeString(cookieFile, "MUSIC_U=" + login + (csrf.isEmpty() ? "" : "; __csrf=" + csrf),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            Files.writeString(marker, "", StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException | RuntimeException ignored) {
            // A legacy file may be incomplete. The regular login flow is still available.
        }
    }

    private static String readCookie(com.google.gson.JsonObject storage, String name) {
        var cookie = storage.get("cookie-" + name);
        if (cookie == null || !cookie.isJsonPrimitive() || !cookie.getAsJsonPrimitive().isString()) return "";
        String value = cookie.getAsString();
        return value.matches("[!-:<-~]{1,8192}") ? value : "";
    }

    public static void save(Path cookieFile, String cookie) throws IOException {
        if (cookie == null || cookie.isBlank()) {
            return;
        }

        Path parent = cookieFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(cookieFile, cookie.trim(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
    }
}
