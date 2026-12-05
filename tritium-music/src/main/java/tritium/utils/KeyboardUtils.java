package tritium.utils;

import org.apache.commons.lang3.StringUtils;
import tritium.desktop.input.DesktopKeyboard;

import java.awt.event.InputEvent;

/**
 * @author IzumiiKonata
 * Date: 2025/3/15 15:29
 */
public class KeyboardUtils {
    private static final ThreadLocal<Integer> INPUT_MODIFIERS = new ThreadLocal<>();

    /** AWT and the GL loop run on different threads; use modifiers from the event. */
    public static void withModifiers(int modifiers, Runnable action) {
        Integer previous = INPUT_MODIFIERS.get();
        INPUT_MODIFIERS.set(modifiers);
        try {
            action.run();
        } finally {
            if (previous == null) INPUT_MODIFIERS.remove();
            else INPUT_MODIFIERS.set(previous);
        }
    }

    /**
     * Returns a string stored in the system clipboard.
     */
    public static String getClipboardString() {
        String value = tritium.desktop.DesktopWindow.clipboard();
        return value == null ? "" : value;
    }

    public static void setClipboardString(String copyText) {
        if (!StringUtils.isEmpty(copyText)) tritium.desktop.DesktopWindow.clipboard(copyText);
    }

    /**
     * Returns true if either windows ctrl key is down or if either mac meta key is down
     */
    public static boolean isCtrlKeyDown() {
        Integer modifiers = INPUT_MODIFIERS.get();
        if (modifiers != null) {
            return (modifiers & (InputEvent.CTRL_DOWN_MASK | InputEvent.META_DOWN_MASK)) != 0;
        }
        return DesktopKeyboard.isCreated() && (DesktopKeyboard.isKeyDown(DesktopKeyboard.KEY_LCONTROL)
                || DesktopKeyboard.isKeyDown(DesktopKeyboard.KEY_RCONTROL)
                || (System.getProperty("os.name", "").startsWith("Mac")
                && (DesktopKeyboard.isKeyDown(DesktopKeyboard.KEY_LMETA) || DesktopKeyboard.isKeyDown(DesktopKeyboard.KEY_RMETA))));
    }

    /**
     * Returns true if either shift key is down
     */
    public static boolean isShiftKeyDown() {
        Integer modifiers = INPUT_MODIFIERS.get();
        if (modifiers != null) return (modifiers & InputEvent.SHIFT_DOWN_MASK) != 0;
        return DesktopKeyboard.isCreated() && (DesktopKeyboard.isKeyDown(DesktopKeyboard.KEY_LSHIFT) || DesktopKeyboard.isKeyDown(DesktopKeyboard.KEY_RSHIFT));
    }

    /**
     * Returns true if either alt key is down
     */
    public static boolean isAltKeyDown() {
        Integer modifiers = INPUT_MODIFIERS.get();
        if (modifiers != null) return (modifiers & InputEvent.ALT_DOWN_MASK) != 0;
        return DesktopKeyboard.isCreated() && (DesktopKeyboard.isKeyDown(DesktopKeyboard.KEY_LMENU) || DesktopKeyboard.isKeyDown(DesktopKeyboard.KEY_RMENU));
    }

    public static boolean isKeyComboCtrlX(int keyID) {
        return keyID == DesktopKeyboard.KEY_X && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

    public static boolean isKeyComboCtrlV(int keyID) {
        return keyID == DesktopKeyboard.KEY_V && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

    public static boolean isKeyComboCtrlC(int keyID) {
        return keyID == DesktopKeyboard.KEY_C && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

    public static boolean isKeyComboCtrlA(int keyID) {
        return keyID == DesktopKeyboard.KEY_A && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

    public static boolean isKeyComboCtrl(int pressedKey, int comboKey) {
        return pressedKey == comboKey && isCtrlKeyDown() && !isShiftKeyDown() && !isAltKeyDown();
    }

}
