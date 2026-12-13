package cn.omix.music;

import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tritium.minecraft.protocol.HudConfig;
import tritium.minecraft.protocol.PlaybackState;
import tritium.minecraft.runtime.lyric.WorldLyricScene;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class MusicWorldLyricsTest {
    @ParameterizedTest
    @CsvSource({"0, 0", "180, 0", "67, -32", "-125, 48", "73, 90", "-42, -90"})
    void lyricsSpawnAtConfiguredOffsetInRenderedView(float yaw, float pitch) {
        var origin = new Vec3d(123, 64, -20);
        var rotation = new Quaternionf().rotationYXZ(
                (float) Math.toRadians(180 - yaw), (float) Math.toRadians(-pitch), 0);
        var modelView = new Matrix4f().rotation(rotation.conjugate());
        var camera = MusicWorldLyrics.lyricCamera(origin, modelView);
        var config = new HudConfig.Module();
        config.enabled = true;
        config.world.spread = 0;
        config.world.minDistance = config.world.maxDistance = 10;
        config.world.minOffsetX = config.world.maxOffsetX = 2;
        config.world.minOffsetY = config.world.maxOffsetY = 1;
        var track = new PlaybackState.Track();
        var line = new PlaybackState.Line();
        line.text = "Hello";
        track.lyrics.add(line);

        var scene = new WorldLyricScene(String::length);
        var state = new PlaybackState();
        state.positionMillis = 500;
        state.playing = true;
        var text = scene.update(track, state, config, camera, 1).texts.getFirst();
        var position = modelView.transformPosition(new Vector3f(
                (float) (text.x - origin.x), (float) (text.y - origin.y), (float) (text.z - origin.z)));
        assertEquals(2, position.x, 1e-5);
        assertEquals(1, position.y, 1e-5);
        assertEquals(-10, position.z, 1e-5);

        config.world.yawOnly = true;
        config.world.stayOnScreen = true;
        var upright = scene.update(track, state, config, camera, 16_000_001).texts.getFirst();
        assertEquals(0, upright.pitch, 1e-5);
        assertEquals(origin.y + 1, upright.y, 1e-5);
        assertEquals(Math.sqrt(104), Math.hypot(upright.x - origin.x, upright.z - origin.z), 1e-5);

        config.world.spread = 30;
        config.world.minOffsetX = config.world.maxOffsetX = 0;
        camera.y = camera.eyeY + 3;
        var spread = scene.update(track, state, config, camera, 32_000_001).texts.getFirst();
        assertEquals(origin.y + 1, spread.y, 1e-5);
        assertEquals(10, Math.hypot(spread.x - origin.x, spread.z - origin.z), 1e-5);

        camera.x = spread.x + 1;
        camera.z = spread.z;
        var pushed = scene.update(track, state, config, camera, 48_000_001).texts.getFirst();
        assertEquals(origin.y + 1, pushed.y, 1e-5);
        assertEquals(6, Math.hypot(pushed.x - camera.x, pushed.z - camera.z), 1e-5);
    }
}
