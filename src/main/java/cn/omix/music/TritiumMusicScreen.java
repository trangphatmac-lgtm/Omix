package cn.omix.music;

import cn.omix.Client;
import cn.omix.module.impl.render.MusicPlayer;
import cn.omix.util.webui.WebPanelLayout;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import tritium.desktop.input.DesktopKeyboard;
import tritium.desktop.input.DesktopMouse;
import tritium.desktop.input.DesktopTextInput;

import static org.lwjgl.glfw.GLFW.GLFW_PRESS;
import static org.lwjgl.glfw.GLFW.GLFW_RELEASE;
import static org.lwjgl.glfw.GLFW.GLFW_REPEAT;

public final class TritiumMusicScreen extends Screen {
    private final TritiumMusicRuntime runtime;
    private final Screen parent;
    private final boolean fullscreen;
    private boolean pointerCaptured;
    private final java.util.Set<Integer> keysDown = new java.util.HashSet<>();

    TritiumMusicScreen(TritiumMusicRuntime runtime, Screen parent, boolean fullscreen) {
        super(Text.literal("Tritium Music"));
        this.runtime = runtime;
        this.parent = parent instanceof ChatScreen ? null : parent;
        this.fullscreen = fullscreen;
    }

    @Override
    protected void init() {
        runtime.showPanel();
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public boolean shouldCloseOnEsc() { return false; }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        if (!fullscreen) context.fill(0, 0, width, height, 0x52000000);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float tickDelta) {
        WebPanelLayout panel = panelLayout();
        updatePointer(panel, mouseX, mouseY);
        if (!runtime.renderPanel(context, panel, fullscreen) && runtime.failed()) {
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("Tritium Music — " + runtime.failureMessage()),
                    width / 2, height / 2, 0xFFFF7777);
        }
        if (runtime.takeCloseRequest()) close();
    }

    @Override
    public void close() {
        client.setScreen(parent);
    }

    public boolean closeOnShortcut(int key) {
        if (key <= 0 || DesktopTextInput.hasFocusedField()) return false;
        MusicPlayer player = Client.instance.getModuleManager().getModule(MusicPlayer.class);
        if (player == null || key != player.getKey()) return false;
        close();
        return true;
    }

    @Override
    public void removed() {
        keysDown.clear();
        pointerCaptured = false;
        runtime.hidePanel();
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (runtime.failed() && input.key() == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            close();
            return true;
        }
        DesktopKeyboard.keyEvent(input.key(), keysDown.add(input.key()) ? GLFW_PRESS : GLFW_REPEAT);
        return true;
    }

    @Override
    public boolean keyReleased(KeyInput input) {
        keysDown.remove(input.key());
        DesktopKeyboard.keyEvent(input.key(), GLFW_RELEASE);
        return true;
    }

    @Override
    public boolean charTyped(CharInput input) {
        if (input.isValidChar()) DesktopKeyboard.characterEvent(input.codepoint());
        return true;
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (updatePointer(panelLayout(), click.x(), click.y())) {
            pointerCaptured = true;
            DesktopMouse.buttonEvent(click.button(), GLFW_PRESS);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(Click click) {
        boolean inside = updatePointer(panelLayout(), click.x(), click.y());
        if (pointerCaptured || inside) DesktopMouse.buttonEvent(click.button(), GLFW_RELEASE);
        pointerCaptured = false;
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (updatePointer(panelLayout(), mouseX, mouseY)) DesktopMouse.scrollEvent(vertical);
        return true;
    }

    private WebPanelLayout panelLayout() {
        if (!fullscreen) return WebPanelLayout.current();
        var window = client.getWindow();
        return new WebPanelLayout(0, 0, Math.max(1, window.getFramebufferWidth()),
                Math.max(1, window.getFramebufferHeight()), 0);
    }

    private boolean updatePointer(WebPanelLayout panel, double guiX, double guiY) {
        var window = client.getWindow();
        double x = guiX * window.getFramebufferWidth() / Math.max(1, width) - panel.x();
        double y = guiY * window.getFramebufferHeight() / Math.max(1, height) - panel.y();
        double density = window.getFramebufferWidth() / (double) Math.max(1, window.getWidth());
        DesktopMouse.updatePosition(x / density, y / density);
        return x >= 0 && y >= 0 && x < panel.width() && y < panel.height();
    }
}
