package cn.omix.module.impl.combat.aura;

import cn.omix.module.impl.combat.aura.RotationGraph.Node;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.concurrent.ThreadLocalRandom;

import static cn.omix.module.impl.combat.aura.AimFrame.Angle;

/** Rotation channel and playback clock of an Augustus ClickPattern. No click or camera events are emitted. */
final class RecordedJitter {
    private final float[][] rotations;
    private final int[] delays;
    private long start, virtualTime, next;
    private int rotationIndex, delayIndex;

    static String validate(String text) {
        if (text.isBlank()) return "";
        try {
            if (new RecordedJitter(text).rotations.length > 0) return text;
        } catch (RuntimeException ignored) {
            // A single actionable error for both the file loader and clipboard inspector.
        }
        throw new IllegalArgumentException("Expected Rotations as [yaw, pitch] pairs and optional Delays in ms.");
    }

    RecordedJitter(String text) {
        JsonObject pattern = JsonParser.parseString(text).getAsJsonObject();
        JsonArray samples = pattern.getAsJsonArray("Rotations");
        rotations = new float[samples.size()][2];
        for (int i = 0; i < samples.size(); i++) {
            JsonArray pair = samples.get(i).getAsJsonArray();
            for (int axis = 0; axis < 2; axis++) {
                float v = pair.get(axis).getAsFloat();
                if (!Float.isFinite(v)) throw new IllegalArgumentException();
                rotations[i][axis] = v;
            }
        }
        JsonArray timing = pattern.getAsJsonArray("Delays");
        int[] values = new int[timing == null ? 0 : timing.size()];
        boolean timed = false;
        for (int i = 0; i < values.length; i++) {
            values[i] = Math.max(0, timing.get(i).getAsInt());
            timed |= values[i] != 0;
        }
        delays = timed ? values : new int[0];
    }

    private int nextDelay(double multiplier, double air) {
        if (delayIndex >= delays.length) {
            delayIndex = rotationIndex = 0;
        }
        int delay = delays[delayIndex++];
        if (air != 1) delay = (int) (delay / air);
        return (int) Math.min(delay * (1 / multiplier), 1000);
    }

    Angle apply(Node n, AimFrame f, Angle angle) {
        if (delays.length > 0) {
            boolean realTime = f.controls().age() >= 0 && n.text("Recorded mode").equals("TimeMillis");
            long time = realTime ? System.nanoTime() / 1_000_000L : virtualTime;
            if (virtualTime == 0) {
                start = time;
                next = -ThreadLocalRandom.current().nextInt(46);
            }
            virtualTime += 50;
            long elapsed = time - start;
            if (elapsed >= next) {
                double air = f.terrain().lookingAtEntity(f) ? 1 : n.number("Air multiplier");
                double multiplier = n.number("Multiplier");
                while (elapsed >= next) {
                    int pressed = nextDelay(multiplier, air);
                    int released = nextDelay(multiplier, air);
                    // A malformed or heavily scaled pair must still advance the clock.
                    next += Math.max(1, pressed + released);
                }
            }
        }
        float[] pair = rotations[Math.min(rotationIndex, rotations.length - 1)];
        rotationIndex++;
        if (delays.length == 0 && rotationIndex == rotations.length) rotationIndex = 0;
        return new Angle((float) angle.yaw() + pair[0], (float) angle.pitch() + pair[1]);
    }
}
