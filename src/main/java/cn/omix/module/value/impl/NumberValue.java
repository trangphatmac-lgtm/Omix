package cn.omix.module.value.impl;

import lombok.Getter;
import net.minecraft.util.math.MathHelper;

import java.util.function.Supplier;

@Getter
public final class NumberValue extends SliderValue {
    private float value;
    private boolean unlimitedAtMax;
    private String suffix = "";

    public NumberValue withSuffix(String suffix) {
        this.suffix = suffix;
        return this;
    }

    /** Reserve the last slider step for an unlimited value while keeping configs finite. */
    public NumberValue withUnlimitedMax() {
        unlimitedAtMax = true;
        return this;
    }

    public boolean isUnlimited() {
        return unlimitedAtMax && getValue() == getMax();
    }

    public NumberValue(String name, float value, float min, float max, float inc, Supplier<Boolean> visible) {
        super(name, min, max, inc, visible);
        this.value = MathHelper.clamp(value, min, max);
    }

    public NumberValue(String name, float value, float min, float max, float inc) {
        this(name, value, min, max, inc, () -> true);
    }

    public NumberValue(String name, float value, float min, float max) {
        this(name, value, min, max, 1.0F, () -> true);
    }

    public NumberValue(String name, double value, double min, double max, double inc) {
        this(name, (float) value, (float) min, (float) max, (float) inc);
    }

    public NumberValue(String name, double value, double min, double max) {
        this(name, (float) value, (float) min, (float) max, 1.0F);
    }

    @Override
    public float getUpper() { return getValue(); }

    @Override
    public Thumb pickThumb(double fraction) { return this::setValue; }

    public Float getValue() {
        return MathHelper.clamp(this.value, getMin(), getMax());
    }

    public void setValue(float value) {
        this.value = MathHelper.clamp(value, getMin(), getMax());
    }

    public void setValue(double value) {
        this.value = MathHelper.clamp((float) value, getMin(), getMax());
    }
}
