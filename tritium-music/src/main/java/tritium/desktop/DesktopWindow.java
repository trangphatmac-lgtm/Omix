package tritium.desktop;

import org.lwjgl.glfw.GLFWNativeWin32;

import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.glfw.GLFW.*;

/** Window metrics and cursor for the player panel in Minecraft's GLFW window. */
public final class DesktopWindow {
    public record Size(int width, int height) { }

    private static final Map<Integer, Long> CURSORS = new HashMap<>();
    private static long handle;
    private static int cursorShape = GLFW_ARROW_CURSOR;
    private static Size size = new Size(640, 480);
    private static Size framebufferSize = size;
    private static float uiScaleMultiplier = 1.0f;
    private static int x, y;
    private static boolean visible;

    private DesktopWindow() { }

    public static void attach(long window) {
        handle = window;
    }

    public static void updatePanel(int width, int height, int pixelWidth, int pixelHeight, int screenX, int screenY,
                                   float scaleMultiplier) {
        size = new Size(width, height);
        framebufferSize = new Size(pixelWidth, pixelHeight);
        uiScaleMultiplier = scaleMultiplier;
        x = screenX;
        y = screenY;
    }

    public static void setVisible(boolean value) { visible = value; }
    public static boolean isCreated() { return handle != 0; }
    public static boolean isVisible() { return isCreated() && visible; }
    public static boolean isActive() { return isVisible() && glfwGetWindowAttrib(handle, GLFW_FOCUSED) == GLFW_TRUE; }
    public static int getWidth() { return size.width(); }
    public static int getHeight() { return size.height(); }
    public static Size getFramebufferSize() { return framebufferSize; }
    public static float getUiScaleMultiplier() { return uiScaleMultiplier; }
    public static int getX() { return x; }
    public static int getY() { return y; }

    public static void setCursorShape(int shape) {
        if (handle == 0 || cursorShape == shape) return;
        long cursor = shape == GLFW_ARROW_CURSOR ? 0 : CURSORS.computeIfAbsent(shape, key -> glfwCreateStandardCursor(key));
        glfwSetCursor(handle, cursor);
        cursorShape = shape;
    }

    public static long win32Handle() {
        return GLFWNativeWin32.glfwGetWin32Window(handle);
    }

    public static String clipboard() {
        return glfwGetClipboardString(handle);
    }

    public static void clipboard(String value) {
        glfwSetClipboardString(handle, value);
    }

    public static void detach() {
        setCursorShape(GLFW_ARROW_CURSOR);
        CURSORS.values().forEach(cursor -> { if (cursor != 0) glfwDestroyCursor(cursor); });
        CURSORS.clear();
        visible = false;
        handle = 0;
    }
}
