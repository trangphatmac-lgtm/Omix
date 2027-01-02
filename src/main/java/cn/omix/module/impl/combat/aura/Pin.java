package cn.omix.module.impl.combat.aura;

/** Pin IDs are stable in saved graphs. A direction belongs to a socket, not to its label. */
public enum Pin {
    YES("True", Type.NUMBER), NO("False", Type.NUMBER), WHEN("If", Type.NUMBER, true),
    CANDIDATES("Candidates", Type.LIST), RANKED("Ranked", Type.LIST),
    RANK_A("List A", Type.LIST), RANK_B("List B", Type.LIST),
    TARGET("Target", Type.ENTITY),
    POINT("Point", Type.POINT), POINT_A("Point A", Type.POINT), POINT_B("Point B", Type.POINT),
    AIM("Goal", Type.AIM), SUBJECT("Subject", Type.SUBJECT),
    ROTATION("Rotation", Type.ANGLES), ROT_A("Angle A", Type.ANGLES), ROT_B("Angle B", Type.ANGLES),
    RAW("Raw", Type.ANGLES),
    VALUE("Value", Type.NUMBER), INVERSE("1 - x", Type.NUMBER), CHARGE("Charge", Type.NUMBER),
    WEIGHT("Weight", Type.NUMBER, true),

    // Optional settings sockets. Only a compatible part can supply these.
    RESPONSE("Response"), MINIMA("Minimums"), STEPS("Steps"), DELTAS("Changes"), OUTLIERS("Outliers"),
    N2_LEAD("Prediction"), N2_CORRECT("Correction"), N2_CURVE("Curve"), N2_POINT("Aim point"),
    N2_OFFSET("Offsets"), N2_JITTER("Recording"),
    MOTION("Motion", Type.MOTION, true), FORECAST("Forecast", Type.FORECAST, true),
    SOURCES("Sources", Type.SOURCES, true), AXES("Axes", Type.AXES, true),
    SOURCE_A("Group A", Type.SOURCES, true), SOURCE_B("Group B", Type.SOURCES, true),
    SOURCE_C("Group C", Type.SOURCES, true), SOURCE_D("Group D", Type.SOURCES, true),
    SURFACE("Surface"), BUFFER("Buffer"), ENVELOPE("Envelope"), REAIM("Reaim"),
    LAYERS("Layers", Type.LAYERS, true),
    AIM_SPEED("Aim speed", Type.LAYERS, true), INITIAL_SPEED("Initial", Type.LAYERS, true),
    LARGE_SPEED("Large", Type.LAYERS, true), PRE_DECEL("Pre decel", Type.LAYERS, true),
    POST_DECEL("Post decel", Type.LAYERS, true), FAST_DECEL("Fast decel", Type.LAYERS, true),
    DISTURBANCE("Disturbance", Type.LAYERS, true), MISS("Miss", Type.LAYERS, true),
    OFFSET_LAYERS("Offset", Type.LAYERS, true), STRENGTH("Strength", Type.LAYERS, true),
    RADIUS("Radius", Type.LAYERS, true), ANGLE_RATE("Angle rate", Type.LAYERS, true),
    CENTER_VARIANCE("Center", Type.LAYERS, true), VARIANCE("Variance", Type.LAYERS, true),
    X_VARIANCE("X variance", Type.LAYERS, true), Z_VARIANCE("Z variance", Type.LAYERS, true);

    public enum Type { LIST, ENTITY, POINT, ANGLES, NUMBER, AIM, SUBJECT, PART, MOTION, FORECAST, SOURCES, AXES, LAYERS }

    public final String label;
    public final Type type;
    public final boolean optional;

    Pin(String label) { this(label, Type.PART, true); }

    Pin(String label, Type type) {
        this(label, type, false);
    }

    Pin(String label, Type type, boolean optional) {
        this.label = label;
        this.type = type;
        this.optional = optional;
    }

    /** A layer socket is aligned to this control in the expanded card. */
    public String channel() {
        if (type != Type.LAYERS || this == LAYERS) return null;
        return switch (this) {
            case INITIAL_SPEED -> "Initial speed";
            case LARGE_SPEED -> "Large speed";
            case MISS -> "Miss strength";
            case CENTER_VARIANCE -> "Center variance";
            default -> label;
        };
    }

    public boolean component() {
        return switch (type) {
            case PART, MOTION, FORECAST, SOURCES, AXES, LAYERS -> true;
            default -> false;
        };
    }

    public boolean accepts(Pin output) {
        if (type == Type.PART) return this == output;
        return type == output.type
                || (type == Type.AIM || type == Type.SUBJECT) && (output.type == Type.POINT || output.type == Type.ANGLES)
                || type == Type.SUBJECT && output.type == Type.ENTITY;
    }
}
