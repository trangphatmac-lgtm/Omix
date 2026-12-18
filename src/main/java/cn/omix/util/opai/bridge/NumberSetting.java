package cn.omix.util.opai.bridge;

import cn.omix.module.value.impl.NumberValue;
import cn.omix.module.value.impl.RangeValue;
import cn.omix.module.value.impl.SliderValue;

import java.util.function.Supplier;

public class NumberSetting extends Setting {
    public NumberSetting(NumberValue value) { this((SliderValue) value); }
    public NumberSetting(SliderValue value) { super(value); }

    public NumberSetting(String name, Feature owner, double initial, double min, double max, double step) {
        this(new NumberValue(name, initial, min, max, step));
        register(owner);
    }

    public String display(Supplier<String> formatNumber) {
        return value instanceof SliderValue slider ? slider.display(formatNumber) : formatNumber.get();
    }

    public double m220() { return ((SliderValue) value).getUpper(); }
    public double m218() { return ((SliderValue) value).getMin(); }
    public double m219() { return ((SliderValue) value).getMax(); }
    public double m222() { return ((SliderValue) value).getInc(); }

    public void m223(double next) {
        if (value instanceof RangeValue range) range.setUpper(next);
        else {
            double step = m222();
            ((NumberValue) value).setValue(step > 0 ? m218() + Math.round((next - m218()) / step) * step : next);
        }
    }

    public SliderValue.Thumb pickThumb(double fraction) {
        return value instanceof RangeValue range ? range.pickThumb(fraction) : this::m223;
    }
}
