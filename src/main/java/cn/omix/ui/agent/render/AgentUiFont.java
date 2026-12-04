package cn.omix.ui.agent.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Style;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/**
 * Baked TrueType faces from {@code assets/omix/font/codex/}: Figtree + MiSans CJK + Lucide icons,
 * ported 1:1 from CodexClickgui's {@code UiFont} for Minecraft 1.21.11.
 */
public enum AgentUiFont {
    SMALL("small", 15),
    BODY("body", 17),
    SEMIBOLD("semibold", 17),
    TITLE("title", 22),
    HERO("hero", 34),
    ICON_S("icon_s", 18),
    ICON_M("icon_m", 20),
    ICON_L("icon_l", 22),
    // ZCode window logical faces
    Z_SMALL("z_small", 12),
    Z_MEDIUM("z_medium", 15),
    Z_BOLD("z_bold", 15),
    Z_HERO("z_hero", 30),
    Z_ICON("z_icon", 14),
    Z_ICON_XS("z_icon_xs", 11);

    private static int scaleIndex = 1;

    private static final float BASELINE = 7;
    private static final float TEXT_MIDDLE = 0.37f;
    private static final float ICON_MIDDLE = 0.5f;
    private static final float CAP_RATIO = 0.73f;
    private static final float TOP_PAD_RATIO = 0.20f;

    private final float size;
    private final Style[] styles = new Style[Baked.SCALES.length];

    AgentUiFont(String face, float size) {
        this.size = size;
        for (int i = 0; i < Baked.SCALES.length; i++) {
            Identifier id = Identifier.of("omix", "codex/" + face + "_" + Baked.KEYS[i]);
            styles[i] = Style.EMPTY.withFont(new StyleSpriteSource.Font(id));
        }
    }

    /** Selects the largest baked scale not above {@code maxScale} (at least the smallest one). */
    public static float useScale(float maxScale) {
        int chosen = 0;
        for (int i = 0; i < Baked.SCALES.length; i++) {
            if (Baked.SCALES[i] <= maxScale + 1.0e-4f) chosen = i;
        }
        scaleIndex = chosen;
        return Baked.SCALES[chosen];
    }

    public static float useGuiScale() {
        return useScale(Math.max(1.0f, (float) MinecraftClient.getInstance().getWindow().getScaleFactor()));
    }

    public static float scale() {
        return Baked.SCALES[scaleIndex];
    }

    public float size() {
        return size;
    }

    public float lineHeight() {
        return size * 1.2f;
    }

    public void drawInBox(DrawContext g, String text, float x, float top, float height, int color) {
        float cap = size * CAP_RATIO;
        draw(g, text, x, top + (height - cap) * 0.5f - size * TOP_PAD_RATIO, color);
    }

    public Text text(String text) {
        return Text.literal(text).setStyle(styles[scaleIndex]);
    }

    public float width(String text) {
        if (text == null) return 0;
        return MinecraftClient.getInstance().textRenderer.getWidth(text(text));
    }

    public void draw(DrawContext g, String text, float x, float y, int color) {
        if (text == null || AgentRender2D.alpha(color) == 0 || text.isEmpty()) return;
        float s = scale();
        g.getMatrices().pushMatrix();
        g.getMatrices().translate(Math.round(x * s) / s, Math.round(y * s) / s);
        g.drawText(MinecraftClient.getInstance().textRenderer, text(text), 0, 0, color, false);
        g.getMatrices().popMatrix();
    }

    public void drawMiddle(DrawContext g, String text, float x, float centerY, int color) {
        draw(g, text, x, centerY - BASELINE + size * TEXT_MIDDLE, color);
    }

    public void drawCentered(DrawContext g, String text, float centerX, float centerY, int color) {
        drawMiddle(g, text, centerX - width(text) / 2, centerY, color);
    }

    public void drawRight(DrawContext g, String text, float right, float centerY, int color) {
        drawMiddle(g, text, right - width(text), centerY, color);
    }

    public void icon(DrawContext g, char icon, float centerX, float centerY, int color) {
        String glyph = String.valueOf(icon);
        draw(g, glyph, centerX - width(glyph) / 2, centerY - BASELINE + size * ICON_MIDDLE, color);
    }

    public String ellipsize(String text, float maxWidth) {
        if (text == null) return "";
        if (width(text) <= maxWidth) return text;
        int end = 0;
        float acc = width("…");
        for (int i = 0; i < text.length(); i++) {
            float advance = width(String.valueOf(text.charAt(i)));
            if (acc + advance > maxWidth) break;
            acc += advance;
            end = i + 1;
        }
        return text.substring(0, end) + "…";
    }

    private static final class Baked {
        static final float[] SCALES = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 4.0f};
        static final String[] KEYS = {"75", "100", "125", "150", "200", "300", "400"};
    }
}
