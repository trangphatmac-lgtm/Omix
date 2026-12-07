package cn.omix.ui.agent.harness;

import cn.omix.util.opai.render.IOUtility;
import cn.omix.util.opai.render.NVGRenderer;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.nanovg.NVGColor;
import org.lwjgl.nanovg.NVGPaint;
import org.lwjgl.system.MemoryStack;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.nanovg.NanoVG.*;

/**
 * Self-contained NanoVG drawing, typography, and official DeepSeek vector artwork toolkit
 * for {@link cn.omix.ui.agent.HarnessAgentScreen}.
 */
public final class HarnessNvg {
    // Official FishLogo SVG path (viewBox 23.16 x 17.04) from @deepseek-ai/dsh-client-ui-primitives
    public static final float WHALE_VIEW_W = 23.16f;
    public static final float WHALE_VIEW_H = 17.04f;
    public static final String FISH_LOGO_PATH =
            "M22.9168 1.43018C22.6713 1.31018 22.5658 1.53918 22.4223 1.65519C22.3733 1.69269 22.3318 1.74169 22.2903 1.78669C21.9317 2.1697 21.5127 2.42121 20.9657 2.39121C20.1657 2.34621 19.4827 2.59771 18.8787 3.20973C18.7502 2.45521 18.3236 2.0047 17.6746 1.71569C17.3351 1.56568 16.9916 1.41518 16.7536 1.08867C16.5876 0.856163 16.5421 0.597155 16.4591 0.341647C16.4061 0.187643 16.3536 0.0301382 16.1761 0.00363739C15.9836 -0.0263635 15.9081 0.135141 15.8326 0.270145C15.5306 0.822162 15.4136 1.43018 15.4251 2.0462C15.4516 3.43174 16.0366 4.53527 17.1991 5.3203C17.3311 5.4103 17.3651 5.5003 17.3236 5.63181C17.2441 5.90231 17.1501 6.16482 17.0671 6.43533C17.0141 6.60784 16.9351 6.64584 16.7501 6.57033C16.1121 6.30383 15.5611 5.90931 15.074 5.4328C14.2475 4.63328 13.5 3.75075 12.568 3.05973C12.349 2.89822 12.13 2.74822 11.9034 2.60522C10.9524 1.68169 12.028 0.923165 12.277 0.833162C12.5375 0.739159 12.3675 0.41615 11.5259 0.42015C10.6844 0.42365 9.91439 0.705658 8.93286 1.08117C8.78935 1.13767 8.63835 1.17867 8.48384 1.21267C7.59332 1.04367 6.66829 1.00617 5.70226 1.11517C3.88321 1.31768 2.43016 2.1777 1.36213 3.64575C0.0790928 5.4103 -0.222916 7.41536 0.146595 9.50642C0.535106 11.7105 1.66014 13.535 3.38869 14.9616C5.18125 16.4406 7.24581 17.1657 9.60138 17.0266C11.0319 16.9441 12.6245 16.7526 14.421 15.2321C14.874 15.4576 15.3496 15.5476 16.1381 15.6151C16.7456 15.6716 17.3306 15.5851 17.7836 15.4911C18.4931 15.3411 18.4441 14.6841 18.1876 14.5636C16.1081 13.595 16.5646 13.9891 16.1496 13.67C17.2061 12.42 18.8202 10.1979 19.3182 7.17235C19.3672 6.83834 19.4297 6.36783 19.4222 6.09732C19.4182 5.93231 19.4562 5.86831 19.6447 5.84931C20.1657 5.78931 20.6712 5.64681 21.1357 5.3913C22.4833 4.65528 23.0268 3.44624 23.1548 1.9972C23.1738 1.77569 23.1508 1.54668 22.9168 1.43018Z"
            + "M11.1749 14.4736C9.15936 12.889 8.18184 12.3675 7.77832 12.39C7.40081 12.4125 7.46881 12.8445 7.55182 13.126C7.63882 13.404 7.75182 13.5955 7.91033 13.8396C8.01983 14.0011 8.09533 14.2411 7.80083 14.4216C7.15181 14.8231 6.02327 14.2866 5.97027 14.2601C4.65673 13.4865 3.5587 12.4655 2.78467 11.069C2.03715 9.72493 1.60314 8.28289 1.53164 6.74384C1.51264 6.37233 1.62214 6.24082 1.99215 6.17332C2.47916 6.08332 2.98118 6.06432 3.46769 6.13582C5.52476 6.43633 7.27581 7.35586 8.74385 8.8129C9.58188 9.64243 10.2159 10.634 10.8689 11.6025C11.5634 12.631 12.3105 13.611 13.262 14.4146C13.598 14.6961 13.866 14.9101 14.1225 15.0681C13.349 15.1546 12.058 15.1731 11.1749 14.4746L11.1749 14.4736Z"
            + "M12.141 8.25988C12.141 8.09488 12.273 7.96338 12.439 7.96338C12.4765 7.96338 12.5105 7.97088 12.541 7.98188C12.5825 7.99688 12.6205 8.01938 12.6505 8.05338C12.7035 8.10588 12.7335 8.18088 12.7335 8.25988C12.7335 8.42489 12.6015 8.55639 12.4355 8.55639C12.2695 8.55639 12.141 8.42489 12.141 8.25988Z"
            + "M15.1415 9.79893C14.949 9.87793 14.7565 9.94544 14.5715 9.95294C14.2845 9.96794 13.9715 9.85143 13.8015 9.70893C13.5375 9.48742 13.3485 9.36342 13.2695 8.97691C13.2355 8.8119 13.2545 8.55639 13.2845 8.40989C13.3525 8.09438 13.277 7.89187 13.0545 7.70787C12.8735 7.55786 12.643 7.51636 12.39 7.51636C12.2955 7.51636 12.209 7.47486 12.1445 7.44136C12.039 7.38886 11.9519 7.25735 12.035 7.09585C12.0615 7.04335 12.19 6.91584 12.22 6.89334C12.5635 6.69784 12.9595 6.76184 13.326 6.90834C13.6655 7.04735 13.9225 7.30236 14.292 7.66287C14.6695 8.09838 14.7375 8.21838 14.9525 8.54539C15.1225 8.8009 15.277 9.06341 15.3831 9.36392C15.4471 9.55142 15.3641 9.70493 15.1415 9.79893Z";

    // Official BrandWordmark "deepseek" letter contours (x offset 26.95..121.52 in 24px height viewBox)
    private static final String[] DEEPSEEK_WORDMARK_PATHS = {
            "M68.416 18.2447H67.0501V16.1272H68.416C69.2619 16.1272 70.1166 15.9163 70.6671 15.3304C71.2181 14.7444 71.426 13.8455 71.426 12.9471C71.426 12.0487 71.2268 11.1498 70.6671 10.5643C70.1083 9.97831 69.2619 9.76744 68.416 9.76744C67.5701 9.76744 66.7154 9.97831 66.1639 10.5643C65.6129 11.1503 65.4049 12.0487 65.4049 12.9471V21.6435H63.009V7.6582H65.4049V8.54883H65.8442C65.8918 8.49393 65.9394 8.44728 65.9875 8.40064C66.5871 7.85353 67.5049 7.6582 68.4072 7.6582C69.8212 7.6582 71.2341 8.00998 72.1607 8.98662C73.0868 9.96325 73.4143 11.4632 73.4143 12.9558C73.4143 14.4485 73.0785 15.9406 72.1607 16.925C71.2424 17.9094 69.8212 18.2457 68.416 18.2457V18.2447Z",
            "M31.9551 8.03497H33.3204V10.1525H31.9551C31.1087 10.1525 30.2545 10.3633 29.7035 10.9493C29.1525 11.5353 28.945 12.4342 28.945 13.3326C28.945 14.231 29.1447 15.1294 29.7035 15.7154C30.2623 16.3014 31.1087 16.5122 31.9551 16.5122C32.8015 16.5122 33.6562 16.3014 34.2072 15.7154C34.7582 15.1294 34.9657 14.231 34.9657 13.3326V4.62842H37.3611V18.6219H34.9657V17.7313H34.5264C34.4783 17.7857 34.4307 17.8329 34.3826 17.8795C33.7835 18.4261 32.8652 18.6219 31.9629 18.6219C30.5494 18.6219 29.136 18.2707 28.2099 17.294C27.2838 16.3174 26.9563 14.817 26.9563 13.3248C26.9563 11.8327 27.2916 10.34 28.2099 9.35561C29.136 8.37898 30.5494 8.03497 31.9551 8.03497Z",
            "M49.3786 13.1431V13.9948H42.9984V12.2996H47.2305C47.1348 11.6825 46.9113 11.1043 46.5119 10.682C45.9371 10.0727 45.0503 9.85409 44.1723 9.85409C43.2943 9.85409 42.4076 10.0727 41.8328 10.682C41.258 11.2913 41.05 12.2213 41.05 13.1435C41.05 14.0658 41.2575 15.003 41.8328 15.6046C42.4076 16.2061 43.2939 16.433 44.1723 16.433C45.0508 16.433 45.9371 16.2143 46.5119 15.6046C46.5916 15.5186 46.6635 15.4248 46.7354 15.331H49.0992C48.8918 16.0657 48.5643 16.7299 48.0691 17.2454C47.111 18.2531 45.6339 18.6205 44.1723 18.6205C42.7108 18.6205 41.2337 18.2609 40.2755 17.2454C39.3174 16.2299 38.9661 14.6828 38.9661 13.1435C38.9661 11.6043 39.3096 10.0494 40.2755 9.04168C41.242 8.03396 42.7108 7.66663 44.1723 7.66663C45.6339 7.66663 47.111 8.02618 48.0691 9.04168C49.0351 10.0572 49.3786 11.6043 49.3786 13.1435V13.1431Z",
            "M61.4045 13.1431V13.9948H55.0243V12.2996H59.2564C59.1602 11.6825 58.9372 11.1043 58.5378 10.682C57.963 10.0727 57.0762 9.85409 56.1982 9.85409C55.3202 9.85409 54.4335 10.0727 53.8587 10.682C53.2839 11.2913 53.0759 12.2213 53.0759 13.1435C53.0759 14.0658 53.2834 15.003 53.8587 15.6046C54.4335 16.2061 55.3202 16.433 56.1982 16.433C57.0762 16.433 57.963 16.2143 58.5378 15.6046C58.6179 15.5186 58.6894 15.4248 58.7608 15.331H61.1251C60.9171 16.0657 60.5897 16.7299 60.0945 17.2454C59.1364 18.2531 57.6593 18.6205 56.1982 18.6205C54.7372 18.6205 53.2596 18.2609 52.3014 17.2454C51.3432 16.2299 50.9919 14.6828 50.9919 13.1435C50.9919 11.6043 51.3355 10.0494 52.3014 9.04168C53.2678 8.03396 54.7367 7.66663 56.1982 7.66663C57.6598 7.66663 59.1364 8.02618 60.0945 9.04168C61.061 10.0572 61.4045 11.6043 61.4045 13.1435V13.1431Z",
            "M80.242 18.6214C81.7035 18.6214 83.1801 18.4105 84.1383 17.809C85.0965 17.2075 85.4482 16.2931 85.4482 15.3869C85.4482 14.4807 85.1042 13.5585 84.1383 12.9647C83.1801 12.371 81.703 12.1518 80.242 12.1518C79.6186 12.1518 79.0438 12.0658 78.6366 11.8394C78.2294 11.6047 78.0778 11.2534 78.0778 10.9017C78.0778 10.5499 78.2216 10.1908 78.6366 9.9639C79.0438 9.72921 79.6749 9.65147 80.2973 9.65147C80.9198 9.65147 81.5509 9.73747 81.9591 9.9639C82.3663 10.1986 82.5179 10.5499 82.5179 10.9017H84.9531C84.9531 9.99499 84.6421 9.07327 83.7719 8.47951C82.9017 7.88576 81.5679 7.66663 80.2424 7.66663C78.9169 7.66663 77.5837 7.8775 76.713 8.47951C75.8427 9.08104 75.5308 9.99499 75.5308 10.9017C75.5308 11.8083 75.8423 12.73 76.713 13.3238C77.5832 13.9176 78.9165 14.1367 80.2424 14.1367C80.929 14.1367 81.688 14.2227 82.1428 14.4491C82.5985 14.676 82.7579 15.0351 82.7579 15.3869C82.7579 15.7387 82.5985 16.0977 82.1428 16.3246C81.688 16.5511 80.9931 16.6371 80.3066 16.6371C79.62 16.6371 78.9169 16.5511 78.4694 16.3246C78.0224 16.0982 77.8543 15.7387 77.8543 15.3869H75.0435C75.0435 16.2935 75.3865 17.2153 76.3534 17.809C77.3194 18.4028 78.7809 18.6214 80.2424 18.6214H80.242Z",
            "M97.4733 13.1431V13.9948H91.0932V12.2996H95.3252C95.23 11.6825 95.006 11.1043 94.6071 10.682C94.0313 10.0727 93.1456 9.85409 92.2666 9.85409C91.3876 9.85409 90.5018 10.0727 89.927 10.682C89.3522 11.2913 89.1452 12.2213 89.1452 13.1435C89.1452 14.0658 89.3522 15.003 89.927 15.6046C90.5018 16.2061 91.3886 16.433 92.2666 16.433C93.1446 16.433 94.0313 16.2143 94.6071 15.6046C94.6863 15.5186 94.7587 15.4248 94.8301 15.331H97.1935C96.9855 16.0657 96.6585 16.7299 96.1639 17.2454C95.2057 18.2531 93.7281 18.6205 92.2666 18.6205C90.805 18.6205 89.3284 18.2609 88.3703 17.2454C87.4121 16.2299 87.0613 14.6828 87.0613 13.1435C87.0613 11.6043 87.4043 10.0494 88.3703 9.04168C89.3367 8.03396 90.806 7.66663 92.2666 7.66663C93.7272 7.66663 95.2057 8.02618 96.1639 9.04168C97.1298 10.0572 97.4729 11.6043 97.4729 13.1435L97.4733 13.1431Z",
            "M109.499 13.1431V13.9948H103.119V12.2996H107.351C107.256 11.6825 107.032 11.1043 106.632 10.682C106.057 10.0727 105.172 9.85409 104.293 9.85409C103.414 9.85409 102.528 10.0727 101.953 10.682C101.378 11.2913 101.17 12.2213 101.17 13.1435C101.17 14.0658 101.378 15.003 101.953 15.6046C102.528 16.2061 103.415 16.433 104.293 16.433C105.171 16.433 106.057 16.2143 106.632 15.6046C106.712 15.5186 106.784 15.4248 106.856 15.331H109.22C109.012 16.0657 108.685 16.7299 108.19 17.2454C107.231 18.2531 105.754 18.6205 104.293 18.6205C102.831 18.6205 101.355 18.2609 100.396 17.2454C99.4382 16.2299 99.0864 14.6828 99.0864 13.1435C99.0864 11.6043 99.4295 10.0494 100.396 9.04168C101.362 8.03396 102.832 7.66663 104.293 7.66663C105.754 7.66663 107.231 8.02618 108.19 9.04168C109.156 10.0572 109.499 11.6043 109.499 13.1435V13.1431Z",
            "M113.5 4.62817H111.104V18.6217H113.5V4.62817Z",
            "M117.589 12.8154L121.517 18.6208H118.554L114.625 12.8154L118.554 8.15088H121.517L117.589 12.8154Z"
    };

    private static final List<SvgOp> WHALE_OPS = parseSvgPath(FISH_LOGO_PATH, true);
    private static final List<List<SvgOp>> WORDMARK_OPS;

    static {
        List<List<SvgOp>> list = new ArrayList<>();
        for (String p : DEEPSEEK_WORDMARK_PATHS) {
            list.add(parseSvgPath(p, false));
        }
        WORDMARK_OPS = List.copyOf(list);
    }

    // Keep direct ByteBuffers strongly referenced for the life of the JVM (required by nvgCreateFontMem).
    private static volatile ByteBuffer bufRegular;
    private static volatile ByteBuffer bufMedium;
    private static volatile ByteBuffer bufBold;
    private static volatile ByteBuffer bufCjk;
    private static volatile ByteBuffer bufIcon;
    private static volatile boolean preloadStarted;

    private static long boundVg = 0;
    private static int fontRegular = -1;
    private static int fontMedium = -1;
    private static int fontBold = -1;
    private static int fontIcon = -1;
    private static boolean cjkAttached = false;

    /**
     * Pre-reads bundled TTF font resources on a background daemon thread during client startup
     * so the first frame of {@link cn.omix.ui.agent.HarnessAgentScreen} never blocks on disk/JAR I/O.
     */
    public static void preloadAsync() {
        if (preloadStarted) return;
        preloadStarted = true;
        Thread loader = new Thread(() -> {
            try {
                if (bufRegular == null) bufRegular = loadFontBytes("assets/omix/font/codex/figtree-regular.ttf");
                if (bufMedium == null) bufMedium = loadFontBytes("assets/omix/font/codex/figtree-medium.ttf");
                if (bufBold == null) bufBold = loadFontBytes("assets/omix/font/codex/figtree-bold.ttf");
                if (bufIcon == null) bufIcon = loadFontBytes("assets/omix/font/codex/lucide.ttf");
                if (bufCjk == null) bufCjk = loadFontBytes("assets/omix/fonts/MiSans-Medium.ttf");
            } catch (Throwable ignored) {
            }
        }, "Omix-Harness-FontPreload");
        loader.setDaemon(true);
        loader.start();
    }

    private static final NVGColor COLOR_A = NVGColor.create();
    private static final NVGColor COLOR_B = NVGColor.create();
    private static final NVGPaint PAINT = NVGPaint.create();

    private HarnessNvg() {
    }

    public static long vg() {
        long vg = NVGRenderer.getContext();
        ensureFonts(vg);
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

    public static int icon() {
        vg();
        return fontIcon;
    }

    private static void ensureFonts(long vg) {
        if (boundVg != vg || fontRegular < 0) {
            preloadAsync();
            if (bufRegular == null) bufRegular = loadFontBytes("assets/omix/font/codex/figtree-regular.ttf");
            if (bufMedium == null) bufMedium = loadFontBytes("assets/omix/font/codex/figtree-medium.ttf");
            if (bufBold == null) bufBold = loadFontBytes("assets/omix/font/codex/figtree-bold.ttf");
            if (bufIcon == null) bufIcon = loadFontBytes("assets/omix/font/codex/lucide.ttf");
            fontRegular = nvgCreateFontMem(vg, "harness-reg", bufRegular, false);
            fontMedium = nvgCreateFontMem(vg, "harness-med", bufMedium, false);
            fontBold = nvgCreateFontMem(vg, "harness-bold", bufBold, false);
            fontIcon = nvgCreateFontMem(vg, "harness-icon", bufIcon, false);
            boundVg = vg;
            cjkAttached = false;
        }
        // Attach the 7.7 MB CJK fallback as soon as background preload finishes without blocking the render thread.
        if (!cjkAttached) {
            ByteBuffer cjk = bufCjk;
            if (cjk != null) {
                int cjkId = nvgCreateFontMem(vg, "harness-cjk", cjk, false);
                if (cjkId >= 0) {
                    nvgAddFallbackFontId(vg, fontRegular, cjkId);
                    nvgAddFallbackFontId(vg, fontMedium, cjkId);
                    nvgAddFallbackFontId(vg, fontBold, cjkId);
                }
                cjkAttached = true;
            }
        }
    }

    private static ByteBuffer loadFontBytes(String resource) {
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
            in = HarnessNvg.class.getClassLoader().getResourceAsStream(resource);
        }
        if (in == null) {
            throw new IllegalStateException("Missing bundled Harness font resource: " + resource);
        }
        try (InputStream stream = in) {
            return IOUtility.ioResourceToByteBuffer(stream, 512 * 1024);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read font resource: " + resource, e);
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

    // ---- geometry & shapes --------------------------------------------------------------------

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

    public static void dashedRoundedRect(float x, float y, float w, float h, float r, float dash, float gap, int argb) {
        if (w <= 0 || h <= 0 || alpha(argb) == 0) return;
        float step = dash + gap;
        // Top & bottom straight segments
        for (float px = x + r; px < x + w - r; px += step) {
            float seg = Math.min(dash, (x + w - r) - px);
            rect(px, y, seg, 1f, argb);
            rect(px, y + h - 1f, seg, 1f, argb);
        }
        // Left & right straight segments
        for (float py = y + r; py < y + h - r; py += step) {
            float seg = Math.min(dash, (y + h - r) - py);
            rect(x, py, 1f, seg, argb);
            rect(x + w - 1f, py, 1f, seg, argb);
        }
        // Subtle corner arcs
        long vg = vg();
        float[][] corners = {
                {x + r, y + r, (float) Math.PI, (float) (Math.PI * 1.5)},
                {x + w - r, y + r, (float) (Math.PI * 1.5), (float) (Math.PI * 2.0)},
                {x + w - r, y + h - r, 0f, (float) (Math.PI * 0.5)},
                {x + r, y + h - r, (float) (Math.PI * 0.5), (float) Math.PI}
        };
        for (float[] c : corners) {
            nvgBeginPath(vg);
            nvgArc(vg, c[0], c[1], Math.max(1f, r - 0.5f), c[2] + 0.25f, c[3] - 0.25f, NVG_CW);
            nvgStrokeWidth(vg, 1f);
            nvgStrokeColor(vg, nvgColor(argb, COLOR_A));
            nvgStroke(vg);
        }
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

    public static void spinner(float cx, float cy, float radius, float strokeWidth, int trackArgb, int headArgb) {
        strokeCircle(cx, cy, radius, strokeWidth, trackArgb);
        long vg = vg();
        float angle = (float) ((System.currentTimeMillis() % 1100L) / 1100.0 * Math.PI * 2.0);
        nvgBeginPath(vg);
        nvgArc(vg, cx, cy, radius, angle, angle + 1.85f, NVG_CW);
        nvgStrokeWidth(vg, strokeWidth);
        nvgLineCap(vg, NVG_ROUND);
        nvgStrokeColor(vg, nvgColor(headArgb, COLOR_A));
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

    // ---- official DeepSeek vector brand artwork -----------------------------------------------

    /**
     * Draws the exact vector DeepSeek Whale logo at {@code (x, y)} with the given pixel {@code width}
     * (height maintains the official {@code 23.16 : 17.04} aspect ratio).
     */
    public static float drawWhaleLogo(float x, float y, float width, int argb) {
        float scale = width / WHALE_VIEW_W;
        float height = WHALE_VIEW_H * scale;
        if (width <= 0 || alpha(argb) == 0) return height;
        long vg = vg();
        nvgSave(vg);
        nvgTranslate(vg, x, y);
        nvgScale(vg, scale, scale);
        nvgBeginPath(vg);
        emitOps(vg, WHALE_OPS);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgFill(vg);
        nvgRestore(vg);
        return height;
    }

    /**
     * Draws the full sidebar header brand: Whale logo + official {@code deepseek} vector wordmark + {@code HARNESS} badge.
     */
    public static void drawBrandHeader(float x, float y, float height, int primaryColor, int invertedColor) {
        long vg = vg();
        float scale = height / 24f;
        // 1. Whale mark (y offset 3.52 in 24px viewBox)
        drawWhaleLogo(x, y + 3.52f * scale, WHALE_VIEW_W * scale, primaryColor);

        // 2. Official "deepseek" vector letters
        nvgSave(vg);
        nvgTranslate(vg, x + 2f * scale, y);
        nvgScale(vg, scale, scale);
        for (List<SvgOp> letter : WORDMARK_OPS) {
            nvgBeginPath(vg);
            emitOps(vg, letter);
            nvgFillColor(vg, nvgColor(primaryColor, COLOR_A));
            nvgFill(vg);
        }
        nvgRestore(vg);

        // 3. Official "HARNESS" rounded pill badge (x=129.35, y=5.5, w=52, h=14, rx=2.5 in 24px viewBox)
        float bx = x + 131.0f * scale;
        float by = y + 5.3f * scale;
        float bw = 54.0f * scale;
        float bh = 14.2f * scale;
        roundedRect(bx, by, bw, bh, 3.0f * scale, primaryColor);
        textCentered(bold(), "HARNESS", bx + bw * 0.5f, by + bh * 0.5f + 0.3f * scale, 8.8f * scale, invertedColor);
    }

    // ---- typography & icons -------------------------------------------------------------------

    public static void text(int fontId, String str, float x, float cy, float size, int argb) {
        if (str == null || str.isEmpty() || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextAlign(vg, NVG_ALIGN_LEFT | NVG_ALIGN_MIDDLE);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, x, cy, str);
    }

    public static void textTop(int fontId, String str, float x, float topY, float size, int argb) {
        if (str == null || str.isEmpty() || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextAlign(vg, NVG_ALIGN_LEFT | NVG_ALIGN_TOP);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, x, topY, str);
    }

    public static void textCentered(int fontId, String str, float cx, float cy, float size, int argb) {
        if (str == null || str.isEmpty() || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextAlign(vg, NVG_ALIGN_CENTER | NVG_ALIGN_MIDDLE);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, cx, cy, str);
    }

    public static void textRight(int fontId, String str, float rightX, float cy, float size, int argb) {
        if (str == null || str.isEmpty() || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        nvgTextAlign(vg, NVG_ALIGN_RIGHT | NVG_ALIGN_MIDDLE);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, rightX, cy, str);
    }

    public static void drawIcon(char iconChar, float cx, float cy, float size, int argb) {
        if (iconChar == 0 || alpha(argb) == 0) return;
        long vg = vg();
        nvgFontFaceId(vg, fontIcon);
        nvgFontSize(vg, size);
        nvgTextAlign(vg, NVG_ALIGN_CENTER | NVG_ALIGN_MIDDLE);
        nvgFillColor(vg, nvgColor(argb, COLOR_A));
        nvgText(vg, cx, cy, String.valueOf(iconChar));
    }

    public static float textWidth(int fontId, String str, float size) {
        if (str == null || str.isEmpty()) return 0f;
        long vg = vg();
        nvgFontFaceId(vg, fontId);
        nvgFontSize(vg, size);
        return nvgTextBounds(vg, 0f, 0f, str, (FloatBuffer) null);
    }

    public static String ellipsize(int fontId, String str, float size, float maxWidth) {
        if (str == null || str.isEmpty()) return "";
        if (maxWidth <= 4f) return "";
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

    public static List<String> wrapLines(int fontId, String text, float size, float maxWidth) {
        List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            result.add("");
            return result;
        }
        String clean = text.replace("\r\n", "\n").replace('\r', '\n');
        for (String paragraph : clean.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                result.add("");
                continue;
            }
            if (maxWidth <= 8f || textWidth(fontId, paragraph, size) <= maxWidth) {
                result.add(paragraph);
                continue;
            }
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < paragraph.length(); ) {
                int cp = paragraph.codePointAt(i);
                int charCount = Character.charCount(cp);
                line.appendCodePoint(cp);
                if (line.length() > charCount && textWidth(fontId, line.toString(), size) > maxWidth) {
                    line.setLength(line.length() - charCount);
                    result.add(line.toString());
                    line.setLength(0);
                    line.appendCodePoint(cp);
                }
                i += charCount;
            }
            if (!line.isEmpty()) {
                result.add(line.toString());
            }
        }
        return result;
    }

    // ---- SVG Path pre-compiler (supports M, L, H, V, C, Z) ------------------------------------

    public record SvgOp(char cmd, float a, float b, float c, float d, float e, float f, int winding) {
    }

    private static void emitOps(long vg, List<SvgOp> ops) {
        for (SvgOp op : ops) {
            switch (op.cmd()) {
                case 'M' -> nvgMoveTo(vg, op.a(), op.b());
                case 'L' -> nvgLineTo(vg, op.a(), op.b());
                case 'C' -> nvgBezierTo(vg, op.a(), op.b(), op.c(), op.d(), op.e(), op.f());
                case 'Z' -> {
                    nvgClosePath(vg);
                    nvgPathWinding(vg, op.winding());
                }
            }
        }
    }

    public static List<SvgOp> parseSvgPath(String d, boolean holesAfterFirstSubpath) {
        List<SvgOp> ops = new ArrayList<>();
        int i = 0;
        int n = d.length();
        char cmd = 0;
        float cx = 0f, cy = 0f;
        float sx = 0f, sy = 0f;
        int subpathIndex = -1;

        while (i < n) {
            while (i < n && (Character.isWhitespace(d.charAt(i)) || d.charAt(i) == ',')) i++;
            if (i >= n) break;
            char ch = d.charAt(i);
            if (Character.isLetter(ch)) {
                cmd = ch;
                i++;
                if (cmd == 'Z' || cmd == 'z') {
                    int winding = (holesAfterFirstSubpath && subpathIndex > 0) ? NVG_HOLE : NVG_SOLID;
                    ops.add(new SvgOp('Z', 0, 0, 0, 0, 0, 0, winding));
                    cx = sx;
                    cy = sy;
                    continue;
                }
            }
            switch (cmd) {
                case 'M' -> {
                    float[] x = readFloat(d, i); i = (int) x[1];
                    float[] y = readFloat(d, i); i = (int) y[1];
                    cx = sx = x[0];
                    cy = sy = y[0];
                    subpathIndex++;
                    ops.add(new SvgOp('M', cx, cy, 0, 0, 0, 0, 0));
                    cmd = 'L'; // implicit subsequent coordinate pairs are LineTo
                }
                case 'L' -> {
                    float[] x = readFloat(d, i); i = (int) x[1];
                    float[] y = readFloat(d, i); i = (int) y[1];
                    cx = x[0];
                    cy = y[0];
                    ops.add(new SvgOp('L', cx, cy, 0, 0, 0, 0, 0));
                }
                case 'H' -> {
                    float[] x = readFloat(d, i); i = (int) x[1];
                    cx = x[0];
                    ops.add(new SvgOp('L', cx, cy, 0, 0, 0, 0, 0));
                }
                case 'V' -> {
                    float[] y = readFloat(d, i); i = (int) y[1];
                    cy = y[0];
                    ops.add(new SvgOp('L', cx, cy, 0, 0, 0, 0, 0));
                }
                case 'C' -> {
                    float[] x1 = readFloat(d, i); i = (int) x1[1];
                    float[] y1 = readFloat(d, i); i = (int) y1[1];
                    float[] x2 = readFloat(d, i); i = (int) x2[1];
                    float[] y2 = readFloat(d, i); i = (int) y2[1];
                    float[] x = readFloat(d, i); i = (int) x[1];
                    float[] y = readFloat(d, i); i = (int) y[1];
                    cx = x[0];
                    cy = y[0];
                    ops.add(new SvgOp('C', x1[0], y1[0], x2[0], y2[0], cx, cy, 0));
                }
                default -> i++;
            }
        }
        try (MemoryStack ignored = MemoryStack.stackPush()) {
            return List.copyOf(ops);
        }
    }

    private static float[] readFloat(String s, int idx) {
        int n = s.length();
        while (idx < n && (Character.isWhitespace(s.charAt(idx)) || s.charAt(idx) == ',')) idx++;
        int start = idx;
        if (idx < n && (s.charAt(idx) == '+' || s.charAt(idx) == '-')) idx++;
        boolean sawDot = false;
        while (idx < n) {
            char c = s.charAt(idx);
            if (c >= '0' && c <= '9') {
                idx++;
            } else if (c == '.' && !sawDot) {
                sawDot = true;
                idx++;
            } else if ((c == 'e' || c == 'E') && idx + 1 < n) {
                idx++;
                if (s.charAt(idx) == '+' || s.charAt(idx) == '-') idx++;
            } else {
                break;
            }
        }
        float val = start < idx ? Float.parseFloat(s.substring(start, idx)) : 0f;
        return new float[]{val, idx};
    }
}
