package tritium.desktop.minecraft;

import tritium.desktop.DesktopAppState;
import tritium.desktop.hud.HudArtworkCache;
import tritium.minecraft.protocol.PlaybackState;
import tritium.ncm.music.AudioPlayer;
import tritium.ncm.music.CloudMusic;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Direct music playback data and toast bridge for the Fabric renderers. */
public final class MinecraftConnectionManager {
    public record ToastRequest(String text, boolean preview) {}

    private final AtomicReference<ToastRequest> toast = new AtomicReference<>();
    private volatile boolean connected;
    private Object song;
    private List<?> lyricLines = List.of();
    private PlaybackState.Track track;

    public boolean connected() { return connected; }

    public void setConnected(boolean enabled) {
        if (connected == enabled) return;
        if (!enabled) toast.set(null);
        connected = enabled;
        DesktopAppState.hudManager().setMinecraftSuppressed(enabled);
    }

    public void pushToast(String text) {
        if (connected && text != null && !text.isBlank()) {
            var request = new ToastRequest(text, false);
            toast.updateAndGet(pending -> pending != null && pending.preview() ? pending : request);
        }
    }

    public ToastRequest takeToast() { return toast.getAndSet(null); }

    public PlaybackState.Track track() {
        synchronized (CloudMusic.lyrics) {
            var current = CloudMusic.currentlyPlaying;
            if (song != current || !lyricLines.equals(CloudMusic.lyrics) || track == null) {
                song = current;
                lyricLines = List.copyOf(CloudMusic.lyrics);
                track = captureTrack();
            }
            return track;
        }
    }

    public BufferedImage artwork(long trackId) {
        return HudArtworkCache.get(trackId, HudArtworkCache.ArtworkType.COVER);
    }

    public static PlaybackState captureState(boolean absoluteVolume) {
        PlaybackState s = new PlaybackState();
        var music = CloudMusic.currentlyPlaying;
        var player = CloudMusic.player;
        s.trackId = music == null ? -1 : music.getId();
        try {
            if (player != null && music != null) {
                s.playing = !player.isFinished();
                s.paused = player.isPausing();
                s.positionMillis = player.getCurrentTimeMillis();
                s.durationMillis = player.getTotalTimeMillis();
                var hit = player.getLatestOnset();
                if (hit != null && s.playing && !s.paused) {
                    s.onsetNanos = hit.nanos();
                    s.onsetStrength = hit.strength();
                }
            }
        } catch (RuntimeException ignored) {
            s.playing = false;
        }
        var download = DesktopAppState.downloadStatus();
        s.downloading = download.downloading;
        s.downloadProgress = download.downloadProgress;
        s.downloadSpeed = download.downloadSpeed;
        s.volume = DesktopAppState.preferences().volume().getValue();
        var frame = AudioPlayer.spectrumFrame;
        s.spectrum = frame == null ? AudioPlayer.bandValues : absoluteVolume ? frame.absolute : frame.relative;
        return s.normalize();
    }

    private static PlaybackState.Track captureTrack() {
        PlaybackState.Track t = new PlaybackState.Track();
        var music = CloudMusic.currentlyPlaying;
        if (music != null) {
            t.id = music.getId();
            t.timeline = t.id;
            t.title = music.getName();
            t.artist = music.getArtistsName();
        }
        synchronized (CloudMusic.lyrics) {
            for (var source : CloudMusic.lyrics) {
                PlaybackState.Line line = new PlaybackState.Line();
                line.timestamp = source.timestamp;
                line.duration = source.duration;
                line.text = source.getLyric();
                line.translation = source.translationText;
                line.romanization = source.romanizationText;
                line.breakLine = source.isBreakLine;
                line.placeholder = source.isPlaceholder();
                for (var word : source.words) {
                    PlaybackState.Word w = new PlaybackState.Word();
                    w.text = word.word;
                    w.timestamp = word.timestamp;
                    w.duration = word.duration;
                    line.words.add(w);
                }
                t.lyrics.add(line);
            }
        }
        return t;
    }

    public void close() { setConnected(false); }
}
