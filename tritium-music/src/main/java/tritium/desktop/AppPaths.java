package tritium.desktop;

import com.sun.jna.platform.win32.KnownFolders;
import com.sun.jna.platform.win32.Shell32Util;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class AppPaths {
    private static final String APP_NAME = "Tritium Music";
    private static final String MIGRATION_MARKER = ".legacy-config-migrated";
    private static final Pattern XDG_MUSIC = Pattern.compile("^\\s*XDG_MUSIC_DIR\\s*=\\s*\"((?:\\\\.|[^\"\\\\])*)\"\\s*(?:#.*)?$");
    private static volatile Path minecraftConfigDirectory;

    private AppPaths() {
    }

    public static Path appDataDir() {
        Path directory = minecraftConfigDirectory;
        return directory == null ? legacyAppDataDir() : directory;
    }

    private static Path legacyAppDataDir() {
        return appDataDirFor(
                System.getProperty("os.name", ""),
                System.getProperty("user.home"),
                System.getenv("APPDATA"),
                System.getenv("XDG_DATA_HOME")
        );
    }

    public static void useMinecraftConfigDirectory(Path directory) {
        minecraftConfigDirectory = directory.toAbsolutePath().normalize();
    }

    public static void migrateLegacyConfig() throws IOException {
        Path directory = minecraftConfigDirectory;
        if (directory != null) migrateConfig(legacyAppDataDir(), directory);
    }

    static void migrateConfig(Path legacy, Path destination) throws IOException {
        Path marker = destination.resolve(MIGRATION_MARKER);
        if (Files.exists(marker)) return;
        Files.createDirectories(destination);

        for (String name : List.of("preferences.json", "playback.json", "NCMCookie.txt", ".omix-music-login-imported")) {
            copyIfMissing(legacy.resolve(name), destination.resolve(name));
        }
        Path lyrics = legacy.resolve("lyrics");
        if (Files.isDirectory(lyrics, LinkOption.NOFOLLOW_LINKS)) {
            try (var paths = Files.walk(lyrics)) {
                for (Path file : paths.toList()) {
                    copyIfMissing(file, destination.resolve(legacy.relativize(file)));
                }
            }
        }
        try {
            Files.createFile(marker);
        } catch (FileAlreadyExistsException ignored) {
            // Another client completed the migration.
        }
    }

    private static void copyIfMissing(Path source, Path target) throws IOException {
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)
                || Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return;
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".migration-", ".tmp");
        try {
            try (var input = Files.newInputStream(source); var output = Files.newOutputStream(temporary)) {
                input.transferTo(output);
            }
            Files.move(temporary, target);
        } catch (FileAlreadyExistsException ignored) {
            // Prefer settings already saved by the Minecraft instance.
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static Path appDataDirFor(String osName, String userHome, String appData, String xdgDataHome) {
        String os = osName == null ? "" : osName.toLowerCase();
        if (os.contains("win")) {
            if (appData != null && !appData.isBlank()) {
                return Path.of(appData, APP_NAME);
            }
        }

        if (os.contains("mac")) {
            return Path.of(userHome, "Library", "Application Support", APP_NAME);
        }

        if (xdgDataHome != null && !xdgDataHome.isBlank()) {
            return Path.of(xdgDataHome, "tritium-music");
        }
        return Path.of(userHome, ".local", "share", "tritium-music");
    }

    public static Path cacheDir() {
        return cacheDirFor(System.getProperty("os.name", ""), System.getProperty("user.home"), legacyAppDataDir());
    }

    static Path cacheDirFor(String osName, String userHome, Path appDataDir) {
        String os = osName == null ? "" : osName.toLowerCase();
        if (os.contains("mac")) {
            return Path.of(userHome, "Library", "Caches", APP_NAME);
        }
        return appDataDir.resolve("cache");
    }

    public static Path cookieFile() {
        return appDataDir().resolve("NCMCookie.txt");
    }

    public static Path preferencesFile() {
        return appDataDir().resolve("preferences.json");
    }

    public static Path playbackFile() {
        return appDataDir().resolve("playback.json");
    }

    public static Path musicCacheDir() {
        return cacheDir().resolve("MusicCache");
    }

    public static Path downloadDir() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String windowsMusic = null;
        if (os.startsWith("windows")) {
            try {
                windowsMusic = Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Music);
            } catch (RuntimeException | LinkageError ignored) {
                // Fall back to the user's Music folder if the Shell API is unavailable.
            }
        }
        return downloadDirFor(os, System.getProperty("user.home"), windowsMusic, System.getenv("XDG_CONFIG_HOME"));
    }

    static Path downloadDirFor(String osName, String userHome, String windowsMusic, String xdgConfigHome) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        Path home = Path.of(userHome);
        Path music = home.resolve("Music");
        if (os.startsWith("windows")) {
            if (windowsMusic != null && !windowsMusic.isBlank()) music = Path.of(windowsMusic);
        } else if (!os.contains("mac") && !os.equals("darwin")) {
            music = xdgMusicDir(home, xdgConfigHome, music);
        }
        return music.resolve(APP_NAME);
    }

    private static Path xdgMusicDir(Path home, String xdgConfigHome, Path fallback) {
        try {
            Path config = home.resolve(".config");
            if (xdgConfigHome != null && !xdgConfigHome.isBlank()) {
                Path configured = Path.of(xdgConfigHome);
                if (configured.isAbsolute()) config = configured;
            }
            for (String line : Files.readAllLines(config.resolve("user-dirs.dirs"))) {
                var match = XDG_MUSIC.matcher(line);
                if (!match.matches()) continue;
                String value = match.group(1);
                // Expand only the home prefix, never evaluate shell expressions in the file.
                if (value.equals("$HOME") || value.startsWith("$HOME/"))
                    value = home + value.substring(5);
                else if (value.equals("${HOME}") || value.startsWith("${HOME}/"))
                    value = home + value.substring(7);
                value = value.replaceAll("\\\\([\\\\\"$`])", "$1");
                Path directory = Path.of(value);
                if (directory.isAbsolute()) return directory.normalize();
            }
        } catch (IOException | IllegalArgumentException | SecurityException ignored) {
            // Missing or malformed desktop configuration must not prevent startup.
        }
        return fallback;
    }

    static Path legacyDownloadDir() {
        return Path.of(System.getProperty("user.home"), "Downloads", APP_NAME);
    }

}
