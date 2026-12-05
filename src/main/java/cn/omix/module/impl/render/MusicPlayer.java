package cn.omix.module.impl.render;

import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.music.TritiumMusic;

public final class MusicPlayer extends Module {
    private final ModeValue screenMode = new ModeValue("Screen Mode", "Half Screen", "Half Screen", "Fullscreen");

    public MusicPlayer() {
        super("MusicPlayer", Category.Render);
    }

    @Override
    public void onEnable() {
        TritiumMusic.open(screenMode.is("Fullscreen"));
        toggle();
    }
}
