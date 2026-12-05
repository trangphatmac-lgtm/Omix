package tritium.desktop.input;

import tritium.desktop.DesktopWindow;

import java.util.ArrayDeque;

import static org.lwjgl.glfw.GLFW.*;

public final class DesktopMouse {
    private static final boolean CLIP_TO_WINDOW = !Boolean.getBoolean("org.lwjgl.input.Mouse.allowNegativeMouseCoords");
    private static final ArrayDeque<ButtonEvent> BUTTONS = new ArrayDeque<>();
    private static long window;
    private static double wheel;
    private static volatile int x, y;

    public record ButtonEvent(int button, boolean pressed, int x, int y) { }

    private DesktopMouse() { }

    public static void attach(long handle) { window = handle; }

    public static void updatePosition(double xx, double yy) {
        x = (int) xx;
        y = (int) yy;
    }

    public static synchronized void buttonEvent(int button, int action) {
        BUTTONS.add(new ButtonEvent(button, action == GLFW_PRESS, windowX(x), windowY(y)));
    }

    public static synchronized void scrollEvent(double delta) {
        wheel += delta * 120;
    }

    public static synchronized void clearEvents() {
        BUTTONS.clear();
        x = y = 0;
        wheel = 0;
    }

    public static boolean isCreated() { return window != 0; }
    public static boolean isButtonDown(int button) {
        return isCreated() && button >= 0 && button <= GLFW_MOUSE_BUTTON_LAST
                && glfwGetMouseButton(window, button) == GLFW_PRESS;
    }

    public static synchronized ButtonEvent nextButton() { return BUTTONS.poll(); }
    public static int getX() { return windowX(x); }
    public static int getY() { return windowY(y); }

    private static int windowX(int x) {
        return CLIP_TO_WINDOW ? Math.clamp(x, 0, Math.max(0, DesktopWindow.getWidth() - 1)) : x;
    }

    private static int windowY(int y) {
        // The old top-down conversion used the window height minus a clamped bottom-up coordinate.
        return CLIP_TO_WINDOW ? Math.clamp(y, 1, Math.max(1, DesktopWindow.getHeight())) : y;
    }

    public static synchronized int getDWheel() {
        int delta = (int) wheel;
        wheel -= delta;
        return delta;
    }
}
