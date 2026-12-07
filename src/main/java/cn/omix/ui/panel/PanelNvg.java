package cn.omix.ui.panel;

import cn.omix.util.opai.render.IOUtility;
import cn.omix.util.opai.render.NVGRenderer;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.nanovg.NVGColor;
import org.lwjgl.nanovg.NVGPaint;

import java.awt.Color;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.lwjgl.nanovg.NanoVG.*;

/**
 * Self-contained NanoVG rendering, typography, image logo, and 1:1 vector icon toolkit
 * for {@link PanelClickGuiScreen}, matching the original {@code ClickGuiScreen.svelte}.
 */
public final class PanelNvg {
    public enum Icon {
        COMBAT,
        EXPLOITS,
        MOVE,
        PLAYER,
        WORLD,
        RENDER,
        CONFIGS,
        SUN,
        MOON,
        POWER,
        KEYBOARD,
        GEAR,
        SEARCH,
        CHECK,
        CHEVRON_DOWN,
        CONFIG_HERO,
        LOAD,
        SAVE,
        DELETE
    }

    private static ByteBuffer bufRegular;
    private static ByteBuffer bufMedium;
    private static ByteBuffer bufBold;
    private static ByteBuffer bufCjkMedium;
    private static ByteBuffer bufCjkSemibold;
    private static ByteBuffer bufLogo;

    private static long boundVg = 0L;
    private static int fontRegular = -1;
    private static int fontMedium = -1;
    private static int fontBold = -1;
    private static int logoImage = -1;

    private static final NVGColor COLOR_A = NVGColor.create();
    private static final NVGColor COLOR_B = NVGColor.create();
    private static final NVGPaint PAINT = NVGPaint.create();

    private PanelNvg() {
    }

    public static long vg() {
        long vg = NVGRenderer.getContext();
        ensureResources(vg);
        return vg;
    }

    public static int regular() {
        vg();
        return fontRegular;
    }

    public static int medium() {
        vg();
        return fontMedium;
    }

    public static int bold() {
        vg();
        return fontBold;
    }

    private static void ensureResources(long vg) {
        if (boundVg == vg && fontRegular >= 0) return;
        if (bufRegular == null) {
            bufRegular = loadResourceBytes("assets/omix/font/codex/figtree-regular.ttf", 512 * 1024);
            bufMedium = loadResourceBytes("assets/omix/font/codex/figtree-medium.ttf", 512 * 1024);
            bufBold = loadResourceBytes("assets/omix/font/codex/figtree-bold.ttf", 512 * 1024);
            bufCjkMedium = loadResourceBytes("assets/omix/fonts/MiSans-Medium.ttf", 512 * 1024);
            bufCjkSemibold = loadResourceBytes("assets/omix/fonts/MiSans-Semibold.ttf", 512 * 1024);
            bufLogo = loadResourceBytes("assets/omix/textures/mainmenu/omix.png", 64 * 1024);
        }
        int cjkMed = bufCjkMedium != null ? nvgCreateFontMem(vg, "panel-cjk-med", bufCjkMedium, false) : -1;
        int cjkSemi = bufCjkSemibold != null ? nvgCreateFontMem(vg, "panel-cjk-semi", bufCjkSemibold, false) : -1;
        fontRegular = nvgCreateFontMem(vg, "panel-reg", bufRegular, false);
        fontMedium = nvgCreateFontMem(vg, "panel-med", bufMedium, false);
        fontBold = nvgCreateFontMem(vg, "panel-bold", bufBold, false);

        if (cjkMed >= 0) {
            nvgAddFallbackFontId(vg, fontRegular, cjkMed);
            nvgAddFallbackFontId(vg, fontMedium, cjkMed);
        }
        if (cjkSemi >= 0) {
            nvgAddFallbackFontId(vg, fontBold, cjkSemi);
        } else if (cjkMed >= 0) {
            nvgAddFallbackFontId(vg, fontBold, cjkMed);
        }

        logoImage = bufLogo != null ? nvgCreateImageMem(vg, NVG_IMAGE_GENERATE_MIPMAPS, bufLogo) : -1;
        boundVg = vg;
    }

    private static ByteBuffer loadResourceBytes(String resource, int initialCapacity) {
        InputStream in = null;
        try {
            in = FabricLoader.getInstance().getModContainer("omix")
                    .flatMap(c -> c.findPath(resource))
                    .map(p -> {
                        try {
                            return java.nio.file.Files.newInputStream(p);
                        } catch (Exception e) {
                            return null;
                        }
                    })
                    .orElse(null);
        } catch (Throwable ignored) {
        }
        if (in == null) {
            in = PanelNvg.class.getClassLoader().getResourceAsStream(resource);
        }
        if (in == null) {
            return null;
        }
        try (InputStream stream = in) {
            return IOUtility.ioResourceToByteBuffer(stream, initialCapacity);
        } catch (Exception ignored) {
            return null;
        }
    }

    // ---- color helpers ------------------------------------------------------------------------

    public static int alpha(int argb) {
        return (argb >>> 24) & 0xFF;
    }

    public static int fade(int argb, float factor) {
        float clamped = Math.max(0f, Math.min(1f, factor));
        int a = Math.round(alpha(argb) * clamped);
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    public static int withAlpha(int rgb, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (rgb & 0x00FFFFFF);
    }

    public static int mix(int from, int to, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int a = Math.round(alpha(from) + (alpha(to) - alpha(from)) * k);
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * k);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * k);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * k);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public static NVGColor nvgColor(int argb, NVGColor target) {
        float a = ((argb >>> 24) & 0xFF) / 255f;
        float r = ((argb >>> 16) & 0xFF) / 255f;
        float g = ((argb >>> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        return nvgRGBAf(r, g, b, a, target);
    }

    // ---- shapes -------------------------------------------------------------------------------

    public static void rect(float x, float y, float w, float h, int argb) {
        if (w <= 0 || h <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        nvgBeginPath(vg);
        nvgRect(vg, x, y, w, h);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgFill(vg);
    }

    public static void roundedRect(float x, float y, float w, float h, float r, int argb) {
        if (w <= 0 || h <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        float cr = Math.max(0f, Math.min(r, Math.min(w, h) * 0.5f));
        nvgBeginPath(vg);
        nvgRoundedRect(vg, x, y, w, h, cr);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgFill(vg);
    }

    public static void roundedRectVarying(float x, float y, float w, float h,
                                          float rtl, float rtr, float rbr, float rbl, int argb) {
        if (w <= 0 || h <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        nvgBeginPath(vg);
        nvgRoundedRectVarying(vg, x, y, w, h, rtl, rtr, rbr, rbl);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgFill(vg);
    }

    public static void strokeRoundedRect(float x, float y, float w, float h, float r, float strokeWidth, int argb) {
        if (w <= 0 || h <= 0 || strokeWidth <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        float half = strokeWidth * 0.5f;
        float iw = Math.max(0.5f, w - strokeWidth);
        float ih = Math.max(0.5f, h - strokeWidth);
        float cr = Math.max(0f, Math.min(r - half, Math.min(iw, ih) * 0.5f));
        nvgBeginPath(vg);
        nvgRoundedRect(vg, x + half, y + half, iw, ih, cr);
        nvgStrokeWidth(vg, strokeWidth);
        nvgStrokeColor(vg, nvgColor(argb, COLOR_A));
        nvgStroke(vg);
    }

    public static void topInnerHighlight(float x, float y, float w, float r, int argb) {
        if (w <= r * 2f || alpha(argb) == 0) return;
        line(x + r, y + 1f, x + w - r, y + 1f, 1f, argb);
    }

    public static void dropShadow(float x, float y, float w, float h, float r, float feather, float offsetY, int argb) {
        if (w <= 0 || h <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        nvgColor(argb, COLOR_A);
        nvgColor(withAlpha(argb, 0), COLOR_B);
        nvgBoxGradient(vg, x, y + offsetY, w, h, r, feather, COLOR_A, COLOR_B, PAINT);
        nvgBeginPath(vg);
        nvgRect(vg, x - feather, y + offsetY - feather, w + feather * 2f, h + feather * 2f);
        nvgRoundedRect(vg, x, y, w, h, Math.max(0f, Math.min(r, Math.min(w, h) * 0.5f)));
        nvgPathWinding(vg, NVG_HOLE);
        nvgFillPaint(vg, PAINT);
        nvgFill(vg);
    }

    public static void circle(float cx, float cy, float radius, int argb) {
        if (radius <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        nvgBeginPath(vg);
        nvgCircle(vg, cx, cy, radius);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgFill(vg);
    }

    public static void strokeCircle(float cx, float cy, float radius, float strokeWidth, int argb) {
        if (radius <= 0 || strokeWidth <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        nvgBeginPath(vg);
        nvgCircle(vg, cx, cy, radius);
        nvgStrokeWidth(vg, strokeWidth);
        nvgStrokeColor(vg, nvgColor(argb, COLOR_A));
        nvgStroke(vg);
    }

    public static void line(float x1, float y1, float x2, float y2, float width, int argb) {
        if (width <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        nvgBeginPath(vg);
        nvgMoveTo(vg, x1, y1);
        nvgLineTo(vg, x2, y2);
        nvgStrokeWidth(vg, width);
        nvgLineCap(vg, NVG_ROUND);
        nvgStrokeColor(vg, nvgColor(argb, COLOR_A));
        nvgStroke(vg);
    }

    /** Draws the bundled Omix brand logo PNG, falling back to a stylized 'O' glyph if unavailable. */
    public static void drawBrandLogo(float x, float y, float size, float alpha) {
        long vg = vg();
        if (logoImage > 0) {
            nvgImagePattern(vg, x, y, size, size, 0f, logoImage, Math.max(0f, Math.min(1f, alpha)), PAINT);
            nvgBeginPath(vg);
            nvgRect(vg, x, y, size, size);
            nvgFillPaint(vg, PAINT);
            nvgFill(vg);
            return;
        }
        textCentered(bold(), "O", x + size * 0.5f, y + size * 0.5f, size * 0.62f, PanelTheme.accentAlpha(alpha));
    }

    // ---- color picker widgets -----------------------------------------------------------------

    public static void drawSbSquare(float x, float y, float w, float h, float hue, float radius) {
        long vg = vg();
        int pureHue = Color.HSBtoRGB(hue, 1f, 1f);
        // Base horizontal gradient: white -> pure hue
        nvgLinearGradient(vg, x, y, x + w, y, nvgColor(0xFFFFFFFF, COLOR_A), nvgColor(pureHue, COLOR_B), PAINT);
        nvgBeginPath(vg);
        nvgRoundedRect(vg, x, y, w, h, radius);
        nvgFillPaint(vg, PAINT);
        nvgFill(vg);
        // Vertical gradient overlay: transparent -> black
        nvgLinearGradient(vg, x, y, x, y + h, nvgColor(0x00000000, COLOR_A), nvgColor(0xFF000000, COLOR_B), PAINT);
        nvgBeginPath(vg);
        nvgRoundedRect(vg, x, y, w, h, radius);
        nvgFillPaint(vg, PAINT);
        nvgFill(vg);
    }

    public static void drawHueBar(float x, float y, float w, float h, float radius) {
        long vg = vg();
        int[] stops = {0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000};
        float segW = w / 6f;
        nvgSave(vg);
        nvgIntersectScissor(vg, x, y, w, h);
        for (int i = 0; i < 6; i++) {
            float sx = x + i * segW;
            nvgLinearGradient(vg, sx, y, sx + segW + 0.5f, y,
                    nvgColor(stops[i], COLOR_A), nvgColor(stops[i + 1], COLOR_B), PAINT);
            nvgBeginPath(vg);
            nvgRect(vg, sx, y, segW + 0.5f, h);
            nvgFillPaint(vg, PAINT);
            nvgFill(vg);
        }
        nvgRestore(vg);
        strokeRoundedRect(x, y, w, h, radius, 1f, 0x24000000);
    }

    // ---- typography ---------------------------------------------------------------------------

    public static void text(int fontId, String str, float x, float cy, float size, int argb) {
        if (str == null || str.isEmpty() || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextLetterSpacing(vg, 0f);
        nvgTextAlign(vg, NVG_ALIGN_LEFT | NVG_ALIGN_MIDDLE);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, x, cy, str);
    }

    public static void textTracked(int fontId, String str, float x, float cy, float size, float letterSpacing, int argb) {
        if (str == null || str.isEmpty() || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextLetterSpacing(vg, letterSpacing);
        nvgTextAlign(vg, NVG_ALIGN_LEFT | NVG_ALIGN_MIDDLE);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, x, cy, str);
        nvgTextLetterSpacing(vg, 0f);
    }

    public static void textCentered(int fontId, String str, float cx, float cy, float size, int argb) {
        if (str == null || str.isEmpty() || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextLetterSpacing(vg, 0f);
        nvgTextAlign(vg, NVG_ALIGN_CENTER | NVG_ALIGN_MIDDLE);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, cx, cy, str);
    }

    public static void textRight(int fontId, String str, float rightX, float cy, float size, int argb) {
        if (str == null || str.isEmpty() || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextLetterSpacing(vg, 0f);
        nvgTextAlign(vg, NVG_ALIGN_RIGHT | NVG_ALIGN_MIDDLE);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, rightX, cy, str);
    }

    public static float textWidth(int fontId, String str, float size) {
        if (str == null || str.isEmpty()) return 0f;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextLetterSpacing(vg, 0f);
        return nvgTextBounds(vg, 0f, 0f, str, (FloatBuffer) null);
    }

    public static String ellipsize(int fontId, String str, float size, float maxWidth) {
        if (str == null || str.isEmpty() || maxWidth <= 4f) return "";
        if (textWidth(fontId, str, size) <= maxWidth) return str;
        String ellipsis = "…";
        float ellW = textWidth(fontId, ellipsis, size);
        if (ellW >= maxWidth) return "";
        int lo = 0, hi = str.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (textWidth(fontId, str.substring(0, mid), size) + ellW <= maxWidth) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return str.substring(0, lo) + ellipsis;
    }

    // ---- 1:1 Vector SVG Icons from ClickGuiScreen.svelte --------------------------------------

    public static void drawIcon(Icon icon, float cx, float cy, float size, int argb) {
        drawIcon(icon, cx, cy, size, argb, 1.7f, 0f);
    }

    public static void drawIcon(Icon icon, float cx, float cy, float size, int argb, float strokeWidth, float rotateRad) {
        if (icon == null || size <= 0 || alpha(argb) == 0) return;
        long vg = vg();
        float viewBox = icon == Icon.CHECK ? 16f : 24f;
        float scale = size / viewBox;

        nvgSave(vg);
        nvgTranslate(vg, cx, cy);
        if (rotateRad != 0f) {
            nvgRotate(vg, rotateRad);
        }
        nvgScale(vg, scale, scale);
        nvgTranslate(vg, -viewBox * 0.5f, -viewBox * 0.5f);

        nvgStrokeColor(vg, nvgColor(argb, COLOR_A));
        nvgStrokeWidth(vg, strokeWidth);
        nvgLineCap(vg, NVG_ROUND);
        nvgLineJoin(vg, NVG_ROUND);

        switch (icon) {
            case COMBAT -> {
                // Crossed swords from ClickGuiScreen.svelte
                nvgBeginPath(vg);
                // Main diagonal blade + cross blade
                nvgMoveTo(vg, 5f, 19f); nvgLineTo(vg, 10.2f, 13.8f);
                nvgMoveTo(vg, 13.8f, 10.2f); nvgLineTo(vg, 19f, 5f);
                nvgMoveTo(vg, 9.5f, 5.5f); nvgLineTo(vg, 18.5f, 14.5f);
                // Upper-left hilt
                nvgMoveTo(vg, 7.2f, 4.2f); nvgLineTo(vg, 9.8f, 5.5f);
                nvgLineTo(vg, 5.5f, 9.8f); nvgLineTo(vg, 4.2f, 7.2f); nvgClosePath(vg);
                // Lower-right hilt
                nvgMoveTo(vg, 16.8f, 19.8f); nvgLineTo(vg, 14.2f, 18.5f);
                nvgLineTo(vg, 18.5f, 14.2f); nvgLineTo(vg, 19.8f, 16.8f); nvgClosePath(vg);
                nvgStroke(vg);
            }
            case EXPLOITS -> {
                // </> code brackets
                nvgBeginPath(vg);
                nvgMoveTo(vg, 8.5f, 8.5f); nvgLineTo(vg, 5f, 12f); nvgLineTo(vg, 8.5f, 15.5f);
                nvgMoveTo(vg, 15.5f, 8.5f); nvgLineTo(vg, 19f, 12f); nvgLineTo(vg, 15.5f, 15.5f);
                nvgMoveTo(vg, 13.5f, 5f); nvgLineTo(vg, 10.5f, 19f);
                nvgStroke(vg);
            }
            case MOVE -> {
                // Running figure
                nvgBeginPath(vg);
                nvgCircle(vg, 14.8f, 5.5f, 1.8f);
                nvgMoveTo(vg, 12.8f, 9.1f); nvgLineTo(vg, 15.2f, 11.2f); nvgLineTo(vg, 18.3f, 11.7f);
                nvgMoveTo(vg, 12.8f, 9.1f); nvgLineTo(vg, 10f, 12f); nvgLineTo(vg, 6.8f, 13f);
                nvgMoveTo(vg, 12.8f, 9.1f); nvgLineTo(vg, 11.7f, 14.3f); nvgLineTo(vg, 8.3f, 18.5f);
                nvgMoveTo(vg, 11.7f, 14.3f); nvgLineTo(vg, 14.7f, 15.9f); nvgLineTo(vg, 15.7f, 19f);
                nvgStroke(vg);
            }
            case PLAYER -> {
                // User head + shoulders
                nvgBeginPath(vg);
                nvgCircle(vg, 12f, 8f, 3f);
                nvgMoveTo(vg, 5.5f, 19f);
                nvgBezierTo(vg, 6.2f, 15f, 8.3f, 13f, 12f, 13f);
                nvgBezierTo(vg, 15.7f, 13f, 17.8f, 15f, 18.5f, 19f);
                nvgStroke(vg);
            }
            case WORLD -> {
                // Globe with latitude + meridian
                nvgBeginPath(vg);
                nvgCircle(vg, 12f, 12f, 8f);
                nvgMoveTo(vg, 4.5f, 10f); nvgLineTo(vg, 19.5f, 10f);
                nvgMoveTo(vg, 12f, 4f);
                nvgBezierTo(vg, 14.2f, 6.4f, 15.2f, 9.1f, 15.2f, 12f);
                nvgBezierTo(vg, 15.2f, 14.9f, 14.2f, 17.6f, 12f, 20f);
                nvgBezierTo(vg, 9.8f, 17.6f, 8.8f, 14.9f, 8.8f, 12f);
                nvgBezierTo(vg, 8.8f, 9.1f, 9.8f, 6.4f, 12f, 4f);
                nvgStroke(vg);
            }
            case RENDER -> {
                // Eye
                nvgBeginPath(vg);
                nvgMoveTo(vg, 3.5f, 12f);
                nvgBezierTo(vg, 6.7f, 7f, 17.3f, 7f, 20.5f, 12f);
                nvgBezierTo(vg, 17.3f, 17f, 6.7f, 17f, 3.5f, 12f);
                nvgClosePath(vg);
                nvgStroke(vg);
                nvgBeginPath(vg);
                nvgCircle(vg, 12f, 12f, 2.4f);
                nvgStroke(vg);
            }
            case CONFIGS, SAVE -> {
                // Floppy disk
                nvgBeginPath(vg);
                nvgMoveTo(vg, 5f, 4f); nvgLineTo(vg, 17f, 4f); nvgLineTo(vg, 19f, 6f);
                nvgLineTo(vg, 19f, 20f); nvgLineTo(vg, 5f, 20f); nvgClosePath(vg);
                nvgMoveTo(vg, 8f, 4f); nvgLineTo(vg, 8f, 10f); nvgLineTo(vg, 16f, 10f); nvgLineTo(vg, 16f, 4f);
                nvgMoveTo(vg, 8f, 20f); nvgLineTo(vg, 8f, 14f); nvgLineTo(vg, 16f, 14f); nvgLineTo(vg, 16f, 20f);
                nvgStroke(vg);
            }
            case SUN -> {
                nvgBeginPath(vg);
                nvgCircle(vg, 12f, 12f, 3.5f);
                nvgMoveTo(vg, 12f, 2.5f); nvgLineTo(vg, 12f, 4.5f);
                nvgMoveTo(vg, 12f, 19.5f); nvgLineTo(vg, 12f, 21.5f);
                nvgMoveTo(vg, 2.5f, 12f); nvgLineTo(vg, 4.5f, 12f);
                nvgMoveTo(vg, 19.5f, 12f); nvgLineTo(vg, 21.5f, 12f);
                nvgMoveTo(vg, 5.3f, 5.3f); nvgLineTo(vg, 6.7f, 6.7f);
                nvgMoveTo(vg, 17.3f, 17.3f); nvgLineTo(vg, 18.7f, 18.7f);
                nvgMoveTo(vg, 18.7f, 5.3f); nvgLineTo(vg, 17.3f, 6.7f);
                nvgMoveTo(vg, 6.7f, 17.3f); nvgLineTo(vg, 5.3f, 18.7f);
                nvgStroke(vg);
            }
            case MOON -> {
                // Crescent moon
                nvgBeginPath(vg);
                nvgArc(vg, 12f, 12f, 7.6f, 0.35f, (float) (Math.PI * 1.38), NVG_CW);
                nvgBezierTo(vg, 8.2f, 11.4f, 12.6f, 15.8f, 19.1f, 14.6f);
                nvgClosePath(vg);
                nvgStroke(vg);
            }
            case POWER -> {
                nvgBeginPath(vg);
                nvgMoveTo(vg, 12f, 3f); nvgLineTo(vg, 12f, 11f);
                nvgStroke(vg);
                nvgBeginPath(vg);
                nvgArc(vg, 12f, 12.5f, 7f, -0.78f, (float) (Math.PI + 0.78f), NVG_CW);
                nvgStroke(vg);
            }
            case KEYBOARD -> {
                nvgBeginPath(vg);
                nvgRoundedRect(vg, 3.5f, 6f, 17f, 12f, 2f);
                nvgMoveTo(vg, 7f, 10f); nvgLineTo(vg, 7.1f, 10f);
                nvgMoveTo(vg, 10f, 10f); nvgLineTo(vg, 10.1f, 10f);
                nvgMoveTo(vg, 13f, 10f); nvgLineTo(vg, 13.1f, 10f);
                nvgMoveTo(vg, 16f, 10f); nvgLineTo(vg, 16.1f, 10f);
                nvgMoveTo(vg, 8f, 14f); nvgLineTo(vg, 16f, 14f);
                nvgStroke(vg);
            }
            case GEAR -> {
                nvgBeginPath(vg);
                nvgCircle(vg, 12f, 12f, 3.0f);
                nvgStroke(vg);
                nvgBeginPath(vg);
                for (int i = 0; i < 6; i++) {
                    double a0 = i * (Math.PI / 3.0) - 0.24;
                    double a1 = i * (Math.PI / 3.0) + 0.24;
                    double a2 = (i + 0.5) * (Math.PI / 3.0) - 0.18;
                    double a3 = (i + 0.5) * (Math.PI / 3.0) + 0.18;
                    float x0 = 12f + (float) Math.cos(a0) * 8.6f;
                    float y0 = 12f + (float) Math.sin(a0) * 8.6f;
                    float x1 = 12f + (float) Math.cos(a1) * 8.6f;
                    float y1 = 12f + (float) Math.sin(a1) * 8.6f;
                    float x2 = 12f + (float) Math.cos(a2) * 6.5f;
                    float y2 = 12f + (float) Math.sin(a2) * 6.5f;
                    float x3 = 12f + (float) Math.cos(a3) * 6.5f;
                    float y3 = 12f + (float) Math.sin(a3) * 6.5f;
                    if (i == 0) nvgMoveTo(vg, x0, y0);
                    else nvgLineTo(vg, x0, y0);
                    nvgLineTo(vg, x1, y1);
                    nvgLineTo(vg, x2, y2);
                    nvgLineTo(vg, x3, y3);
                }
                nvgClosePath(vg);
                nvgStroke(vg);
            }
            case SEARCH -> {
                nvgBeginPath(vg);
                nvgCircle(vg, 10.5f, 10.5f, 5.5f);
                nvgMoveTo(vg, 15f, 15f); nvgLineTo(vg, 19.5f, 19.5f);
                nvgStroke(vg);
            }
            case CHECK -> {
                nvgBeginPath(vg);
                nvgMoveTo(vg, 3.2f, 8.1f);
                nvgLineTo(vg, 6.6f, 11.3f);
                nvgLineTo(vg, 12.9f, 4.9f);
                nvgStroke(vg);
            }
            case CHEVRON_DOWN -> {
                nvgBeginPath(vg);
                nvgMoveTo(vg, 8f, 10f);
                nvgLineTo(vg, 12f, 14f);
                nvgLineTo(vg, 16f, 10f);
                nvgStroke(vg);
            }
            case CONFIG_HERO -> {
                nvgBeginPath(vg);
                nvgRect(vg, 4.5f, 7.5f, 15f, 11f);
                nvgMoveTo(vg, 8f, 7.5f); nvgLineTo(vg, 8f, 4f); nvgLineTo(vg, 16f, 4f); nvgLineTo(vg, 16f, 7.5f);
                nvgMoveTo(vg, 8f, 12f); nvgLineTo(vg, 16f, 12f);
                nvgMoveTo(vg, 8f, 15.5f); nvgLineTo(vg, 13f, 15.5f);
                nvgStroke(vg);
            }
            case LOAD -> {
                nvgBeginPath(vg);
                nvgMoveTo(vg, 12f, 4f); nvgLineTo(vg, 12f, 15f);
                nvgMoveTo(vg, 8f, 11f); nvgLineTo(vg, 12f, 15f); nvgLineTo(vg, 16f, 11f);
                nvgMoveTo(vg, 5f, 19f); nvgLineTo(vg, 19f, 19f);
                nvgStroke(vg);
            }
            case DELETE -> {
                nvgBeginPath(vg);
                nvgMoveTo(vg, 5f, 7f); nvgLineTo(vg, 19f, 7f);
                nvgMoveTo(vg, 9f, 7f); nvgLineTo(vg, 9f, 4f); nvgLineTo(vg, 15f, 4f); nvgLineTo(vg, 15f, 7f);
                nvgMoveTo(vg, 17f, 7f); nvgLineTo(vg, 16f, 20f); nvgLineTo(vg, 8f, 20f); nvgLineTo(vg, 7f, 7f);
                nvgMoveTo(vg, 10.5f, 11f); nvgLineTo(vg, 10.5f, 16f);
                nvgMoveTo(vg, 13.5f, 11f); nvgLineTo(vg, 13.5f, 16f);
                nvgStroke(vg);
            }
        }
        nvgRestore(vg);
    }
}
