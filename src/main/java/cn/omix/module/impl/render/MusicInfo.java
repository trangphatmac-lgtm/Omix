package cn.omix.module.impl.render;

import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.NumberValue;
import tritium.minecraft.protocol.HudConfig;

public final class MusicInfo extends Module {
    public static final double DEFAULT_WIDTH = 230.0;
    public static final double DEFAULT_HEIGHT = 56.0;

    private final NumberValue scale = new NumberValue("Scale", 1.0F, 0.5F, 2.0F, 0.05F);
    private final NumberValue opacity = new NumberValue("Opacity", 1.0F, 0.05F, 1.0F, 0.05F);
    private final BoolValue artistLyric = new BoolValue("Artist Lyric", false);
    private final NumberValue positionX = new NumberValue("Position X", 0.02F, 0.0F, 1.0F, 0.0001F, () -> false);
    private final NumberValue positionY = new NumberValue("Position Y", 0.03F, 0.0F, 1.0F, 0.0001F, () -> false);

    public MusicInfo() {
        super("MusicInfo", Category.Render);
    }

    public HudConfig.Module toHudModule() {
        HudConfig.Module module = new HudConfig.Module("musicInfo", positionX.getValue(), positionY.getValue(), DEFAULT_WIDTH, DEFAULT_HEIGHT);
        module.enabled = isEnabled();
        module.scale = scale.getValue();
        module.opacity = opacity.getValue();
        module.artistLyric = artistLyric.getValue();
        module.normalize();
        return module;
    }

    public void setPosition(double x, double y) {
        positionX.setValue(HudConfig.clamp(x, 0.0, 1.0));
        positionY.setValue(HudConfig.clamp(y, 0.0, 1.0));
    }
}
