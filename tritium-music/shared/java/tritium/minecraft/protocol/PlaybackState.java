package tritium.minecraft.protocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class PlaybackState {
    public static final int MAX_SPECTRUM_BANDS = 2048;
    public long sequence, trackId = -1, timeline;
    public boolean playing, paused, downloading;
    public double positionMillis, durationMillis, volume = 1, downloadProgress;
    public String downloadSpeed = "";
    public float[] spectrum = new float[0];
    // Monotonic timestamps are only meaningful inside the player's JVM.
    public transient long onsetNanos;
    public transient double onsetStrength;

    /** Continuous bass response for the desktop lyric background. */
    public static float lowFrequencyEnergy(float[] bands) {
        if (bands == null || bands.length == 0) return 0;
        int count = Math.min(12, bands.length);
        double weights = 0, weighted = 0, squares = 0;
        for (int i = 0; i < count; i++) {
            double value = Float.isFinite(bands[i]) ? Math.max(0, Math.min(2, bands[i])) : 0;
            double weight = Math.exp(-i * .2);
            weights += weight;
            weighted += value * weight;
            squares += value * value;
        }
        return (float) (.7 * weighted / weights + .3 * Math.sqrt(squares / count));
    }

    /** Keep transient audio values out of JSON and render math, on both sides of IPC. */
    public PlaybackState normalize() {
        positionMillis = nonNegative(positionMillis);
        durationMillis = nonNegative(durationMillis);
        if (durationMillis > 0) positionMillis = Math.min(positionMillis, durationMillis);
        volume = Math.min(1, nonNegative(volume));
        downloadProgress = Math.min(1, nonNegative(downloadProgress));
        if (downloadSpeed == null) downloadSpeed = "";
        spectrum = spectrum == null ? new float[0] : Arrays.copyOf(spectrum, Math.min(MAX_SPECTRUM_BANDS, spectrum.length));
        for (int i = 0; i < spectrum.length; i++) {
            if (!Float.isFinite(spectrum[i]) || spectrum[i] < 0) spectrum[i] = 0;
        }
        return this;
    }

    private static double nonNegative(double value) {
        return Double.isFinite(value) ? Math.max(0, value) : 0;
    }

    public static final class Track {
        public long id = -1, timeline;
        public String title = "", artist = "";
        public List<Line> lyrics = new ArrayList<Line>();
    }

    public static final class Line {
        public long timestamp, duration;
        public String text = "", translation = "", romanization = "";
        public boolean breakLine;
        /** UI-only "No lyrics" message; retain its text for 2D HUDs, omit it from world lyrics. */
        public boolean placeholder;
        public List<Word> words = new ArrayList<Word>();
    }

    public static final class Word {
        public String text;
        public long timestamp, duration;
    }

    public static final class Event {
        public String action, id;
        public boolean enabled;
        public double x, y, width, height, scale;
    }
}
