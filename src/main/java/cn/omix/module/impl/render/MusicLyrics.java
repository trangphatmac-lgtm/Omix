package cn.omix.module.impl.render;

import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import tritium.minecraft.protocol.HudConfig;

public final class MusicLyrics extends Module {
    private final NumberValue scale = new NumberValue("Scale", 1.0F, 0.5F, 2.0F, 0.05F);
    private final NumberValue opacity = new NumberValue("Opacity", 1.0F, 0.05F, 1.0F, 0.05F);
    private final NumberValue width = new NumberValue("Width", 450.0F, 100.0F, 1920.0F, 10.0F);
    private final NumberValue height = new NumberValue("Height", 120.0F, 24.0F, 720.0F, 2.0F);
    private final ModeValue scrollEffect = new ModeValue("Scroll Effect", "Scroll", "Scroll", "FadeIn", "SlideIn");
    private final ModeValue align = new ModeValue("Align", "Center", "Left", "Center", "Right");
    private final BoolValue singleLine = new BoolValue("Single Line", false);
    private final BoolValue shadow = new BoolValue("Shadow", false);
    private final BoolValue graceScroll = new BoolValue("Smooth Scroll", true);
    private final NumberValue lyricHeight = new NumberValue("Lyric Height", 20.0F, 14.0F, 50.0F, 0.5F);
    private final BoolValue translation = new BoolValue("Translation", true);
    private final BoolValue romanization = new BoolValue("Romanization", false);
    private final NumberValue positionX = new NumberValue("Position X", 0.5F, 0.0F, 1.0F, 0.0001F, () -> false);
    private final NumberValue positionY = new NumberValue("Position Y", 0.72F, 0.0F, 1.0F, 0.0001F, () -> false);

    public MusicLyrics() {
        super("MusicLyrics", Category.Render);
    }

    public HudConfig.Module toHudModule() {
        HudConfig.Module module = new HudConfig.Module("musicLyrics", positionX.getValue(), positionY.getValue(), width.getValue(), height.getValue());
        module.enabled = isEnabled();
        module.scale = scale.getValue();
        module.opacity = opacity.getValue();
        module.scrollEffect = scrollEffect.getValue();
        module.align = align.getValue();
        module.singleLine = singleLine.getValue();
        module.shadow = shadow.getValue();
        module.graceScroll = graceScroll.getValue();
        module.lyricHeight = lyricHeight.getValue();
        module.translation = translation.getValue();
        module.romanization = romanization.getValue();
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
