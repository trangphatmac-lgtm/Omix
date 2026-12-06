package cn.omix.module.impl.render;

import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ColorValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import tritium.minecraft.protocol.HudConfig;

import java.awt.Color;

public final class MusicSpectrum extends Module {
    private final NumberValue scale = new NumberValue("Scale", 1.0F, 0.5F, 2.0F, 0.05F);
    private final NumberValue opacity = new NumberValue("Opacity", 1.0F, 0.05F, 1.0F, 0.05F);
    private final NumberValue width = new NumberValue("Width", 640.0F, 100.0F, 1920.0F, 10.0F);
    private final NumberValue height = new NumberValue("Height", 85.0F, 24.0F, 720.0F, 2.0F);
    private final ModeValue spectrumStyle = new ModeValue("Style", "Rect", "Rect", "Line");
    private final BoolValue compact = new BoolValue("Compact", false);
    private final BoolValue indicator = new BoolValue("Indicator", true);
    private final BoolValue absoluteVolume = new BoolValue("Absolute Volume", true);
    private final NumberValue multiplier = new NumberValue("Multiplier", 1.0F, 0.1F, 3.0F, 0.1F);
    private final ColorValue color = new ColorValue("Color", new Color(125, 125, 125));
    private final NumberValue colorAlpha = new NumberValue("Color Alpha", 200.0F, 0.0F, 255.0F, 1.0F);
    private final NumberValue positionX = new NumberValue("Position X", 0.5F, 0.0F, 1.0F, 0.0001F, () -> false);
    private final NumberValue positionY = new NumberValue("Position Y", 1.0F, 0.0F, 1.0F, 0.0001F, () -> false);

    public MusicSpectrum() {
        super("MusicSpectrum", Category.Render);
    }

    public boolean isAbsoluteVolume() {
        return absoluteVolume.getValue();
    }

    public HudConfig.Module toHudModule() {
        HudConfig.Module module = new HudConfig.Module("musicSpectrum", positionX.getValue(), positionY.getValue(), width.getValue(), height.getValue());
        module.enabled = isEnabled();
        module.scale = scale.getValue();
        module.opacity = opacity.getValue();
        module.spectrumStyle = spectrumStyle.getValue();
        module.compact = compact.getValue();
        module.indicator = indicator.getValue();
        module.absoluteVolume = absoluteVolume.getValue();
        module.multiplier = multiplier.getValue();
        int alpha = Math.clamp(Math.round(colorAlpha.getValue()), 0, 255);
        module.color = (alpha << 24) | (color.getValue().getRGB() & 0xFFFFFF);
        module.normalize();
        return module;
    }

    public void setLayout(double x, double y, double w, double h) {
        width.setValue(HudConfig.clamp(w, 100.0, 1920.0));
        height.setValue(HudConfig.clamp(h, 24.0, 720.0));
        positionX.setValue(HudConfig.clamp(x, 0.0, 1.0));
        positionY.setValue(HudConfig.clamp(y, 0.0, 1.0));
    }
}
