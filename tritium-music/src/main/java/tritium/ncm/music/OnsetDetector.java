package tritium.ncm.music;

/** Audio-thread spectral flux detector. Only completed peaks cross over to the render thread. */
public final class OnsetDetector {
    public record Hit(long nanos, double strength) {}
    private static final int[] EDGES_HZ = {30, 180, 1800, 10000};
    private final float[] previous;
    private final double[] mean = new double[EDGES_HZ.length - 1];
    private final double[] variance = new double[mean.length];
    private final double[] baseline = new double[mean.length];
    private int warmup, refractory;
    private double lastScore, priorScore;
    private long lastNanos;
    private volatile Hit latest;

    OnsetDetector(int fftSize) {
        previous = new float[fftSize / 2];
        warmup = fftSize; // Flush the overlapping window after a seek or deck change.
    }

    Hit latest() { return latest; }

    void analyze(float[] magnitudes, int sampleRate, int hop, long now) {
        if (sampleRate <= 0) return;
        double binsPerHz = previous.length * 2.0 / sampleRate;
        double update = 1 - Math.exp(-hop / (.65 * sampleRate));
        double baselineUpdate = 1 - Math.exp(-hop / (.1 * sampleRate));
        double score = 0;
        int start = Math.max(1, (int) Math.ceil(EDGES_HZ[0] * binsPerHz));
        for (int band = 0; band < mean.length; band++) {
            int end = Math.min(previous.length, (int) Math.ceil(EDGES_HZ[band + 1] * binsPerHz));
            double power = 0, oldPower = 0, flux = 0;
            for (int k = start; k < end; k++) {
                float value = Float.isFinite(magnitudes[k]) ? Math.max(0, magnitudes[k]) : 0;
                double old = previous[k];
                previous[k] = value;
                double rise = Math.max(0, value - old);
                flux += rise * rise;
                power += value * value;
                oldPower += old * old;
            }
            start = end;
            // Reject the rebound of a sustained bass note after phase cancellation.
            boolean attack = power > oldPower * 1.1 && power > baseline[band] * 1.3;
            baseline[band] += baselineUpdate * (power - baseline[band]);
            if (warmup > 0) continue;

            // Require a band attack as well as positive flux to reject pitch slides and the noise floor.
            double novelty = attack ? Math.sqrt(flux) / (Math.sqrt(power) + .001) : 0;
            double delta = novelty - mean[band];
            double threshold = Math.max(.18, mean[band] + 1.8 * Math.sqrt(variance[band]));
            mean[band] += update * delta;
            variance[band] = (1 - update) * (variance[band] + update * delta * delta);
            if (novelty > threshold) {
                double weight = band == 0 ? 1 : band == 1 ? .85 : .65;
                score = Math.max(score, weight * Math.min(1, .25 + (novelty - threshold) * 1.6));
            }
        }

        // One hop of lookahead merges simultaneous attacks. Count samples, not callback wall time.
        if (refractory <= 0 && lastScore > priorScore && lastScore >= score) {
            latest = new Hit(lastNanos, lastScore);
            refractory = (int) (.11 * sampleRate);
        }
        refractory = Math.max(0, refractory - hop);
        warmup = Math.max(0, warmup - hop);
        priorScore = lastScore;
        lastScore = score;
        lastNanos = now;
    }
}
