package cn.omix.module.value.impl;

import lombok.Getter;

import java.math.BigDecimal;
import java.util.function.Supplier;

/** An inclusive interval. The two selected endpoints may coincide. */
public final class RangeValue extends SliderValue {
    @Getter private final float defaultLower;
    @Getter private final float defaultUpper;
    @Getter private String legacyName;
    private final BigDecimal origin;
    private final BigDecimal step;
    private float lower;
    private float upper;

    public RangeValue(String name, double lower, double upper, double min, double max, double inc) {
        this(name, lower, upper, min, max, inc, () -> true);
    }

    public RangeValue(String name, double lower, double upper, double min, double max, double inc, Supplier<Boolean> visible) {
        super(name, (float) min, (float) max, (float) inc, visible);
        if (!Float.isFinite(getMin()) || !Float.isFinite(getMax()) || getMin() > getMax()
                || !Float.isFinite(getInc()) || getInc() <= 0) {
            throw new IllegalArgumentException("Invalid range bounds or step");
        }
        origin = new BigDecimal(Float.toString(getMin()));
        step = new BigDecimal(Float.toString(getInc()));
        setValue(lower, upper);
        defaultLower = this.lower;
        defaultUpper = this.upper;
    }

    /** Opt into migrating a previous pair of scalar settings with this base name. */
    public RangeValue migrateFrom(String name) {
        legacyName = name;
        return this;
    }

    @Override public float getLower() { return lower; }
    @Override public float getUpper() { return upper; }

    public void setValue(double first, double second) {
        float a = snap(first);
        float b = snap(second);
        lower = Math.min(a, b);
        upper = Math.max(a, b);
    }

    public void setLower(double value) { lower = Math.min(snap(value), upper); }
    public void setUpper(double value) { upper = Math.max(snap(value), lower); }

    @Override
    public Thumb pickThumb(double fraction) {
        // When both handles coincide, keep one end fixed and open in either direction.
        if (lower == upper) {
            float anchor = lower;
            return value -> setValue(anchor, value);
        }
        return fraction < (lowerFraction() + upperFraction()) / 2 ? this::setLower : this::setUpper;
    }

    private float snap(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Expected a finite endpoint");
        if (value <= getMin()) return getMin();
        if (value >= getMax()) return getMax();
        long ticks = Math.round((value - origin.doubleValue()) / step.doubleValue());
        return Math.clamp(origin.add(step.multiply(BigDecimal.valueOf(ticks))).floatValue(), getMin(), getMax());
    }

    public String display() {
        return format(lower) + " ~ " + format(upper);
    }

    private static String format(float value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Float.toString(value);
    }
}
