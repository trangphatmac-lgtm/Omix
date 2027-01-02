package cn.omix.module.impl.combat.aura;

import java.util.List;

import static cn.omix.module.impl.combat.aura.Parameter.*;
import static cn.omix.module.impl.combat.aura.Pin.*;
import static cn.omix.module.impl.combat.aura.NodeKind.Stage.*;
import static cn.omix.module.impl.combat.aura.NodeKind.Signature.*;

/** Catalog shared by the compiler and the node library. */
public enum NodeKind {
    TICK("Aura Tick", SYSTEM, START, "Eligible targets and attack charge at the start of this tick."),
    PRIORITY("Target Priority", SELECTION, RANK, "Sort eligible targets. LivingTime prefers older entities.",
            choice("Priority", "Distance", "Health", "Fov", "LivingTime", "Armor", "ShortAim", "ShortAimSwitch", "Ultimate", "Single"),
            toggle("Reverse", false)),
    SCORE("Score Expression", SELECTION, RANK, "Lower scores win by default. Non-finite scores discard that candidate.",
            expression(), toggle("Higher wins", false)),
    FILTER("Target Filter", SELECTION, FILTER_LIST, "Narrow the incoming list before ranking.",
            number("Yaw FOV", 180, 0, 180), number("Pitch FOV", 180, 0, 180),
            range("Distance", 0, 8, 0, 8), number("Min age", 0, 0, 200), toggle("Visible only", false)),
    LOCK("Target Lock", SELECTION, SELECT, "Keep a valid target until a better one persists, or cycle the ranked list.",
            choice("Mode", "Hold", "Switch", "Single"), range("Delay ticks", 3, 5, 0, 40), number("Margin", 0, 0, 20)),
    RANK_MIX("Rank Mixture", SELECTION, MIX_LIST, "Mix two normalized rankings by entity, optionally requiring both lists.",
            number("Weight B", .5, 0, 1), toggle("Require both", true)),

    BEST("Best Hit Vec", POINTS, PICK, "Closest point to the eyes within the scaled hitbox.",
            number("Horizontal %", 88, 1, 100), number("Vertical %", 85, 1, 100)),
    NEAREST("Nearest Hit Vec", POINTS, PICK, "Project the current look vector onto a scaled hitbox.",
            number("Horizontal %", 85, 1, 100), number("Vertical %", 85, 1, 100), toggle("Keep last goal", false)),
    HEAD("Head", POINTS, PICK, "Target eye position with a vertical offset.", number("Offset Y", 0, -.8, .4)),
    CENTER("Box Point", POINTS, PICK, "Choose a fixed point in normalized hitbox coordinates.",
            number("X", .5, 0, 1), number("Y", .55, 0, 1), number("Z", .5, 0, 1)),
    RANDOM_POINT("Random Point", POINTS, PICK, "Regenerate a point at intervals and interpolate inside the box.",
            range("Interval ticks", 3, 8, 1, 40), number("Blend ticks", 4, 0, 20),
            range("Height", .35, .9, 0, 1), number("Width", .85, 0, 1)),
    ORBIT("Circle Point", POINTS, PICK, "Move in the plane perpendicular to the target direction.",
            range("Radius", .15, .4, 0, .5), range("Degrees / tick", 5, 12, -90, 90), number("Height", .6, 0, 1)),
    FUTURE("Future Pitch", POINTS, PICK, "Find a pitch shared by as many future hitboxes as possible.",
            number("Lookahead", 5, 1, 10), range("Delay ticks", 0, 1, 0, 6), number("Interval noise", .1, 0, 1)),
    RANGE_POINT("Range Based", POINTS, PICK, "Resample pitch on range entry, repeated misses or timeout.",
            range("Distance", 2.9, 3.1, 1, 8), range("Reaim ticks", 15, 30, 1, 80),
            number("Miss ticks", 4, 1, 20), range("Pitch offset", -3, 3, -20, 20)),
    SMART("Smart Aim", POINTS, REFINE, "Keep the supplied point if visible, otherwise sample the visible surface.",
            choice("Fallback", "Nearest", "Dense region"), toggle("Check entities", true), toggle("Require visible", false)),
    DRIFT("Point Pattern", POINTS, REFINE, "Bounded random walk or a timed fixed offset inside the box.",
            choice("Pattern", "Pattern1", "IntaveTest"), number("Radius", .4, 0, 1), number("Step", .1, 0, .5),
            range("Interval ticks", 10, 20, 1, 60)),
    PREDICT("Prediction", POINTS, REFINE, "Lead the supplied point using separate player and target velocities.",
            range("Target ticks", 1, 2, -3, 10), range("Player ticks", 0, 1, -3, 10),
            number("Vertical scale", .5, 0, 2), number("Max lead", 1.5, 0, 5)),
    POINT_MIX("Point Mixture", POINTS, MIX_POINT, "Blend two positions on one target. Different targets use the stronger branch.",
            number("Weight B", .5, 0, 1), toggle("Split height", false), number("Height B", .5, 0, 1)),

    LINEAR("Linear", PATH, PATH_STEP, "ScaffoldX-style proportional turn limits. Goal accepts a point or rotation.",
            range("Yaw speed", 30, 50, 0, 180), range("Pitch speed", 30, 50, 0, 180)),
    ACCELERATION("Acceleration", PATH, PATH_STEP, "Limit changes in velocity on each axis, with braking near the goal.",
            List.of(RESPONSE),
            range("Yaw speed", 35, 55, 0, 180), range("Pitch speed", 30, 50, 0, 180),
            range("Yaw accel", 15, 20, 0, 180), range("Pitch accel", 12, 18, 0, 180),
            toggle("Better acceleration", true)),
    SIGMOID("Sigmoid", PATH, PATH_STEP, "Logistic speed falloff using angular distance, as in ScaffoldX.",
            range("Yaw speed", 60, 80, 0, 180), range("Pitch speed", 45, 65, 0, 180),
            number("Sharpness", 10, 0, 20), number("Half speed", .3, 0, 1)),
    INTERPOLATE("Interpolation", PATH, PATH_STEP, "Ease toward the goal and finish small turns directly.",
            range("Yaw speed", 30, 50, 0, 180), range("Pitch speed", 30, 50, 0, 180), number("Snap below", 10, 0, 30)),
    BEZIER("Bezier", PATH, PATH_STEP, "Follow a curved path with a bounded perpendicular control point.",
            range("Duration", 3, 6, 1, 20), range("Bend", -.25, .25, -1, 1),
            number("Max bend", 10, 0, 90), toggle("Ease out", true)),
    DIRECT("Direct", PATH, PATH_STEP, "Convert a point directly to yaw and pitch."),

    NONE("None", NOISE, MODIFY, "Pass the input rotation through unchanged."),
    BASIC("Basic", NOISE, MODIFY, "Sample independent yaw and pitch offsets.", distribution(), strength()),
    DOUBLED("Doubled", NOISE, MODIFY, "Sum two independently interpolated pairs of random offsets per axis.", distribution(), strength()),
    ONLY_ROTATION("OnlyRotation", NOISE, MODIFY, "Add noise only when the remaining turn exceeds the path speed limits.",
            distribution(), strength(), number("Fallback limit", 30, 0, 180)),
    HYBRID("Hybrid", NOISE, MODIFY, "Shrink a sampled offset until it preserves an existing hit.", distribution(), strength()),
    POLAR_TEST("PolarTest", NOISE, MODIFY, "Choose the shortest step from radial candidates, preferring hits.",
            number("Radius", 20, .1, 20), number("Samples", 1000, 8, 4096), number("Turn threshold", 10, 0, 90)),
    CIRCLE("Circle", NOISE, MODIFY, "Rotate the offset phase and contract the orbit to stay on target.",
            range("Radians / tick", .2, .7, 0, 2), number("Radius", 7, 0, 20), number("Off target radius", 9, 0, 20)),
    ADVANCED("Advanced", NOISE, MODIFY, "Rank radial offsets by hit, change in direction, distance and prior use.",
            List.of(STEPS, DELTAS, OUTLIERS),
            range("Inner radius", 4, 9, 0, 20), number("Samples", 1000, 8, 4096), distribution(),
            toggle("Smart rotate", false), toggle("Reduced rotate", false), number("Reduce chance %", 100, 0, 100)),
    NOISE_1("Noise", NOISE, SOLVER, "Track a moving Bezier point with three velocity steps per tick. Accepts a target, point or rotation.",
            number("Min speed %", 100, 0, 100), number("Dynamic speed %", 100, 0, 100),
            number("Extra speed %", 100, 0, 100), number("Idle aim %", 100, 0, 100), toggle("Test jitter", false),
            number("Jitter", 0, 0, 2)),
    TURBO("Turbo", NOISE, SOLVER, "Predict both trajectories, hold aligned yaw and accelerate toward the lead.",
            range("Target response", 3, 5, 1, 10), range("Player response", 3, 5, 1, 10),
            range("Aim speed", 20, 30, 0, 180), range("Acceleration", 2, 4, 2, 20),
            number("Better acceleration", 0, 0, 1), number("Min lead distance", 1.5, 1, 7), number("Axis jitter", .6, 0, 2)),
    NOISE_2("Noise2", NOISE, SOLVER, "Predict both hitbox edges from recent movement, then steer a Bezier curve in three mouse steps.",
            List.of(N2_LEAD, N2_CORRECT, N2_CURVE, N2_POINT, N2_OFFSET, N2_JITTER),
            number("Aim speed %", 75, 0, 100), number("Pre decel %", 12.5, 0, 100), number("Post decel %", 0, 0, 100)),
    NOISE_3("Noise3", NOISE, SOLVER, "Blend weighted Sources or use the provided angle. Click a settings pin to attach a part.",
            List.of(MOTION, FORECAST, SOURCES, AXES), Noise3Settings.fields("Point selection", "Smart aim")),
    LEGIT_TEST("LegitTest", NOISE, MODIFY, "Use the real camera angles for this branch."),
    AI("AI", NOISE, SOLVER, "Placeholder model. No trained weights loaded. Uses a bounded deterministic fallback.",
            number("Response", .5, 0, 1), number("Max yaw", 35, 0, 180), number("Max pitch", 25, 0, 180)),

    // Parts carry immutable configuration, not a second execution path.
    N3_LAYER("Noise Layer", "One weighted Sinus or Noise layer. Chain Layers to stack them, or share an output across several parameters.",
            LAYERS, List.of(LAYERS), LayerSettings.fields()),
    N3_SPEED("Mouse Speed", "Set normal, initial and large-turn speed. Each interval has a separate layer input.",
            MOTION, List.of(MOTION, AIM_SPEED, INITIAL_SPEED, LARGE_SPEED),
            Noise3Settings.fields("Aim speed", "Initial speed", "Large speed", "Large turn")),
    N3_DECEL("Deceleration", "Shape the three braking phases and the threshold for switching to fast deceleration.",
            MOTION, List.of(MOTION, PRE_DECEL, POST_DECEL, FAST_DECEL),
            Noise3Settings.fields("Pre decel", "Post decel", "Fast decel", "Fast threshold")),
    N3_DISTURBANCE("Disturbance", "Add mouse noise on each substep. An open input uses the three original layers.",
            MOTION, List.of(MOTION, DISTURBANCE),
            Noise3Settings.fields("Disturbance", "Remove near noise %", "Recheck ticks")),
    N3_SMOOTH("Smoothing", "Draw independent smoothing ratios for the two axes.",
            MOTION, List.of(MOTION), Noise3Settings.fields("Additional smoothing", "Yaw smoothing", "Pitch smoothing")),
    N3_RESYNC("Resync", "Control how actual mouse movement catches up to the ideal trajectory.",
            MOTION, List.of(MOTION), Noise3Settings.fields("Resync rate", "Resync on goal %", "Resync recheck ticks", "Resync delay ms")),
    N3_OVERSHOOT("Axis Overshoot", "Choose one axis. Miss has two default layers. Connect a buffer to tune suppression.",
            MOTION, List.of(MOTION, MISS, BUFFER), withAxis(Noise3Settings.localFields("Yaw overshoot ",
                    "Miss strength", "Sharpness", "Apply to speed"))),
    N3_BUFFER("Miss Buffer", "Suppress overshoot when recent errors exceed the threshold.",
            BUFFER, List.of(), Noise3Settings.localFields("Yaw overshoot ", "Buffer size", "Max miss", "Suppress ticks", "Absolute miss")),

    N3_TIMING("Lookahead", "Schedule delayed snapshots and lookahead. Debug draws predicted player and target boxes.",
            FORECAST, List.of(FORECAST), Noise3Settings.fields("Reaction ticks", "Time offset", "Lookahead", "Apply lookahead cap", "Debug prediction")),
    N3_OFFSETS("Time Offsets", "Offset player knowledge, inputs and the two projection times.",
            FORECAST, List.of(FORECAST), Noise3Settings.fields("Knowledge offset", "Input offset", "Target offset", "Player offset")),
    N3_FAILURE("Prediction Error", "Apply a shared clock error or enable independent player and target fail ticks.",
            FORECAST, List.of(FORECAST), Noise3Settings.fields("Prediction fail ticks", "Apply split fail ticks", "Player fail ticks", "Target fail ticks")),
    N3_FILTER("Motion Filter", "Reject diverging trajectories and release silence during fast turns.",
            FORECAST, List.of(FORECAST), Noise3Settings.fields("Filter angle", "Instant filter angle", "Filter time offset",
                    "Yaw fast threshold", "Pitch fast threshold")),

    N3_BOUNDS("Axis Bounds", "Set the angular interval and noise offset shared by the current and predicted axis.",
            AXES, List.of(AXES, OFFSET_LAYERS), withAxis(Noise3Settings.localFields("Yaw ",
                    "Offset", "Constant bounds", "Size", "Out of reach size", "Outside size"))),
    N3_TICKER("Shared Ticker", "Global regeneration and interpolation clock for Randompoint sources.",
            AXES, List.of(AXES), Noise3Settings.localFields("Global ", "Regeneration", "Sync interpolation", "Interpolation")),
    N3_SILENCE("Axis Silence", "Set the global clock or choose an axis. Unsynced axes use their own envelope.",
            AXES, List.of(AXES, ENVELOPE), choice("Axis", "Yaw", "Pitch", "Predicted yaw", "Predicted pitch", "Global"),
            toggle("Silence", true), toggle("Sync silence", false)),
    N3_ENVELOPE("Silence Envelope", "Alternate quiet and active intervals. Connect to Axis Silence.",
            ENVELOPE, List.of(), Noise3Settings.localFields("Global ", "Silent interval", "Loud interval", "Silence strength",
                    "Silence decrease", "Keep ticking", "Silent off target")),

    N3_SOURCES("Join Sources", "Combine up to four groups of point sources. Each mode can occur once per axis.",
            SOURCES, List.of(SOURCE_A, SOURCE_B, SOURCE_C, SOURCE_D)),
    N3_SURFACE("Hit Surface", "Restrict an aim source to visible and hittable rectangles. Limit to hitbox affects pitch.",
            SURFACE, List.of(), Noise3Settings.surface()),
    N3_REAIM("Reaim Timing", "Refresh a Range based source on entry, missed ticks or timeout.",
            REAIM, List.of(), Noise3Settings.reaim()),
    N3_BEST("BestVec", "Closest point in the box, optionally skipping corner cases.", Noise3Settings.Mode.BEST),
    N3_MID("Mid", "Center of the projected angular interval.", Noise3Settings.Mode.MID),
    N3_NEAREST("NearestVec", "Closest angle to the current look direction.", Noise3Settings.Mode.NEAREST),
    N3_GOAL("Nearest Goal", "Closest angle to the previous goal.", Noise3Settings.Mode.GOAL),
    N3_POINT("XZ Point", "Choose a yaw from independent X and Z variance.", Noise3Settings.Mode.POINT, X_VARIANCE, Z_VARIANCE),
    N3_NOISE("Noise Point", "Sample an offset inside the angular interval.", Noise3Settings.Mode.NOISE, VARIANCE),
    N3_FUTURE("Future", "Use predicted pitch after the selected delay.", Noise3Settings.Mode.FUTURE),
    N3_INTERVAL("Future Interval", "Vary pitch inside the common future interval.", Noise3Settings.Mode.INTERVAL, VARIANCE),
    N3_NOOB("Noob", "Account for jumps when choosing the future pitch.", Noise3Settings.Mode.NOOB),
    N3_ESOUND("Esound", "Ease into a locked point with adjustable tolerance.", Noise3Settings.Mode.ESOUND),
    N3_CIRCLE("Circle Source", "Rotate around a varying center. Radius and angular speed accept separate layers.",
            Noise3Settings.Mode.CIRCLE, RADIUS, ANGLE_RATE, CENTER_VARIANCE),
    N3_RANDOM("Randompoint", "Interpolate between random points on a local or shared clock.", Noise3Settings.Mode.RANDOM),
    N3_RANGE("Range Based", "Refresh pitch on entering reach. Reaim Timing controls later updates.", Noise3Settings.Mode.RANGE, REAIM),

    N2_PREDICTION("Prediction Window", "Estimate both hitbox edges from recent motion.", N2_LEAD, List.of(),
            range("Reaction ticks", 2, 4, 0, 6), range("Lookahead", 2, 3, 0, 10), number("Attention", 3, 2, 4),
            range("Prediction error", 0, 0, -1, 1), number("Error smoothing", 0, 0, 1)),
    N2_CORRECTION("Super Correction", "Correct a change of direction after a sampled delay.", N2_CORRECT, List.of(),
            number("Correction %", 100, 0, 100), range("Correction delay", 0, 0, 0, 5), toggle("Extra accuracy", false)),
    N2_BEZIER("Curve Shape", "Tune the Bezier control point, easing and adaptation.", N2_CURVE, List.of(),
            number("Inaccuracy", 0, 0, 20), range("Orthogonal scale", 0, .3, 0, 1), number("Max bend", 10, 0, 90),
            toggle("Ease out", true), toggle("Adapt curve", false)),
    N2_TARGET("Point Tracking", "Choose how Noise2 follows the best pitch and handles out-of-reach targets.", N2_POINT, List.of(),
            number("Aimpoint angle", 60, 1, 180), range("Best pitch mix", 0, 0, 0, 1), range("On target", 1, 1, 0, 1),
            toggle("Hold yaw out of reach", true), toggle("Hold pitch out of reach", true)),
    N2_OFFSETS("Noise2 Offset", "Sample and interpolate independent yaw and pitch offsets.", N2_OFFSET, List.of(),
            range("Yaw offset", 0, 0, -30, 30), range("Pitch offset", 0, 0, -30, 30),
            number("Yaw offset speed %", 0, 0, 100), number("Pitch offset speed %", 0, 0, 100)),
    N2_RECORDING("Mouse Recording", "Paste an Augustus recording and adjust playback.", N2_JITTER, List.of(),
            toggle("Recorded mouse jitter", true), choice("Recorded mode", "TimeMillis", "Ticks"),
            number("Multiplier", 1, 0, 5), number("Air multiplier", .4, 0, 1), recording()),
    ADV_STEPS("Step Limits", "Constrain the individual offsets and step sizes for radial candidates.", STEPS, List.of(),
            number("Min yaw offset", 2, 0, 10), number("Min pitch offset", 2, 0, 10),
            number("Min step", .5, 0, 10), number("Max yaw step", 5, 0, 20), number("Max pitch step", 20, 0, 20)),
    ADV_DELTAS("Angle Changes", "Set allowed yaw and pitch changes and the maximum turn.", DELTAS, List.of(),
            range("Yaw change", .5, 10, 0, 20), range("Pitch change", .5, 10, 0, 20), number("Max turn", 90, 0, 180)),
    ADV_OUTLIERS("Pitch Outliers", "Inject pitch outliers at configurable intervals.", OUTLIERS, List.of(),
            toggle("Pitch outliers", false), range("Outlier degrees", 4, 10, 0, 20), toggle("Avoid repeat outliers", false),
            range("Outlier delay", 15, 20, 1, 40)),
    ACCEL_RESPONSE("Path Response", "Scale acceleration near the target and tune distance and error terms.", RESPONSE, List.of(),
            number("On target scale", .8, 0, 2),
            number("Distance bias", 0, -2, 2), number("Relative error", 0, 0, 1), number("Constant error", 0, 0, 5)),
    FIX_MINIMA("Minimum Turn", "Tune the axis or combined minimum step used in Fix Rotations.", MINIMA, List.of(),
            choice("Min distance", "None", "Separate", "Combined"),
            number("Min yaw", 2.5, 0, 10), number("Min pitch", 2.5, 0, 10), number("Min combined", 2.5, 0, 10)),

    GCD("GCD Fix", POST, MODIFY, "Quantize deltas relative to the last applied rotation using mouse sensitivity.",
            choice("Rounding", "Augustus", "Augustus default", "Nearest", "Truncate"), number("Yaw variance", 0, 0, 3)),
    FIX("Fix Rotations", POST, MODIFY, "Find the first reachable correction toward the chosen point.",
            List.of(MINIMA),
            choice("Mode", "OnlyWhenNeed", "Always", "None"), number("Chance %", 100, 0, 100),
            range("Max reach", 2.96, 2.98, 1, 8), number("Min angle", 90, 0, 180)),
    OFFSET("Rotation Offset", POST, MODIFY, "Smooth, independently sampled yaw and pitch offsets.",
            range("Yaw offset", -1, 1, -30, 30), range("Pitch offset", -.5, .5, -30, 30),
            number("Yaw speed", .12, 0, 1), number("Pitch speed", .08, 0, 1)),
    PITCH_WAVE("Advanced Rots", POST, MODIFY, "Couple pitch to residual yaw with a sine curve.",
            number("Amplitude", 8, 0, 20), number("Frequency", 4, 0, 20), toggle("Only off target", true)),
    OVERSHOOT("Overshoot", POST, MODIFY, "Scale each axis and suppress excess drift using a rolling error window.",
            range("Yaw miss", -.1, .1, -1, 1), range("Pitch miss", -.1, .1, -1, 1),
            number("Buffer size", 10, 2, 30), range("Max miss", 5, 6, .1, 30), number("Suppress ticks", 3, 0, 40)),
    SILENCE("Aim Silence", POST, MODIFY, "Intermittently hold the aim. Independent of camera Silent on Output.",
            range("Active ticks", 3, 5, 1, 40), range("Hold ticks", 1, 2, 1, 20), number("Strength", 1, 0, 1),
            number("Fade", 0, 0, 1), toggle("Allow off target", false)),
    LIMIT("Turn Limits", POST, MODIFY, "Limit movement per tick and optionally freeze inside the hitbox.",
            number("Max yaw", 90, 0, 180), number("Max pitch", 60, 0, 180), toggle("Stop inside", true)),

    MIXTURE("Mixture", UTILITY, MIX_ROTATION, "Blend rotations along the shortest arc. Chain nodes for more branches.",
            choice("Blend", "Weighted", "Per axis", "Closest", "Alternate"), number("Weight B", .5, 0, 1),
            number("Pitch B", .5, 0, 1), number("Period ticks", 5, 1, 40)),
    MEASURE("Target Weight", UTILITY, MEASUREMENT, "Map a target metric to a weight from zero to one.",
            choice("Metric", "Distance", "Health", "Fov", "Speed", "HurtTime", "Armor", "LivingTime"),
            range("Input interval", 1, 4, 0, 200), toggle("Smoothstep", true)),
    WAVE("Oscillator", UTILITY, NUMBER, "Drive a weight or a branch with a periodic control signal.",
            choice("Wave", "Sine", "Triangle", "Square", "Constant"), number("Period ticks", 40, 1, 200),
            range("Output range", 0, 1, 0, 1)),
    BRANCH("Branch", UTILITY, CONDITION, "Output 1 or 0 based on the threshold. Drag either number to an If or Weight input.",
            number("Threshold", .5, 0, 1)),
    OUTPUT("Rotation Output", SYSTEM, END, "Submit one rotation to Omix. Silent keeps the camera free.",
            toggle("Silent", true), choice("Movement fix", "None", "Silent", "Strict"), toggle("Continuous yaw", true),
            choice("Axes", "Both", "Yaw only", "Pitch only"));

    public enum Stage {
        SYSTEM("System"), SELECTION("Target Selection"), POINTS("Aim Point Selection"), PATH("Aim Path"),
        NOISE("Noise"), PARTS("Parts"), POST("Post"), UTILITY("Mix & Logic");
        public final String label;
        Stage(String label) { this.label = label; }
    }

    enum Signature {
        PART(List.of(), List.of()),
        START(List.of(), List.of(CANDIDATES, CHARGE)),
        RANK(List.of(CANDIDATES), List.of(TARGET, RANKED)),
        FILTER_LIST(List.of(CANDIDATES), List.of(RANKED)),
        SELECT(List.of(CANDIDATES), List.of(TARGET)),
        MIX_LIST(List.of(RANK_A, RANK_B, WEIGHT), List.of(TARGET, RANKED)),
        PICK(List.of(TARGET), List.of(POINT)),
        REFINE(List.of(POINT), List.of(POINT)),
        MIX_POINT(List.of(POINT_A, POINT_B, WEIGHT), List.of(POINT)),
        PATH_STEP(List.of(AIM), List.of(ROTATION, RAW)),
        SOLVER(List.of(SUBJECT), List.of(ROTATION, POINT)),
        MODIFY(List.of(ROTATION), List.of(ROTATION)),
        MIX_ROTATION(List.of(ROT_A, ROT_B, WEIGHT), List.of(ROTATION)),
        MEASUREMENT(List.of(TARGET), List.of(VALUE, INVERSE)),
        NUMBER(List.of(), List.of(VALUE, INVERSE)),
        CONDITION(List.of(VALUE), List.of(YES, NO)),
        END(List.of(ROTATION), List.of());

        final List<Pin> in, out;
        Signature(List<Pin> in, List<Pin> out) { this.in = in; this.out = out; }
    }

    public final String title, description;
    public final Stage stage;
    public final List<Pin> inputs, outputs, dataInputs;
    public final List<Parameter> parameters;
    final Signature signature;
    final Noise3Settings.Mode source;

    NodeKind(String title, Stage stage, Signature signature, String description, Parameter... parameters) {
        this(title, stage, signature, description, List.of(), parameters);
    }

    NodeKind(String title, Stage stage, Signature signature, String description, List<Pin> parts, Parameter... parameters) {
        this(title, stage, signature, description, combine(signature.in, parts), signature.out, null, parameters);
    }

    NodeKind(String title, String description, Pin output, List<Pin> inputs, Parameter... parameters) {
        this(title, PARTS, Signature.PART, description, inputs, List.of(output), null, parameters);
    }

    NodeKind(String title, String description, Noise3Settings.Mode source, Pin... layers) {
        this(title, PARTS, Signature.PART, description,
                combine(source.limiter() ? List.of(SOURCES, STRENGTH, SURFACE) : List.of(SOURCES, STRENGTH), List.of(layers)),
                List.of(SOURCES), source, Noise3Settings.point(source));
    }

    NodeKind(String title, Stage stage, Signature signature, String description, List<Pin> inputs, List<Pin> outputs,
             Noise3Settings.Mode source, Parameter... parameters) {
        this.title = title;
        this.description = description;
        this.stage = stage;
        this.signature = signature;
        this.source = source;
        this.dataInputs = inputs;
        this.inputs = signature == Signature.START || signature == Signature.PART ? inputs : combine(inputs, List.of(WHEN));
        this.outputs = outputs;
        if (name().startsWith("N2_") || name().equals("NOISE_2")) {
            for (int i = 0; i < parameters.length; i++) parameters[i] = parameters[i].group("Noise2", -1);
        }
        this.parameters = List.of(parameters);
    }

    private static <T> List<T> combine(List<T> first, List<T> rest) {
        return rest.isEmpty() ? first : java.util.stream.Stream.concat(first.stream(), rest.stream()).toList();
    }

    private static Parameter[] withAxis(Parameter[] fields) {
        return combine(List.of(choice("Axis", "Yaw", "Pitch")), List.of(fields)).toArray(Parameter[]::new);
    }

    public boolean part() { return signature == Signature.PART; }

    public String family() {
        if (!part()) return stage.label;
        return switch (outputs.getFirst()) {
            case MOTION, BUFFER -> "Noise3 / Motion";
            case FORECAST -> "Noise3 / Forecast";
            case AXES, ENVELOPE -> "Noise3 / Axes";
            case SOURCES, SURFACE, REAIM -> "Noise3 / Sources";
            case LAYERS -> "Noise3 / Layers";
            case STEPS, DELTAS, OUTLIERS -> "Advanced";
            case RESPONSE -> "Acceleration";
            case MINIMA -> "Fix Rotations";
            default -> "Noise2";
        };
    }

    private static Parameter distribution() {
        return choice("Random type", "SecureRandom", "Random", "Gaussian", "Intave");
    }

    private static Parameter strength() { return number("Strength", 1.25, .01, 5); }
}
