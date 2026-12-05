package tritium.desktop.input;

import java.util.ArrayDeque;

import static org.lwjgl.glfw.GLFW.*;

/** Desktop input uses GLFW, while persisted Minecraft bindings use the game's scan-code IDs. */
public final class DesktopKeyboard {
    public static final int KEY_NONE = 0, KEY_ESCAPE = 1, KEY_BACK = 14, KEY_TAB = 15;
    public static final int KEY_O = 24, KEY_RETURN = 28, KEY_LCONTROL = 29, KEY_A = 30, KEY_F = 33,
            KEY_G = 34, KEY_J = 36, KEY_K = 37, KEY_L = 38, KEY_LSHIFT = 42, KEY_Z = 44, KEY_X = 45,
            KEY_C = 46, KEY_V = 47, KEY_M = 50, KEY_RSHIFT = 54, KEY_LMENU = 56, KEY_SPACE = 57;
    public static final int KEY_NUMPADENTER = 156, KEY_RCONTROL = 157, KEY_RMENU = 184, KEY_HOME = 199,
            KEY_UP = 200, KEY_PRIOR = 201, KEY_LEFT = 203, KEY_RIGHT = 205, KEY_END = 207, KEY_DOWN = 208,
            KEY_NEXT = 209, KEY_DELETE = 211, KEY_LMETA = 219, KEY_RMETA = 220;

    private static final int[] GAME_KEYS = new int[GLFW_KEY_LAST + 1];
    private static final int[] GLFW_KEYS = new int[256];
    private static final String[] KEY_NAMES = new String[256];
    private static final ArrayDeque<KeyEvent> EVENTS = new ArrayDeque<>();
    private static long window;
    private static volatile boolean repeatEnabled;
    private static boolean ignoreText;
    private static KeyEvent pending, current;

    private record KeyEvent(int key, char character, boolean repeat) { }

    static {
        bind("ESCAPE", KEY_ESCAPE, GLFW_KEY_ESCAPE);
        bindRow("1234567890", 2);
        bind("MINUS", 12, GLFW_KEY_MINUS);
        bind("EQUALS", 13, GLFW_KEY_EQUAL);
        bind("BACK", KEY_BACK, GLFW_KEY_BACKSPACE);
        bind("TAB", KEY_TAB, GLFW_KEY_TAB);
        bindRow("QWERTYUIOP", 16);
        bind("LBRACKET", 26, GLFW_KEY_LEFT_BRACKET);
        bind("RBRACKET", 27, GLFW_KEY_RIGHT_BRACKET);
        bind("RETURN", KEY_RETURN, GLFW_KEY_ENTER);
        bind("LCONTROL", KEY_LCONTROL, GLFW_KEY_LEFT_CONTROL);
        bindRow("ASDFGHJKL", KEY_A);
        bind("SEMICOLON", 39, GLFW_KEY_SEMICOLON);
        bind("APOSTROPHE", 40, GLFW_KEY_APOSTROPHE);
        bind("GRAVE", 41, GLFW_KEY_GRAVE_ACCENT);
        bind("LSHIFT", KEY_LSHIFT, GLFW_KEY_LEFT_SHIFT);
        bind("BACKSLASH", 43, GLFW_KEY_BACKSLASH);
        bindRow("ZXCVBNM", KEY_Z);
        bind("COMMA", 51, GLFW_KEY_COMMA);
        bind("PERIOD", 52, GLFW_KEY_PERIOD);
        bind("SLASH", 53, GLFW_KEY_SLASH);
        bind("RSHIFT", KEY_RSHIFT, GLFW_KEY_RIGHT_SHIFT);
        bind("MULTIPLY", 55, GLFW_KEY_KP_MULTIPLY);
        bind("LMENU", KEY_LMENU, GLFW_KEY_LEFT_ALT);
        bind("SPACE", KEY_SPACE, GLFW_KEY_SPACE);
        bind("CAPITAL", 58, GLFW_KEY_CAPS_LOCK);
        int[] functionKeys = {59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 87, 88, 100, 101, 102, 103, 104, 105, 113};
        for (int i = 0; i < functionKeys.length; i++) bind("F" + (i + 1), functionKeys[i], GLFW_KEY_F1 + i);
        bind("NUMLOCK", 69, GLFW_KEY_NUM_LOCK);
        bind("SCROLL", 70, GLFW_KEY_SCROLL_LOCK);
        int[] numpadKeys = {82, 79, 80, 81, 75, 76, 77, 71, 72, 73};
        for (int i = 0; i < numpadKeys.length; i++) bind("NUMPAD" + i, numpadKeys[i], GLFW_KEY_KP_0 + i);
        bind("SUBTRACT", 74, GLFW_KEY_KP_SUBTRACT);
        bind("ADD", 78, GLFW_KEY_KP_ADD);
        bind("DECIMAL", 83, GLFW_KEY_KP_DECIMAL);
        bind("NUMPADEQUALS", 141, GLFW_KEY_KP_EQUAL);
        bind("NUMPADENTER", KEY_NUMPADENTER, GLFW_KEY_KP_ENTER);
        bind("RCONTROL", KEY_RCONTROL, GLFW_KEY_RIGHT_CONTROL);
        bind("SECTION", 167, GLFW_KEY_WORLD_1);
        bind("DIVIDE", 181, GLFW_KEY_KP_DIVIDE);
        bind("SYSRQ", 183, GLFW_KEY_PRINT_SCREEN);
        bind("RMENU", KEY_RMENU, GLFW_KEY_RIGHT_ALT);
        bind("PAUSE", 197, GLFW_KEY_PAUSE);
        bind("HOME", KEY_HOME, GLFW_KEY_HOME);
        bind("UP", KEY_UP, GLFW_KEY_UP);
        bind("PRIOR", KEY_PRIOR, GLFW_KEY_PAGE_UP);
        bind("LEFT", KEY_LEFT, GLFW_KEY_LEFT);
        bind("RIGHT", KEY_RIGHT, GLFW_KEY_RIGHT);
        bind("END", KEY_END, GLFW_KEY_END);
        bind("DOWN", KEY_DOWN, GLFW_KEY_DOWN);
        bind("NEXT", KEY_NEXT, GLFW_KEY_PAGE_DOWN);
        bind("INSERT", 210, GLFW_KEY_INSERT);
        bind("DELETE", KEY_DELETE, GLFW_KEY_DELETE);
        bind("LMETA", KEY_LMETA, GLFW_KEY_LEFT_SUPER);
        bind("RMETA", KEY_RMETA, GLFW_KEY_RIGHT_SUPER);
        bind("APPS", 221, GLFW_KEY_MENU);

        // Names of bindings saved by the game on keyboards exposing additional scan codes.
        KEY_NAMES[KEY_NONE] = "NONE";
        KEY_NAMES[112] = "KANA";
        KEY_NAMES[121] = "CONVERT";
        KEY_NAMES[123] = "NOCONVERT";
        KEY_NAMES[125] = "YEN";
        KEY_NAMES[144] = "CIRCUMFLEX";
        KEY_NAMES[145] = "AT";
        KEY_NAMES[146] = "COLON";
        KEY_NAMES[147] = "UNDERLINE";
        KEY_NAMES[148] = "KANJI";
        KEY_NAMES[149] = "STOP";
        KEY_NAMES[150] = "AX";
        KEY_NAMES[151] = "UNLABELED";
        KEY_NAMES[179] = "NUMPADCOMMA";
        KEY_NAMES[196] = "FUNCTION";
        KEY_NAMES[218] = "CLEAR";
        KEY_NAMES[222] = "POWER";
        KEY_NAMES[223] = "SLEEP";
    }

    private DesktopKeyboard() { }

    private static void bindRow(String names, int firstGameKey) {
        for (int i = 0; i < names.length(); i++) {
            char key = names.charAt(i);
            bind(String.valueOf(key), firstGameKey + i, key);
        }
    }

    private static void bind(String name, int gameKey, int glfwKey) {
        GAME_KEYS[glfwKey] = gameKey;
        GLFW_KEYS[gameKey] = glfwKey;
        KEY_NAMES[gameKey] = name;
    }

    public static void attach(long handle) { window = handle; }

    public static int glfwKey(int savedKey) {
        return savedKey > KEY_NONE && savedKey < GLFW_KEYS.length ? GLFW_KEYS[savedKey] : 0;
    }

    public static synchronized void keyEvent(int key, int action) {
        finishPoll();
        ignoreText = action == GLFW_REPEAT && !repeatEnabled;
        if (action == GLFW_RELEASE || ignoreText) return;
        pending = new KeyEvent(key >= 0 && key < GAME_KEYS.length ? GAME_KEYS[key] : KEY_NONE, '\0', action == GLFW_REPEAT);
    }

    public static synchronized void characterEvent(int codePoint) {
        if (ignoreText) return;
        for (char character : Character.toChars(codePoint)) {
            EVENTS.add(new KeyEvent(pending == null ? KEY_NONE : pending.key(), character,
                    pending != null && pending.repeat()));
            pending = null;
        }
    }

    public static synchronized void finishPoll() {
        if (pending != null) EVENTS.add(pending);
        pending = null;
        ignoreText = false;
    }

    public static synchronized void clearEvents() {
        EVENTS.clear();
        pending = current = null;
        ignoreText = false;
    }

    public static boolean isCreated() { return window != 0; }

    public static boolean isKeyDown(int key) {
        if (!isCreated() || key <= KEY_NONE || key >= GLFW_KEYS.length) return false;
        int glfwKey = GLFW_KEYS[key];
        return glfwKey != 0 && glfwGetKey(window, glfwKey) == GLFW_PRESS;
    }

    public static void enableRepeatEvents(boolean enabled) { repeatEnabled = enabled; }
    public static boolean isRepeatEvent() { return current != null && current.repeat(); }
    public static int getEventKey() { return current.key(); }
    public static char getEventCharacter() { return current.character(); }
    public static String getKeyName(int key) { return key >= 0 && key < KEY_NAMES.length ? KEY_NAMES[key] : null; }

    public static synchronized boolean next() {
        current = EVENTS.poll();
        return current != null;
    }
}
