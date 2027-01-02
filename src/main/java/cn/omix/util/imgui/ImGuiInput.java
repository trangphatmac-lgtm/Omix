package cn.omix.util.imgui;

import imgui.ImGui;
import imgui.ImGuiIO;
import imgui.callback.ImStrConsumer;
import imgui.callback.ImStrSupplier;
import imgui.flag.ImGuiKey;
import imgui.flag.ImGuiMouseButton;
import imgui.glfw.ImGuiImplGlfw;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.function.Consumer;

/** Queue Minecraft events until our context is current, without replacing GLFW callbacks. */
public final class ImGuiInput {
    private final ArrayDeque<Consumer<ImGuiIO>> events = new ArrayDeque<>();
    private final Keys keys = new Keys();
    private boolean mouse, keyboard, reset;

    ImGuiInput(MinecraftClient mc) {
        var io = ImGui.getIO();
        io.setGetClipboardTextFn(new ImStrSupplier() {
            @Override public String get() { return mc.keyboard.getClipboard(); }
        });
        io.setSetClipboardTextFn(new ImStrConsumer() {
            @Override public void accept(String text) { mc.keyboard.setClipboard(text); }
        });
    }

    public boolean key(int key, int action) {
        int mapped = keys.map(key);
        if (mapped == ImGuiKey.None) return false;
        if (action != GLFW.GLFW_REPEAT) {
            events.add(io -> io.addKeyEvent(mapped, action == GLFW.GLFW_PRESS));
        }
        // Releases must still reach Minecraft so previously held bindings can clear.
        return keyboard && action != GLFW.GLFW_RELEASE;
    }

    public boolean character(int codepoint) {
        events.add(io -> io.addInputCharacter(codepoint));
        return keyboard;
    }

    public boolean button(int button, int action) {
        if (button < 0 || button >= ImGuiMouseButton.COUNT) return false;
        var cursor = MinecraftClient.getInstance().mouse;
        float x = (float) cursor.getX(), y = (float) cursor.getY();
        events.add(io -> {
            io.addMousePosEvent(x, y);
            io.addMouseButtonEvent(button, action == GLFW.GLFW_PRESS);
        });
        return mouse && action == GLFW.GLFW_PRESS;
    }

    public boolean scroll(double horizontal, double vertical) {
        events.add(io -> io.addMouseWheelEvent((float) horizontal, (float) vertical));
        return mouse;
    }

    void reset() {
        events.clear();
        mouse = keyboard = false;
        reset = true;
    }

    void update(MinecraftClient mc, ImGuiIO io) {
        if (!mc.isWindowFocused()) reset();
        if (reset) {
            io.clearEventsQueue();
            io.addFocusEvent(false);
            reset = false;
        }
        if (!mc.isWindowFocused()) return;
        io.addFocusEvent(true);
        keys.modifiers(mc.getWindow().getHandle());
        while (!events.isEmpty()) events.remove().accept(io);
        io.addMousePosEvent((float) mc.mouse.getX(), (float) mc.mouse.getY());
    }

    void capture(ImGuiIO io) {
        mouse = io.getWantCaptureMouse();
        keyboard = io.getWantCaptureKeyboard();
    }

    // Only reuse the stateless key helpers. Even init(window, false) sets a GLFW monitor callback.
    private static final class Keys extends ImGuiImplGlfw {
        int map(int key) { return glfwKeyToImGuiKey(key); }
        void modifiers(long window) { updateKeyModifiers(window); }
    }
}
