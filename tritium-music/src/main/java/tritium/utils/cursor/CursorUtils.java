package tritium.utils.cursor;

import com.sun.jna.Platform;
import lombok.experimental.UtilityClass;
import tritium.desktop.DesktopWindow;

import static org.lwjgl.glfw.GLFW.*;

/**
 * @author IzumiiKonata
 * Date: 2025/6/8 21:39
 */
@UtilityClass
public class CursorUtils {
    public static final long ARROW = GLFW_ARROW_CURSOR;
    public static final long HAND = GLFW_POINTING_HAND_CURSOR;
    public static final long TEXT = GLFW_IBEAM_CURSOR;
    public static final long NOT_ALLOWED = GLFW_NOT_ALLOWED_CURSOR;
    public static final long RESIZE_EW = GLFW_RESIZE_EW_CURSOR;
    public static final long RESIZE_NS = GLFW_RESIZE_NS_CURSOR;
    public static final long RESIZE_NWSE = GLFW_RESIZE_NWSE_CURSOR;
    public static final long RESIZE_NESW = GLFW_RESIZE_NESW_CURSOR;

    private static long overrideCursor = ARROW;

    public void resetOverride() {
        overrideCursor = ARROW;
    }

    public void setOverride(long cursor) {
        overrideCursor = cursor;
    }

    public void setOverride() {
        setCursor(overrideCursor);
    }

    public void setCursor(long cursor) {
        if (Platform.isWindows() && DesktopWindow.isCreated()) DesktopWindow.setCursorShape((int) cursor);
    }
}
