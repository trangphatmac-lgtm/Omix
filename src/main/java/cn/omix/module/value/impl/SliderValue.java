package cn.omix.module.value.impl;

import cn.omix.module.value.Value;
import lombok.Getter;

import java.util.function.Supplier;

/** Bounds and track positions shared by single and double sliders. */
@Getter
public abstract sealed class SliderValue extends Value permits NumberValue, RangeValue {
    private final float min;
    private final float max;
    private final float inc;

    protected SliderValue(String name, float min, float max, float inc, Supplier<Boolean> visible) {
        super(name, visible);
        this.min = min;
        this.max = max;
        this.inc = inc;
    }

    public float getLower() { return min; }
    public abstract float getUpper();

    public float lowerFraction() { return fraction(getLower()); }
    public float upperFraction() { return fraction(getUpper()); }

    public String display(Supplier<String> formatNumber) {
        if (this instanceof RangeValue range) return range.display();
        if (this instanceof NumberValue number && number.isUnlimited()) return "Unlimited";
        return formatNumber.get();
    }

    public String displayMax(String formattedMax) {
        return this instanceof NumberValue number && number.isUnlimitedAtMax() ? "Unlimited" : formattedMax;
    }

    private float fraction(float value) {
        return max > min ? Math.clamp((value - min) / (max - min), 0, 1) : 0;
    }

    @FunctionalInterface
    public interface Thumb {
        void move(float value);
    }

    public abstract Thumb pickThumb(double fraction);
}
