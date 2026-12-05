package tritium.desktop;

import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;

import java.awt.Point;
import java.awt.Rectangle;
import java.nio.file.Path;

/** AppKit services on Minecraft's existing macOS main thread. No AWT event loop is started. */
public final class MacDesktop {
    private MacDesktop() { }

    public static boolean available() { return Platform.isMac(); }

    private static final class Cocoa {
        static final NativeLibrary APP_KIT = NativeLibrary.getInstance("AppKit");
        static final NativeLibrary OBJC = NativeLibrary.getInstance("objc");
        static final Function CLASS = OBJC.getFunction("objc_getClass");
        static final Function SELECTOR = OBJC.getFunction("sel_registerName");
        static final Function SEND = OBJC.getFunction("objc_msgSend");
    }

    public static Pointer type(String name) {
        return Cocoa.CLASS.invokePointer(new Object[] {name});
    }

    private static Object[] call(Pointer receiver, String selector, Object[] args) {
        var values = new Object[args.length + 2];
        values[0] = receiver;
        values[1] = Cocoa.SELECTOR.invokePointer(new Object[] {selector});
        System.arraycopy(args, 0, values, 2, args.length);
        return values;
    }

    public static Pointer object(Pointer receiver, String selector, Object... args) {
        return Cocoa.SEND.invokePointer(call(receiver, selector, args));
    }

    public static void send(Pointer receiver, String selector, Object... args) {
        Cocoa.SEND.invokeVoid(call(receiver, selector, args));
    }

    public static long number(Pointer receiver, String selector, Object... args) {
        return Cocoa.SEND.invokeLong(call(receiver, selector, args));
    }

    public static Pointer string(String text) {
        try (var bytes = new com.sun.jna.Memory(text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + 1L)) {
            bytes.setString(0, text, "UTF-8");
            return object(type("NSString"), "stringWithUTF8String:", bytes);
        }
    }

    public static Path pick(String title, Path current, String saveName, boolean folder, String... extensions) {
        Pointer pool = object(type("NSAutoreleasePool"), "new");
        try {
            Pointer panel = saveName == null ? object(type("NSOpenPanel"), "openPanel") : object(type("NSSavePanel"), "savePanel");
            send(panel, "setTitle:", string(title));
            if (saveName == null) {
                send(panel, "setCanChooseDirectories:", (byte) (folder ? 1 : 0));
                send(panel, "setCanChooseFiles:", (byte) (folder ? 0 : 1));
                send(panel, "setAllowsMultipleSelection:", (byte) 0);
            } else send(panel, "setNameFieldStringValue:", string(saveName));
            if (extensions.length > 0) {
                NativeLibrary.getInstance("UniformTypeIdentifiers");
                Pointer types = object(type("NSMutableArray"), "array");
                for (String extension : extensions) {
                    Pointer fileType = object(type("UTType"), "typeWithFilenameExtension:", string(extension));
                    if (fileType != null) send(types, "addObject:", fileType);
                }
                if (number(types, "count") > 0) send(panel, "setAllowedContentTypes:", types);
            }
            if (current != null) {
                Path base = folder ? current.toAbsolutePath() : current.toAbsolutePath().getParent();
                if (base != null) send(panel, "setDirectoryURL:", object(type("NSURL"), "fileURLWithPath:", string(base.toString())));
            }
            if (number(panel, "runModal") != 1) return null;
            Pointer url = object(panel, "URL");
            Pointer path = object(object(url, "path"), "UTF8String");
            return path == null ? null : Path.of(path.getString(0, "UTF-8"));
        } finally {
            send(pool, "drain");
        }
    }

    public static Rectangle screenBounds(boolean workArea) {
        Pointer screen = object(object(type("NSScreen"), "screens"), "firstObject");
        Rect full = rect(screen, "frame");
        Rect area = workArea ? rect(screen, "visibleFrame") : full;
        return new Rectangle((int) area.x, (int) Math.round(full.y + full.height - area.y - area.height),
                Math.max(1, (int) area.width), Math.max(1, (int) area.height));
    }

    public static Point mouseLocation() {
        var position = (Position) Cocoa.SEND.invoke(Position.class, call(type("NSEvent"), "mouseLocation", new Object[0]));
        Rect screen = rect(object(object(type("NSScreen"), "screens"), "firstObject"), "frame");
        return new Point((int) Math.round(position.x), (int) Math.round(screen.y + screen.height - position.y));
    }

    public static boolean leftPressed() {
        return (number(type("NSEvent"), "pressedMouseButtons") & 1) != 0;
    }

    public static Rect cocoaBounds(Rectangle bounds) {
        Rect screen = rect(object(object(type("NSScreen"), "screens"), "firstObject"), "frame");
        return new Rect(bounds.x, screen.y + screen.height - bounds.y - bounds.height, bounds.width, bounds.height);
    }

    private static Rect rect(Pointer receiver, String selector) {
        return (Rect) Cocoa.SEND.invoke(Rect.class, call(receiver, selector, new Object[0]));
    }

    @Structure.FieldOrder({"x", "y"})
    public static final class Position extends Structure implements Structure.ByValue {
        public double x, y;
    }

    @Structure.FieldOrder({"x", "y", "width", "height"})
    public static final class Rect extends Structure implements Structure.ByValue {
        public double x, y, width, height;
        public Rect() { }
        Rect(double x, double y, double width, double height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }
}
