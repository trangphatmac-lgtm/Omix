package cn.omix.module.impl.render;

import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.ui.script.ScriptManagerScreen;

public final class Scripts extends Module {
    private ScriptManagerScreen screen;

    public Scripts() {
        super("Scripts", Category.Render);
    }

    @Override
    public void onEnable() {
        if (screen == null) {
            screen = new ScriptManagerScreen();
        }
        mc.setScreen(screen);
        setEnabled(false);
    }
}
