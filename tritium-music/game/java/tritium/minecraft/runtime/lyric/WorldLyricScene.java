package tritium.minecraft.runtime.lyric;

import tritium.minecraft.protocol.HudConfig;
import tritium.minecraft.protocol.PlaybackState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/** World-space scene and character animation, independent of Minecraft and OpenGL. */
public final class WorldLyricScene {
    private static final double TRANSLATION_SCALE = .72;
    private static final double MAX_PULSE = .16;
    private static final double SLIDE_DISTANCE = 9;
    private static final double INACTIVE_ALPHA = 80.0 / 255;
    private static final int PLACEMENT_ATTEMPTS = 12;
    private static final int MULTI_ATTEMPTS = 32;
    private static final int BLINK_MS = 220;
    private static final double DIM_DEPTH = .50;
    public interface Metrics { double width(String text); }
    public interface Space {
        boolean isFree(double x, double y, double z, double yaw, double pitch,
                       double halfWidth, double above, double below);
    }
    private final Metrics metrics;
    private final Random random;
    private final List<Floating> active = new ArrayList<>();
    private final List<Floating> retained = new ArrayList<>();
    private final List<Floating> fading = new ArrayList<Floating>();
    private PlaybackState.Track current;
    private WorldLyricTimeline timeline;
    private Object worldIdentity;
    private boolean multi, combinePhrases, splitLines, wasPaused;
    private long blinkStart, blinkDuration;
    private long lastSeen, previousFrame;
    private int lastIndex = -1;
    private double songMillis;

    public WorldLyricScene(Metrics metrics) { this(metrics, new Random()); }
    public WorldLyricScene(Metrics metrics, Random random) { this.metrics = metrics; this.random = random; }

    public void reset() {
        current = null; timeline = null; active.clear(); retained.clear(); fading.clear(); worldIdentity = null;
        blinkDuration = 0;
        lastSeen = 0; previousFrame = 0; lastIndex = -1; wasPaused = false; songMillis = 0;
    }

    /** Build one immutable frame; both the glow mask and crisp text pass must consume this same frame. */
    public Frame update(PlaybackState.Track track, PlaybackState state,
                        HudConfig.Module module, Camera camera, long nowNanos) {
        if (module == null || !module.enabled || camera == null) { reset(); return new Frame(0, Collections.<Text>emptyList()); }
        HudConfig.WorldLyrics settings = module.world;
        boolean useMulti = "Multi".equals(settings.mode);
        // Varying only the distance along the center ray still gives every phrase the same screen position.
        boolean combine = useMulti && settings.spread == 0
                && settings.minOffsetX == settings.maxOffsetX && settings.minOffsetY == settings.maxOffsetY
                && (settings.minDistance == settings.maxDistance || settings.minOffsetX == 0 && settings.minOffsetY == 0);
        if (worldIdentity != camera.worldIdentity || multi != useMulti || combinePhrases != combine) {
            reset();
            worldIdentity = camera.worldIdentity;
            multi = useMulti;
            combinePhrases = combine;
        }
        double dt = previousFrame == 0 ? .016 : clamp((nowNanos - previousFrame) / 1e9, 0, .1);
        previousFrame = nowNanos;
        boolean playing = state.playing && !state.paused;
        if (track != null) {
            lastSeen = nowNanos;
            double positionMs = state.positionMillis;
            double position = (Double.isNaN(positionMs) || Double.isInfinite(positionMs) ? 0 : positionMs) + settings.offset;
            boolean split = !multi && settings.splitLines;
            boolean changed = track != current || timeline == null || splitLines != split;
            if (changed) {
                timeline = new WorldLyricTimeline(track.lyrics, split);
                splitLines = split; current = track; lastIndex = -1;
                fadeActive(nowNanos);
                if (multi) fading.clear();
            }
            songMillis = position;
            int index = timeline.indexAt((long) songMillis);
            if (!playing) {
                fadeActive(nowNanos); lastIndex = index; wasPaused = true;
            } else if (index != lastIndex || wasPaused) {
                boolean resumed = wasPaused && index == lastIndex;
                if (index < 0 || timeline.lines.get(index).text.isBlank()) {
                    fadeActive(nowNanos);
                } else {
                    var entry = timeline.lines.get(index);
                    long next = timeline.nextMs(index);
                    if (multi) {
                        spawnPhrases(entry, next, !wasPaused && index == lastIndex + 1, nowNanos);
                    } else {
                        fadeActive(nowNanos);
                        active.add(spawn(entry, next));
                    }
                    if (resumed) for (Floating line : active) line.resumedAt = nowNanos;
                }
                wasPaused = false; lastIndex = index;
            }
        } else if (current != null && nowNanos - lastSeen > 3_000_000_000L) {
            current = null; timeline = null; lastIndex = -1; fadeActive(nowNanos);
        }
        // The same audio peak can be seen by many render frames. Its age determines the entire pulse.
        double age = (nowNanos - state.onsetNanos) / 1e9;
        double pulse = 0;
        if (playing && track != null && state.onsetStrength > 0 && age >= 0 && age < .4
                && !"Off".equals(settings.beatMode)) {
            double envelope = age < .016 ? age / .016 : Math.exp(-((age - .016) / .085));
            pulse = MAX_PULSE * settings.beatStrength * Math.min(1, state.onsetStrength) * envelope;
        }
        double phase = blinkDuration == 0 ? 1 : clamp((nowNanos - blinkStart) / (double) blinkDuration, 0, 1);
        // Only dim the color. Opacity stays intact until the outgoing phrases actually fade.
        double wave = phase < 1 ? Math.sin(phase * settings.blinkCount * Math.PI) : 0;
        var frame = new FrameBuilder(module, camera, nowNanos, dt, pulse, 1 - DIM_DEPTH * wave * wave);
        if (multi) {
            for (Floating line : retained) frame.add(line, false, 1, 0);
            frame.layout.markRetained();
            if (phase >= 1) frame.addActive();
        }
        for (Iterator<Floating> it = fading.iterator(); it.hasNext();) {
            Floating line = it.next();
            double t = Math.max(0, (nowNanos - line.fadeAt) / 1e9);
            double alpha = 1 - t / (multi ? .16 : .4);
            if (alpha <= 0) { it.remove(); continue; }
            frame.add(line, false, alpha, multi || settings.yawOnly ? 0 : t * .4);
        }
        if (!multi) frame.addActive();
        double shake = "Shake".equals(settings.beatMode) ? pulse * 10 : 0;
        return new Frame((long) songMillis, frame.visible, shake * Math.cos(age * 71), shake * Math.sin(age * 97));
    }

    private void fadeActive(long now) {
        blinkDuration = 0;
        fade(retained, now);
        fade(active, now);
    }

    private void fade(List<Floating> lines, long now) {
        for (Floating line : lines) {
            if (Double.isNaN(line.distance) || line.retryAt != 0) continue;
            line.fadeAt = now;
            fading.add(line);
        }
        lines.clear();
    }

    private void spawnPhrases(WorldLyricTimeline.Entry entry, long next, boolean consecutive, long now) {
        long elapsed = (long) songMillis - entry.startMs;
        long delay = 0;
        fading.clear();
        active.removeIf(line -> Double.isNaN(line.distance) || line.retryAt != 0);
        if (consecutive && elapsed < BLINK_MS && !active.isEmpty()) {
            delay = Math.min(BLINK_MS, (next - entry.startMs) / 3);
            blinkStart = now - elapsed * 1_000_000L;
            blinkDuration = delay * 1_000_000L;
            long fadeAt = blinkStart + blinkDuration;
            fade(retained, fadeAt);
            Collections.shuffle(active, random);
            int keep = combinePhrases ? 0 : Math.min(3, (active.size() + 1) / 2);
            for (int i = 0; i < keep; i++) retained.add(active.removeLast());
            fade(active, fadeAt);
        } else {
            blinkDuration = 0;
            active.clear();
            retained.clear();
        }

        // Slice the original cues, so a timed word still highlights at the song's timestamp.
        var cues = WorldLyricTimeline.characterCues(entry, next, metrics::width);
        int first = 0;
        long reveal = Math.min(400, (next - entry.startMs - delay) / 2);
        var phrases = combinePhrases ? List.of(entry.text) : WorldLyricTimeline.phrases(entry.text);
        for (String phrase : phrases) {
            int end = first + (int) phrase.chars().filter(c -> !Character.isWhitespace(c)).count();
            List<String> translation = active.isEmpty() ? wrap(entry.translation, 230 / TRANSLATION_SCALE) : List.of();
            var line = new Floating(wrap(phrase, 200), translation, entry.startMs, reveal,
                    Arrays.copyOfRange(cues, Math.min(first, cues.length), Math.min(end, cues.length)), metrics, random);
            line.delayMs = delay;
            active.add(line);
            first = end;
        }
    }

    private Floating spawn(WorldLyricTimeline.Entry entry, long next) {
        List<String> lines = wrap(entry.text, 200);
        int chars = 0; for (String line : lines) chars += line.length();
        long lineDuration = Math.max(next - entry.startMs, 400);
        long reveal = Math.min(Math.max(chars * 55L, 250), (long) (lineDuration * .6));
        return new Floating(lines, wrap(entry.translation, 230 / TRANSLATION_SCALE), entry.startMs, reveal,
                WorldLyricTimeline.characterCues(entry, next, metrics::width), metrics, random);
    }

    private void place(Floating line, HudConfig.WorldLyrics settings, Camera camera) {
        // Reuse the same samples for live slider edits. Camera motion alone never re-rolls a line.
        double distance = settings.minDistance + line.distanceSample * (settings.maxDistance - settings.minDistance);
        double x = settings.minOffsetX + line.xSample * (settings.maxOffsetX - settings.minOffsetX);
        double y = settings.minOffsetY + line.ySample * (settings.maxOffsetY - settings.minOffsetY);
        if (line.distance == distance && line.offsetX == x && line.offsetY == y && line.spread == settings.spread
                && line.yawOnly == settings.yawOnly) return;
        line.yawOnly = settings.yawOnly;
        line.distance = distance; line.offsetX = x; line.offsetY = y; line.spread = settings.spread;

        double spread = Math.toRadians(settings.spread);
        double right, up, forward;
        if (settings.yawOnly || multi) {
            // Keep phrases in a shallow band across the view, still within the configured cone.
            double angle = (2 * line.coneSample - 1) * spread;
            double tilt = settings.yawOnly ? 0 : (line.azimuth / Math.PI - 1) * .2;
            double radius = distance * Math.sin(angle);
            right = radius * Math.cos(tilt) + x;
            up = radius * Math.sin(tilt) + y;
            forward = distance * Math.cos(angle);
        } else {
            // Uniform solid angle inside the camera cone.
            double cosAngle = 1 - line.coneSample * (1 - Math.cos(spread));
            double radius = distance * Math.sqrt(1 - cosAngle * cosAngle);
            right = radius * Math.cos(line.azimuth) + x;
            up = radius * Math.sin(line.azimuth) + y;
            forward = distance * cosAngle;
        }
        line.yaw = camera.yaw;
        line.pitch = settings.yawOnly ? 0 : camera.pitch;
        double yaw = Math.toRadians(line.yaw), pitch = Math.toRadians(line.pitch);
        double horizontal = forward * Math.cos(pitch) + up * Math.sin(pitch);
        line.x = camera.eyeX - horizontal * Math.sin(yaw) - right * Math.cos(yaw);
        line.y = camera.eyeY - forward * Math.sin(pitch) + up * Math.cos(pitch);
        line.z = camera.eyeZ + horizontal * Math.cos(yaw) - right * Math.sin(yaw);
    }

    private List<String> wrap(String text, double maxWidth) {
        List<String> result = new ArrayList<String>(); StringBuilder line = new StringBuilder(); int space = -1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i); line.append(c); if (c == ' ') space = line.length() - 1;
            if (metrics.width(line.toString()) <= maxWidth || line.length() <= 1) continue;
            if (space > 0) {
                result.add(line.substring(0, space).trim()); String rest = line.substring(space + 1); line.setLength(0); line.append(rest);
            } else {
                result.add(line.substring(0, line.length() - 1).trim()); line.setLength(0); line.append(c);
            }
            space = -1;
        }
        if (!line.toString().trim().isEmpty()) result.add(line.toString().trim());
        result.removeIf(String::isEmpty); return result;
    }

    private final class FrameBuilder {
        final List<Text> visible = new ArrayList<>();
        final HudConfig.Module module;
        final HudConfig.WorldLyrics settings;
        final Camera camera;
        final LyricLayout layout;
        final long now;
        final double k, scale, maxScale, shake, brightness;

        FrameBuilder(HudConfig.Module module, Camera camera, long now, double dt, double pulse, double brightness) {
            this.module = module;
            this.settings = module.world;
            this.camera = camera;
            this.now = now;
            this.brightness = brightness;
            layout = multi ? new LyricLayout(camera, visible) : null;
            k = 1 - Math.exp(-dt / .12);
            // Multi has a fixed world size, so nearby phrases look larger than distant ones.
            double base = module.scale * (multi ? .025 : .03 / 6.5);
            double peak = MAX_PULSE * settings.beatStrength;
            boolean beatScale = "Scale".equals(settings.beatMode);
            scale = base * (beatScale ? 1 + pulse : 1);
            maxScale = base * (beatScale ? 1 + peak : 1);
            shake = "Shake".equals(settings.beatMode) ? peak * 10 : 0;
        }

        void addActive() {
            for (Floating line : active) add(line, true, line.opacity(now), 0);
        }

        void add(Floating line, boolean current, double alpha, double lift) {
            if ((settings.blockOcclusion || multi) && line.retryAt != 0) {
                if (!current || now < line.retryAt) return;
                line.distance = Double.NaN;
            }
            line.retryAt = 0;
            boolean anchored = multi && !Double.isNaN(line.distance);
            boolean fixed = settings.spread == 0 && settings.minDistance == settings.maxDistance
                    && settings.minOffsetX == settings.maxOffsetX && settings.minOffsetY == settings.maxOffsetY;
            int attempts = multi ? MULTI_ATTEMPTS : PLACEMENT_ATTEMPTS;
            if (!current || anchored || fixed) attempts = 1;
            for (int i = 0; i < attempts; i++) {
                if (i > 0) line.resample(random);
                if (current) place(line, settings, camera);
                // Prefer gaps between old phrases. In a crowded view, make room for the new line.
                boolean replaceOld = current && (attempts == 1 || i >= attempts * 2 / 3);
                Text text = frame(line, alpha, lift, replaceOld);
                if (text != null) {
                    visible.add(text);
                    return;
                }
            }
            // A passing camera can briefly align two anchored phrases. Don't teleport either one.
            if (current && !anchored) line.retryAt = now + 200_000_000L;
        }

        private Text frame(Floating line, double alpha, double lift, boolean replaceOld) {
            double scale = this.scale * (multi ? 1 : line.distance);
            if (settings.stayOnScreen) follow(line, camera, scale, k, module.translation, settings.yawOnly);
            double rx = line.x - camera.x, ry = settings.yawOnly ? 0 : line.y - camera.y, rz = line.z - camera.z;
            double len = Math.sqrt(rx * rx + ry * ry + rz * rz), minD = line.distance * .6;
            if (settings.keepAway && len >= .0001 && len <= minD) {
                double push = minD / len; rx *= push; ry *= push; rz *= push;
                line.x = camera.x + rx;
                if (!settings.yawOnly) line.y = camera.y + ry;
                line.z = camera.z + rz;
            }
            double yaw = line.yaw, pitch = line.pitch;
            if (settings.facePlayer && len > .0001) {
                yaw = Math.toDegrees(Math.atan2(-rx, rz)); pitch = Math.toDegrees(Math.atan2(-ry, Math.sqrt(rx * rx + rz * rz)));
            }
            // Apply after facing and following so the placement check and both render passes agree.
            if (settings.yawOnly) pitch = 0;
            if ((multi || settings.blockOcclusion && camera.space != null)
                    && !fits(line, yaw, pitch, lift, replaceOld)) return null;
            return new Text(line.x, line.y + lift, line.z, yaw, pitch, scale,
                    glyphs(line, (long) songMillis - line.startMs, alpha * module.opacity, brightness, module, now));
        }

        private boolean fits(Floating line, double yaw, double pitch, double lift, boolean replaceOld) {
            // Reserve the entire line before the first glyph appears, including peak animation excursions.
            double maxScale = this.maxScale * (multi ? 1 : line.distance);
            double margin = 2 + (settings.wordPop ? 4 : 0) + (settings.wiggle ? 4 * settings.wiggleAmount : 0);
            double width = line.halfWidth + margin;
            double above = line.halfHeight + margin;
            double below = above + (!multi && !settings.wordPop && "None".equals(module.scrollEffect) ? 5 : 0);
            if ("SlideIn".equals(module.scrollEffect)) width += SLIDE_DISTANCE;
            if (module.translation && !line.translation.isEmpty()) {
                width = Math.max(width, line.translationHalfWidth + 2);
                below = Math.max(below, line.halfHeight + line.translationHeight + 2);
            }
            width = (width + shake) * maxScale;
            above = (above + shake) * maxScale;
            below = (below + shake) * maxScale;
            if (settings.blockOcclusion && camera.space != null
                    && !camera.space.isFree(line.x, line.y + lift, line.z, yaw, pitch, width, above, below)) return false;
            return layout == null || layout.reserve(line.x, line.y + lift, line.z, yaw, pitch, width, above, below, replaceOld);
        }
    }

    private List<Glyph> glyphs(Floating floating, long elapsed, double alpha, double brightness, HudConfig.Module module, long now) {
        HudConfig.WorldLyrics settings = module.world;
        List<String> lines = floating.lines; List<Glyph> result = new ArrayList<Glyph>();
        boolean pop = settings.wordPop && floating.cues.length > 0;
        boolean effect = !"None".equals(module.scrollEffect) && floating.cues.length > 0;
        int total = 0; for (String line : lines) total += line.length(); total = Math.max(total, 1);
        int k = 0, n = 0, seed = lines.hashCode(); double y = -lines.size() * 11.0 / 2;
        long animationFrame = (long) (now / 1e9 * Math.max(1, (int) settings.wiggleFps));
        boolean wiggle = settings.wiggle && settings.wiggleAmount > .001;
        for (String line : lines) {
            double x = -metrics.width(line) / 2;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                double width = metrics.width(String.valueOf(c));
                if (Character.isWhitespace(c)) { x += width; k++; continue; }
                double a = alpha, sx = x, sy = y, popScale = 1, highlight = 1;
                Sweep sweep = null;
                if (multi && !effect) {
                    // All phrases write on in parallel, regardless of their word timestamps.
                    double since = elapsed - floating.delayMs - k / (double) total * floating.revealMs;
                    double t = clamp(since / 130, 0, 1);
                    a *= t * t * (3 - 2 * t);
                    if (pop) popScale += .35 * (1 - t);
                } else if (effect || pop) {
                    var cue = floating.cues[Math.min(n++, floating.cues.length - 1)];
                    double since = elapsed - (effect ? cue.start() : cue.popAt());
                    if (pop && since >= 0) {
                        double back = Math.max(0, 1 - since / 160);
                        popScale += .55 * back * back;
                    }
                    if (!effect) {
                        a *= clamp(since * 3 / 160, 0, 1);
                    } else {
                        double progress = clamp(since / cue.duration(), 0, 1);
                        String direction = settings.scrollDirection;
                        if ("SlideIn".equals(module.scrollEffect)) {
                            a *= Math.min(1, progress * 1.25);
                            double travel = SLIDE_DISTANCE * Math.pow(1 - progress, 3);
                            sx += "Left".equals(direction) ? travel : -travel;
                        } else if (progress <= 0) {
                            highlight = 0;
                        } else if (progress < 1) {
                            sweep = highlight(cue, progress, direction, "FadeIn".equals(module.scrollEffect));
                            if (sweep.startAlpha == sweep.endAlpha) {
                                highlight = sweep.startAlpha;
                                sweep = null;
                            }
                        }
                    }
                } else {
                    double appear = k / (double) total * floating.revealMs;
                    double t = clamp((elapsed - appear) / 180, 0, 1); t = t * t * (3 - 2 * t);
                    a = t * alpha; sy += (1 - t) * 5;
                }
                if (a > .02) {
                    double amt = settings.wiggleAmount;
                    double rot = wiggle ? hash(k, animationFrame, 1, seed) * 9 * amt : 0;
                    double dx = wiggle ? hash(k, animationFrame, 2, seed) * .8 * amt : 0;
                    double dy = wiggle ? hash(k, animationFrame, 3, seed) * 1.6 * amt : 0;
                    double sc = (wiggle ? 1 + hash(k, animationFrame, 4, seed) * .12 * amt : 1) * popScale;
                    int color = settings.rainbow ? rainbow(k, total, now) : module.color;
                    result.add(new Glyph(c, sx, sy, width, a * textAlpha(highlight), a * highlight,
                            rot, sc, dx, dy, 1, dim(color, brightness), sweep));
                }
                x += width; k++;
            }
            y += 11;
        }
        if (module.translation) addTranslation(result, floating, elapsed - floating.delayMs, alpha, !effect, dim(0xffffffff, brightness));
        return result;
    }

    private static int dim(int color, double brightness) {
        if (brightness >= 1) return color;
        int r = (int) Math.round((color >> 16 & 255) * brightness);
        int g = (int) Math.round((color >> 8 & 255) * brightness);
        int b = (int) Math.round((color & 255) * brightness);
        return (color & 0xff000000) | r << 16 | g << 8 | b;
    }

    private static Sweep highlight(WorldLyricTimeline.Cue cue, double progress, String direction, boolean fade) {
        double from = cue.from(), to = cue.to();
        if ("Left".equals(direction)) {
            from = 1 - cue.to(); to = 1 - cue.from();
        }
        if (fade) {
            double front = Math.min(1, progress * 1.25) * 2;
            return new Sweep(direction, 0, clamp(front - from, 0, 1), clamp(front - to, 0, 1));
        }
        double cut = clamp((progress - from) / (to - from), 0, 1);
        return new Sweep(direction, cut, cut > 0 ? 1 : 0, cut < 1 ? 0 : 1);
    }

    // Only the foreground has a dim base. Bloom uses the raw 0..1 singing progress.
    private static double textAlpha(double highlight) {
        return INACTIVE_ALPHA + (1 - INACTIVE_ALPHA) * highlight;
    }

    private void addTranslation(List<Glyph> result, Floating floating, long elapsed, double alpha, boolean glow, int color) {
        double appear = clamp(elapsed / 400.0, 0, 1);
        double opacity = alpha * appear * appear * (3 - 2 * appear) * .75;
        if (opacity <= .02) return;
        double y = floating.lines.size() * 11.0 / 2 + 2;
        for (String row : floating.translation) {
            double x = -metrics.width(row) * TRANSLATION_SCALE / 2;
            for (int i = 0; i < row.length(); i++) {
                char c = row.charAt(i);
                double width = metrics.width(String.valueOf(c)) * TRANSLATION_SCALE;
                // The translation has no word timing. A full glowing row would light up unsung words.
                if (!Character.isWhitespace(c)) result.add(new Glyph(c, x, y, width, opacity, glow ? opacity : 0,
                        0, 1, 0, 0, TRANSLATION_SCALE, color, null));
                x += width;
            }
            y += 11 * TRANSLATION_SCALE;
        }
    }

    private static int rainbow(int index, int total, long now) {
        double phase = now / 1e9 * .08 % 1;
        float hue = (float) (index / (double) Math.max(1, total - 1) * .6 + phase);
        return java.awt.Color.HSBtoRGB(hue, .55f, 1);
    }

    private void follow(Floating line, Camera camera, double scale, double k, boolean translation, boolean yawOnly) {
        double rx = line.x - camera.x, ry = yawOnly ? 0 : line.y - camera.y, rz = line.z - camera.z;
        double len = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (len < .0001 || line.lines.isEmpty()) return;
        double verticalHalf = camera.verticalFov / 2;
        double horizontalHalf = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(verticalHalf)) * camera.aspect));
        double width = translation ? Math.max(line.halfWidth, line.translationHalfWidth) : line.halfWidth;
        double height = line.halfHeight + (translation ? line.translationHeight : 0);
        double halfWidth = Math.toDegrees(Math.atan2(width * scale, len));
        double halfHeight = Math.toDegrees(Math.atan2(height * scale, len));
        double hLimit = Math.max(0, horizontalHalf - halfWidth - 2), vLimit = Math.max(0, verticalHalf - halfHeight - 2);
        double yaw = Math.toDegrees(Math.atan2(-rx, rz)), pitch = Math.toDegrees(Math.asin(clamp(-ry / len, -1, 1)));
        double dYaw = wrapDegrees(yaw - camera.yaw), dPitch = yawOnly ? 0 : pitch - camera.pitch;
        double tYaw = clamp(dYaw, -hLimit, hLimit), tPitch = clamp(dPitch, -vLimit, vLimit);
        if (tYaw == dYaw && tPitch == dPitch) return;
        double newYaw = camera.yaw + dYaw + (tYaw - dYaw) * k;
        double newPitch = yawOnly ? pitch : clamp(pitch + (tPitch - dPitch) * k, -89, 89);
        double yr = Math.toRadians(newYaw), pr = Math.toRadians(newPitch);
        line.x = camera.x - Math.sin(yr) * Math.cos(pr) * len;
        if (!yawOnly) line.y = camera.y - Math.sin(pr) * len;
        line.z = camera.z + Math.cos(yr) * Math.cos(pr) * len;
        line.yaw += wrapDegrees(newYaw - yaw); line.pitch = clamp(line.pitch + newPitch - pitch, -90, 90);
    }

    private static double hash(int k, long frame, int salt, int seed) {
        int h = k * 73856093 ^ (int) (frame * 19349663L) ^ salt * 83492791 ^ seed;
        h ^= h >>> 13; h *= 1540483477; h ^= h >>> 15; return (h & 0xffff) / 32767.5 - 1;
    }
    private static double clamp(double value, double min, double max) { return Math.max(min, Math.min(max, value)); }
    private static double wrapDegrees(double degrees) { double d = degrees % 360; if (d >= 180) d -= 360; if (d < -180) d += 360; return d; }

    public static final class Camera {
        public double x, y, z, eyeX, eyeY, eyeZ, yaw, pitch, verticalFov = 70, aspect = 16.0 / 9;
        public Object worldIdentity;
        public Space space;
    }
    public static final class Frame {
        public final long songMillis; public final List<Text> texts;
        public final double shakeX, shakeY;
        Frame(long songMillis, List<Text> texts) { this(songMillis, texts, 0, 0); }
        Frame(long songMillis, List<Text> texts, double shakeX, double shakeY) {
            this.songMillis = songMillis; this.texts = Collections.unmodifiableList(texts);
            this.shakeX = shakeX; this.shakeY = shakeY;
        }
    }
    public static final class Text {
        public final double x, y, z, yaw, pitch, scale; public final List<Glyph> glyphs;
        Text(double x, double y, double z, double yaw, double pitch, double scale, List<Glyph> glyphs) {
            this.x = x; this.y = y; this.z = z; this.yaw = yaw; this.pitch = pitch; this.scale = scale;
            this.glyphs = Collections.unmodifiableList(glyphs);
        }
    }
    /** A positive cut splits the quad. A zero cut interpolates alpha between opposite edges. */
    public record Sweep(String direction, double cut, double startAlpha, double endAlpha) {
        public Sweep withTextBase() {
            return new Sweep(direction, cut, textAlpha(startAlpha), textAlpha(endAlpha));
        }
    }
    public static final class Glyph {
        public final char character; public final double x, y, width, alpha, glowAlpha, rotation, scale, dx, dy;
        public final double fontScale;
        public final int color;
        public final Sweep sweep;
        Glyph(char character, double x, double y, double width, double alpha, double glowAlpha, double rotation, double scale, double dx, double dy,
              double fontScale, int color, Sweep sweep) {
            this.character = character; this.x = x; this.y = y; this.width = width; this.alpha = alpha; this.glowAlpha = glowAlpha;
            this.rotation = rotation; this.scale = scale; this.dx = dx; this.dy = dy;
            this.fontScale = fontScale; this.color = color; this.sweep = sweep;
        }
    }
    private static final class Floating {
        final List<String> lines, translation; final long startMs, revealMs; final WorldLyricTimeline.Cue[] cues;
        final double halfWidth, halfHeight, translationHalfWidth, translationHeight;
        double distanceSample, xSample, ySample, coneSample, azimuth;
        boolean yawOnly;
        double distance, offsetX, offsetY, spread;
        double x, y, z, yaw, pitch; long delayMs, fadeAt, retryAt, resumedAt = Long.MIN_VALUE;
        Floating(List<String> lines, List<String> translation, long startMs, long revealMs, WorldLyricTimeline.Cue[] cues, Metrics metrics, Random random) {
            this.lines = lines; this.startMs = startMs; this.revealMs = revealMs; this.cues = cues;
            this.translation = translation;
            halfWidth = lines.stream().mapToDouble(metrics::width).max().orElse(0) / 2;
            halfHeight = lines.size() * 11.0 / 2;
            translationHalfWidth = translation.stream().mapToDouble(metrics::width).max().orElse(0) * TRANSLATION_SCALE / 2;
            translationHeight = translation.isEmpty() ? 0 : 2 + translation.size() * 11 * TRANSLATION_SCALE;
            resample(random);
        }
        void resample(Random random) {
            distance = Double.NaN;
            distanceSample = random.nextDouble(); xSample = random.nextDouble(); ySample = random.nextDouble();
            coneSample = random.nextDouble(); azimuth = random.nextDouble() * Math.PI * 2;
        }
        double opacity(long now) {
            return resumedAt == Long.MIN_VALUE ? 1 : clamp((now - resumedAt) / 3e8, 0, 1);
        }
    }
}
