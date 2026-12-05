package cn.omix.music;

import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

final class MusicHudEditor extends Screen {
    private final MusicGameHud hud;
    private final Screen parent;

    MusicHudEditor(MusicGameHud hud, Screen parent) {
        super(Text.literal("Tritium Music HUD"));
        this.hud = hud;
        this.parent = parent;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, width, height, 0x4D000000);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        hud.move(mouseX, mouseY, width, height);
        hud.render(context, true);
        context.drawCenteredTextWithShadow(textRenderer, Text.literal(hud.editorHint()), width / 2, 8, -1);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        return hud.mouse(click.x(), click.y(), click.button(), true, 0, width, height);
    }

    @Override
    public boolean mouseReleased(Click click) {
        return hud.mouse(click.x(), click.y(), click.button(), false, 0, width, height);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return hud.mouse(x, y, -1, false, (int) Math.signum(vertical), width, height);
    }

    @Override
    public void removed() { hud.closeEditor(); }

    @Override
    public void close() { client.setScreen(parent); }

    @Override
    public boolean shouldPause() { return false; }
}
