package tritium.desktop.hud;

import com.sun.jna.Pointer;
import tritium.desktop.MacDesktop;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.function.Consumer;

import static tritium.desktop.MacDesktop.*;

/** A non-activating AppKit overlay, using the same Java2D artwork as the Swing HUD. */
final class MacHudSurface implements AutoCloseable {
    private final Pointer panel;
    private final Pointer view;
    private final ByteArrayOutputStream encoded = new ByteArrayOutputStream();
    private BufferedImage bitmap;
    private Rectangle bounds = new Rectangle();
    private boolean visible;
    private Boolean passThrough;

    MacHudSurface() {
        Pointer pool = object(type("NSAutoreleasePool"), "new");
        try {
            panel = object(object(type("NSPanel"), "alloc"), "initWithContentRect:styleMask:backing:defer:",
                    cocoaBounds(new Rectangle(0, 0, 1, 1)), 128L, 2L, (byte) 0);
            view = object(type("NSImageView"), "new");
            send(view, "setImageScaling:", 1L);
            send(panel, "setContentView:", view);
            send(panel, "setOpaque:", (byte) 0);
            send(panel, "setBackgroundColor:", object(type("NSColor"), "clearColor"));
            send(panel, "setHasShadow:", (byte) 0);
            send(panel, "setHidesOnDeactivate:", (byte) 0);
            send(panel, "setReleasedWhenClosed:", (byte) 0);
            send(panel, "setLevel:", 25L);
            send(panel, "setCollectionBehavior:", 257L);
        } finally {
            send(pool, "drain");
        }
    }

    void show(Rectangle bounds, boolean passThrough) {
        if (!this.bounds.equals(bounds)) {
            this.bounds = bounds;
            send(panel, "setFrame:display:", MacDesktop.cocoaBounds(bounds), (byte) 0);
        }
        if (!Boolean.valueOf(passThrough).equals(this.passThrough)) {
            send(panel, "setIgnoresMouseEvents:", (byte) (passThrough ? 1 : 0));
            this.passThrough = passThrough;
        }
        if (!visible) {
            send(panel, "orderFrontRegardless");
            visible = true;
        }
    }

    void paint(Consumer<Graphics2D> renderer) {
        if (!visible) return;
        if (bitmap == null || bitmap.getWidth() != bounds.width || bitmap.getHeight() != bounds.height)
            bitmap = new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_INT_ARGB);
        var graphics = bitmap.createGraphics();
        try {
            graphics.setComposite(java.awt.AlphaComposite.Clear);
            graphics.fillRect(0, 0, bounds.width, bounds.height);
            graphics.setComposite(java.awt.AlphaComposite.SrcOver);
            renderer.accept(graphics);
        } finally {
            graphics.dispose();
        }

        encoded.reset();
        try {
            ImageIO.write(bitmap, "png", encoded);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot update Tritium Music desktop HUD", failure);
        }
        byte[] bytes = encoded.toByteArray();
        Pointer pool = object(type("NSAutoreleasePool"), "new");
        try {
            Pointer data = object(type("NSData"), "dataWithBytes:length:", bytes, (long) bytes.length);
            Pointer image = object(object(type("NSImage"), "alloc"), "initWithData:", data);
            send(view, "setImage:", image);
            send(image, "release");
        } finally {
            send(pool, "drain");
        }
    }

    void hide() {
        if (visible) send(panel, "orderOut:", Pointer.NULL);
        visible = false;
    }

    @Override
    public void close() {
        hide();
        send(panel, "close");
        send(view, "release");
        send(panel, "release");
    }
}
