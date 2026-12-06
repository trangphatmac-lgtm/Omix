package cn.omix.music;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.toast.NowPlayingToast;
import net.minecraft.client.toast.ToastManager;
import net.minecraft.client.util.ColorLerper;
import net.minecraft.text.Text;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Identifier;

/** Supplies Tritium's track label to the vanilla music toast's position and lifecycle. */
final class TritiumNowPlayingToast extends NowPlayingToast {
    private static final Identifier BACKGROUND = Identifier.ofVanilla("toast/now_playing");
    private static final Identifier MUSIC_NOTES = Identifier.ofVanilla("icon/music_notes");
    private static final int MARGIN = 7;
    private static final int ICON_SIZE = 16;
    private static final int TEXT_X = MARGIN * 2 + ICON_SIZE;

    private Text label;
    private int width;
    private boolean preview;
    private boolean restartTimer;
    private long shownAt;

    static void show(ToastManager manager, String message, boolean preview) {
        var toast = manager.getToast(TritiumNowPlayingToast.class, TYPE);
        boolean queued = toast == null;
        if (queued) toast = new TritiumNowPlayingToast();
        toast.setTrack(manager, message, preview);
        if (queued) manager.add(toast);
    }

    private void setTrack(ToastManager manager, String message, boolean preview) {
        var client = manager.getClient();
        var font = client.textRenderer;
        int available = Math.max(0, client.getWindow().getScaledWidth() - TEXT_X - MARGIN);
        label = Text.literal(font.getWidth(message) <= available ? message
                : font.trimToWidth(message, Math.max(0, available - font.getWidth("…"))) + "…");
        width = TEXT_X + font.getWidth(label) + MARGIN;
        this.preview = preview;
        restartTimer = true;
        show(client.options);
    }

    boolean isPreview() { return preview; }

    void dismiss() {
        onFinishedRendering();
        setVisibility(Visibility.HIDE);
    }

    @Override
    public void update(ToastManager manager, long time) {
        if (restartTimer) {
            restartTimer = false;
            shownAt = time;
        }
        super.update(manager, Math.max(0, time - shownAt));
    }

    @Override
    public void draw(DrawContext context, TextRenderer textRenderer, long time) {
        if (net.minecraft.client.MinecraftClient.getInstance().currentScreen instanceof GameMenuScreen) return;
        context.drawGuiTexture(RenderPipelines.GUI_TEXTURED, BACKGROUND, 0, 0, getWidth(), getHeight());
        int color = ColorLerper.lerpColor(ColorLerper.Type.MUSIC_NOTE, Math.max(0, time - shownAt) / 25);
        context.drawGuiTexture(RenderPipelines.GUI_TEXTURED, MUSIC_NOTES, MARGIN, MARGIN, ICON_SIZE, ICON_SIZE, color);
        context.drawTextWithShadow(textRenderer, label, TEXT_X, (getHeight() - textRenderer.fontHeight) / 2 + 1,
                DyeColor.LIGHT_GRAY.getSignColor());
    }

    @Override
    public int getWidth() { return width; }
}
