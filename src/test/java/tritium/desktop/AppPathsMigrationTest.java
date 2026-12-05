package tritium.desktop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AppPathsMigrationTest {
    @TempDir Path temporary;

    @Test
    void migratesMissingSettingsAndLocalLyricsWithoutOverwritingNewFiles() throws Exception {
        Path legacy = Files.createDirectories(temporary.resolve("desktop"));
        Path destination = Files.createDirectories(temporary.resolve(".minecraft/Omix/tritium-music"));
        Files.writeString(legacy.resolve("preferences.json"), "{\"volume\":0.25}");
        Files.writeString(destination.resolve("preferences.json"), "{\"volume\":0.75}");
        Files.writeString(legacy.resolve("playback.json"), "{\"trackId\":42}");
        Files.writeString(legacy.resolve("NCMCookie.txt"), "fixture");
        Path lyrics = Files.createDirectories(legacy.resolve("lyrics/42"));
        Files.writeString(lyrics.resolve("original.lrc"), "[00:00.00]Local lyrics");
        Files.writeString(legacy.resolve("cache.tmp"), "unrelated cache");

        AppPaths.migrateConfig(legacy, destination);

        assertEquals("{\"volume\":0.75}", Files.readString(destination.resolve("preferences.json")));
        assertEquals("{\"trackId\":42}", Files.readString(destination.resolve("playback.json")));
        assertEquals("fixture", Files.readString(destination.resolve("NCMCookie.txt")));
        assertEquals("[00:00.00]Local lyrics", Files.readString(destination.resolve("lyrics/42/original.lrc")));
        assertFalse(Files.exists(destination.resolve("cache.tmp")));
        assertEquals("{\"volume\":0.25}", Files.readString(legacy.resolve("preferences.json")));
    }

    @Test
    void doesNotRestoreADeletedLoginAfterMigration() throws Exception {
        Path legacy = Files.createDirectories(temporary.resolve("legacy"));
        Path destination = temporary.resolve("instance/Omix/tritium-music");
        Files.writeString(legacy.resolve("NCMCookie.txt"), "fixture");

        AppPaths.migrateConfig(legacy, destination);
        Files.delete(destination.resolve("NCMCookie.txt"));
        AppPaths.migrateConfig(legacy, destination);

        assertFalse(Files.exists(destination.resolve("NCMCookie.txt")));
    }
}
