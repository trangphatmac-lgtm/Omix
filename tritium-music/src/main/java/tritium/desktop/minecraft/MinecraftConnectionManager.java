package tritium.desktop.minecraft;

import tritium.desktop.AppTheme;
import tritium.desktop.DesktopAppState;
import tritium.desktop.hud.HudArtworkCache;
import tritium.i18n.I18n;
import tritium.minecraft.protocol.HudConfig;
import tritium.minecraft.protocol.PlaybackState;
import tritium.ncm.music.AudioPlayer;
import tritium.ncm.music.CloudMusic;
import tritium.screens.ncm.NCMScreen;
import tritium.screens.ncm.panels.MinecraftPanel;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Direct music data and actions for the Fabric renderers. */
public final class MinecraftConnectionManager {
    private final AtomicReference<String> toast = new AtomicReference<>();
    private volatile boolean connected;
    private boolean editing;
    private long revision = -1;
    private int accent;
    private String editorHint;
    private HudConfig config;
    private Object song;
    private List<?> lyricLines = List.of();
    private PlaybackState.Track track;

    public boolean connected() { return connected; }
    public boolean editing() { return editing; }

    public void open() {
        setConnected(true);
        NCMScreen.getInstance().setCurrentPanel(new MinecraftPanel());
    }

    public void setConnected(boolean enabled) {
        if (connected == enabled) return;
        if (enabled) DesktopAppState.preferences().minecraft().ensureInitialized(DesktopAppState.preferences());
        else {
            setEditing(false);
            toast.set(null);
        }
        connected = enabled;
        DesktopAppState.hudManager().setMinecraftSuppressed(enabled);
    }

    public void setEditing(boolean enabled) { editing = connected && enabled; }
    public void resetLayout() { DesktopAppState.preferences().minecraft().resetLayout(); }
    public void previewToast() { pushToast(I18n.text("minecraft.toast")); }
    public void pushToast(String text) { if (connected && text != null) toast.set(text); }
    public String takeToast() { return toast.getAndSet(null); }

    public HudConfig config() {
        var preferences = DesktopAppState.preferences().minecraft();
        int currentAccent = AppTheme.accent();
        String currentHint = I18n.text("minecraft.editorHint");
        if (config == null || revision != preferences.revision() || currentAccent != accent || !currentHint.equals(editorHint)) {
            config = preferences.snapshot();
            revision = config.revision;
            accent = config.accent = currentAccent;
            editorHint = config.editorHint = currentHint;
        }
        return config;
    }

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
        PlaybackState s = new PlaybackState(); var music = CloudMusic.currentlyPlaying; var player = CloudMusic.player;
        s.trackId = music == null ? -1 : music.getId();
        try { if (player != null && music != null) {
            s.playing = !player.isFinished(); s.paused = player.isPausing();
            s.positionMillis = player.getCurrentTimeMillis(); s.durationMillis = player.getTotalTimeMillis();
        }} catch (RuntimeException ignored) { s.playing = false; }
        var download = DesktopAppState.downloadStatus(); s.downloading = download.downloading;
        s.downloadProgress = download.downloadProgress; s.downloadSpeed = download.downloadSpeed;
        s.volume = DesktopAppState.preferences().volume().getValue();
        var frame = AudioPlayer.spectrumFrame;
        s.spectrum = frame == null ? AudioPlayer.bandValues : absoluteVolume ? frame.absolute : frame.relative;
        return s.normalize();
    }
    private static PlaybackState.Track captureTrack() {
        PlaybackState.Track t = new PlaybackState.Track(); var music = CloudMusic.currentlyPlaying;
        if (music != null) { t.id = music.getId(); t.timeline = t.id; t.title = music.getName(); t.artist = music.getArtistsName(); }
        synchronized (CloudMusic.lyrics) {
            for (var source : CloudMusic.lyrics) {
                PlaybackState.Line line = new PlaybackState.Line(); line.timestamp = source.timestamp; line.duration = source.duration;
                line.text = source.getLyric(); line.translation = source.translationText; line.romanization = source.romanizationText;
                line.breakLine = source.isBreakLine;
                line.placeholder = source.isPlaceholder();
                for (var word : source.words) { PlaybackState.Word w = new PlaybackState.Word(); w.text = word.word; w.timestamp = word.timestamp; w.duration = word.duration; line.words.add(w); }
                t.lyrics.add(line);
            }
        }
        return t;
    }
    public void close() { setConnected(false); }
}
