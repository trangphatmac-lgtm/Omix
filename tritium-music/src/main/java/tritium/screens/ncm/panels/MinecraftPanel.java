package tritium.screens.ncm.panels;

import tritium.desktop.input.DesktopKeyboard;
import tritium.desktop.*;
import tritium.desktop.minecraft.MinecraftConnectionManager;
import tritium.i18n.I18n;
import tritium.management.FontManager;
import tritium.minecraft.protocol.HudConfig;
import tritium.rendering.material.UiMaterials;
import tritium.rendering.ui.AbstractWidget;
import tritium.rendering.ui.StrokeIcons;
import tritium.rendering.ui.container.ScrollPanel;
import tritium.screens.ncm.NCMPanel;
import java.util.*;
import java.util.function.*;

/** Desktop controls; layout actions open the in-game HUD editor. */
public final class MinecraftPanel extends NCMPanel {
    private final MinecraftConnectionManager connection = DesktopAppState.minecraft();
    private final MinecraftPreferences preferences = DesktopAppState.preferences().minecraft();
    private final List<ModuleCard> cards = new ArrayList<>();
    private ModuleCard recording;
    private final Grid grid = new Grid();

    @Override public void onInit() {
        getChildren().clear(); cards.clear(); grid.getChildren().clear(); recording = null;
        preferences.ensureInitialized(DesktopAppState.preferences());
        Header header = new Header();
        addChild(header); addChild(grid);
        cards.add(new ModuleCard("musicInfo", "settings.infoHud", 0));
        cards.add(new ModuleCard("musicLyrics", "settings.lyricsHud", 1));
        cards.add(new ModuleCard("musicSpectrum", "settings.spectrumHud", 0));
        cards.add(new ModuleCard("musicToast", "minecraft.toast", 1));
        cards.add(new ModuleCard("worldLyrics", "minecraft.worldLyrics", 0));
        cards.add(new ModuleCard("disconnect", "minecraft.disconnect", 1));
        cards.add(new ModuleCard("editHud", "minecraft.editHud", 1));
        for (ModuleCard card : cards) grid.addChild(card);
        setBeforeRenderCallback(() -> {
            double top = 72;
            grid.setBounds(24, top, Math.max(0, getWidth() - 48), Math.max(0, getHeight() - top - scrollBottomInset(24)));
        });
    }
    @Override public void onRender(double mouseX, double mouseY) { }
    public boolean captureKey(int key) {
        if (recording == null) return false;
        if (key == DesktopKeyboard.KEY_NONE || DesktopKeyboard.isRepeatEvent()) return true;
        if (key != DesktopKeyboard.KEY_ESCAPE) {
            int binding = key == DesktopKeyboard.KEY_DELETE || key == DesktopKeyboard.KEY_BACK ? 0 : key;
            String id = recording.id;
            preferences.update(c -> {
                if (id.equals("disconnect")) c.disconnectKey = binding;
                else if (id.equals("editHud")) c.editKey = binding;
                else c.find(id).key = binding;
            });
        }
        recording = null; return true;
    }
    private static String text(String key) { return I18n.text(key); }
    public static final class OpenButton extends AbstractWidget<OpenButton> {
        public OpenButton() {
            setBounds(100, 48); setShouldOverrideMouseCursor(true);
            setBeforeRenderCallback(() -> setBounds(getParentWidth(), 48));
            setOnClickCallback((x, y, button) -> { if (button != 0) return false; DesktopAppState.minecraft().open(); return true; });
        }
        @Override public void onRender(double x, double y) {
            UiMaterials.control(getX(), getY(), getWidth(), getHeight(), 10, reAlpha(AppTheme.settingsSurface(), getAlpha()));
            double centerY = getY() + getHeight() * .5;
            FontManager.pf16bold.drawCenteredStringVertical("Minecraft", getX() + 16, centerY, reAlpha(AppTheme.foreground(), getAlpha()));
            String action = text("minecraft.open");
            double w = FontManager.pf14bold.getStringWidthD(action) + 24;
            UiMaterials.control(getX() + getWidth() - w - 12, centerY - 13, w, 26, 8, reAlpha(AppTheme.accent(), getAlpha()));
            FontManager.pf14bold.drawCenteredString(action, getX() + getWidth() - w / 2 - 12,
                    centerY - FontManager.pf14bold.getFontHeight() * .5, reAlpha(AppTheme.onAccent(), getAlpha()));
        }
    }

    private final class Header extends AbstractWidget<Header> {
        Header() {
            setClickable(false);
            setBeforeRenderCallback(() -> setBounds(24, 24, Math.max(0, getParentWidth() - 48), 44));
        }

        @Override public void onRender(double mx, double my) {
            FontManager.pf32.drawCenteredStringVertical("Minecraft", getX(), getY() + 22,
                    reAlpha(AppTheme.foreground(), getAlpha()));
            double left = getX() + FontManager.pf32.getStringWidthD("Minecraft") + 24;
            double width = FontManager.pf14bold.getStringWidthD("Lyric") + 24;
            UiMaterials.control(left, getY() + 7, width, 30, 8, reAlpha(AppTheme.accent(), getAlpha() * .16f));
            FontManager.pf14bold.drawCenteredString("Lyric", left + width / 2,
                    getY() + (44 - FontManager.pf14bold.getFontHeight()) / 2, reAlpha(AppTheme.accent(), getAlpha()));
        }
    }

    private final class Grid extends ScrollPanel {
        private double layoutCards(boolean position) {
            boolean two = getWidth() >= 664; double width = two ? (getWidth() - 24) / 2 : getWidth();
            double[] bottom = new double[2];
            for (ModuleCard card : cards) {
                int column = two ? card.column : 0;
                card.measure(width);
                if (position) card.setPosition(column * (width + 24), bottom[column] - actualScrollOffset);
                bottom[column] += card.getHeight() + 16;
            }
            return Math.max(0, Math.max(bottom[0], bottom[1]) - 16);
        }
        @Override protected double getChildrenHeightSum() { return layoutCards(false); }
        @Override public void alignChildren() { super.alignChildren(); layoutCards(true); }
    }

    private final class ModuleCard extends AbstractWidget<ModuleCard> {
        private final String id, title;
        private final int column;
        private boolean expanded;
        private final Map<AbstractWidget<?>, BooleanSupplier> conditions = new IdentityHashMap<>();
        private double keyX, keyWidth;
        ModuleCard(String id, String title, int column) {
            this.id = id; this.title = title; this.column = column;
            setShouldOverrideMouseCursor(true); buildRows();
            for (AbstractWidget<?> row : getChildren())
                row.setBeforeRenderCallback(() -> row.setBounds(Math.max(0, getWidth() - 20), row.getHeight()));
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || y >= 64) return false;
                if (y < 42 && x >= keyX && x <= keyX + keyWidth) { recording = recording == this ? null : this; return true; }
                if (y < 42 && x >= getWidth() - 64) {
                    if (id.equals("disconnect")) connection.setConnected(!connection.connected());
                    else if (id.equals("editHud")) connection.setEditing(!connection.editing());
                    else preferences.update(c -> { var m = c.find(id); m.enabled = !m.enabled; });
                } else if (expandable()) expanded = !expanded;
                else return false;
                return true;
            });
        }
        private boolean expandable() { return !id.equals("disconnect"); }
        private HudConfig.Module module() { return preferences.snapshot().find(id); }
        private void edit(Consumer<HudConfig.Module> edit) { preferences.update(c -> edit.accept(c.find(id))); }
        void measure(double width) {
            if (!expandable()) expanded = false;
            double y = 64;
            for (AbstractWidget<?> row : getChildren()) {
                boolean visible = expanded && (!conditions.containsKey(row) || conditions.get(row).getAsBoolean());
                if (!visible && row instanceof SettingsPanel.TextRow textRow) textRow.unfocus();
                if (row instanceof SettingsPanel.HintRow hint) hint.measure(Math.max(0, width - 20));
                row.setHidden(!visible); row.setBounds(Math.max(0, width - 20), row.getHeight()); row.setPosition(10, y);
                if (visible) y += row.getHeight() + 6;
            }
            setBounds(width, expanded ? y + 4 : 64);
        }
        @Override public void onRender(double mx, double my) {
            int surface = AppTheme.color(0xff111111, 0xfff7f7f7);
            UiMaterials.surface(getX(), getY(), getWidth(), getHeight(), 16, reAlpha(surface, getAlpha()));
            String labelKey = id.equals("disconnect") && !connection.connected() ? "minecraft.connect" : title;
            String label = FontManager.pf25bold.trim(text(labelKey), Math.max(60, getWidth() - 150));
            FontManager.pf25bold.drawString(label, getX() + 16, getY() + 18, reAlpha(AppTheme.foreground(), getAlpha()));
            HudConfig config = preferences.snapshot();
            int key = id.equals("disconnect") ? config.disconnectKey : id.equals("editHud") ? config.editKey : config.find(id).key;
            String keyText = recording == this ? "…" : key == 0 ? "NONE" : DesktopKeyboard.getKeyName(key);
            if (keyText == null) keyText = "NONE";
            keyX = 24 + FontManager.pf25bold.getStringWidthD(label);
            keyWidth = Math.min(72, FontManager.pf14bold.getStringWidthD(keyText) + 14);
            UiMaterials.control(getX() + keyX, getY() + 16, keyWidth, 18, 4, reAlpha(AppTheme.accent(), getAlpha() * .16f));
            FontManager.pf14bold.drawCenteredString(FontManager.pf14bold.trim(keyText, keyWidth - 8), getX() + keyX + keyWidth / 2, getY() + 21, reAlpha(AppTheme.accent(), getAlpha()));
            double right = getX() + getWidth() - 48;
            if (id.equals("disconnect")) {
                UiMaterials.control(right - 10, getY() + 16, 42, 20, 6, reAlpha(AppTheme.accent(), getAlpha()));
                FontManager.pf14bold.drawCenteredString(text("common.run"), right + 11, getY() + 22, reAlpha(AppTheme.onAccent(), getAlpha()));
            } else {
                drawToggle(id.equals("editHud") ? connection.editing() : config.find(id).enabled);
            }
            if (recording == this) FontManager.pf14bold.drawString(text("minecraft.keyHint"), getX() + 16, getY() + 46, reAlpha(AppTheme.accent(), getAlpha()));
            if (expandable()) {
                StrokeIcons.chevron(getX() + getWidth() / 2, getY() + 52, 8, 4, expanded, 1.25,
                        reAlpha(AppTheme.foreground(), getAlpha() * .6f));
            }
        }
        private void drawToggle(boolean on) {
            double right = getX() + getWidth() - 48;
            UiMaterials.control(right, getY() + 22, 24, 10, 5, reAlpha(on ? AppTheme.accent() : AppTheme.foreground(), getAlpha() * .22f));
            UiMaterials.control(right + (on ? 15 : 1), getY() + 23, 8, 8, 4, reAlpha(on ? AppTheme.accent() : AppTheme.foreground(), getAlpha() * (on ? 1 : .5f)));
        }
        private void buildRows() {
            if (id.equals("editHud")) { addChild(new SettingsPanel.ActionRow("minecraft.reset", connection::resetLayout)); return; }
            if (id.equals("disconnect")) return;
            if (id.equals("worldLyrics")) { buildWorldRows(); return; }
            slider("minecraft.scale", m -> m.scale, (m,v) -> m.scale=v, .5, 2, .05);
            slider("settings.opacity", m -> m.opacity, (m,v) -> m.opacity=v, .05, 1, .05);
            if (id.equals("musicInfo")) toggle("settings.artistLyric", m -> m.artistLyric, (m,v) -> m.artistLyric=v);
            if (id.equals("musicLyrics") || id.equals("musicSpectrum")) {
                slider("minecraft.width", m -> m.width, (m,v) -> m.width=v, 100, 1920, 10);
                slider("minecraft.height", m -> m.height, (m,v) -> m.height=v, 24, 720, 2);
            }
            if (id.equals("musicLyrics")) {
                choice("settings.scrollEffect", m -> m.scrollEffect, (m,v) -> m.scrollEffect=v, "Scroll", "FadeIn", "SlideIn");
                choice("settings.align", m -> m.align, (m,v) -> m.align=v, "Left", "Center", "Right");
                toggle("settings.singleLine", m -> m.singleLine, (m,v) -> m.singleLine=v);
                toggle("settings.shadow", m -> m.shadow, (m,v) -> m.shadow=v);
                toggle("settings.graceScroll", m -> m.graceScroll, (m,v) -> m.graceScroll=v);
                slider("settings.lyricHeight", m -> m.lyricHeight, (m,v) -> m.lyricHeight=v, 14, 50, .5);
                toggle("settings.translation", m -> m.translation, (m,v) -> m.translation=v);
                toggle("settings.roman", m -> m.romanization, (m,v) -> m.romanization=v);
            }
            if (id.equals("musicSpectrum")) {
                choice("settings.spectrumStyle", m -> m.spectrumStyle, (m,v) -> m.spectrumStyle=v, "Rect", "Line");
                toggle("settings.compact", m -> m.compact, (m,v) -> m.compact=v);
                toggle("settings.indicator", m -> m.indicator, (m,v) -> m.indicator=v);
                toggle("settings.absoluteVolume", m -> m.absoluteVolume, (m,v) -> m.absoluteVolume=v);
                slider("settings.multiplier", m -> m.multiplier, (m,v) -> m.multiplier=v, .1, 3, .1);
                addChild(new SettingsPanel.ColorRow("settings.spectrumColor", preference(m -> m.color, (m,v) -> m.color=v), true));
            }
            if (id.equals("musicToast")) {
                slider("minecraft.hold", m -> m.holdSeconds, (m,v) -> m.holdSeconds=v, 1, 15, .5);
                addChild(new SettingsPanel.ActionRow("minecraft.preview", connection::previewToast));
            }
        }

        private void buildWorldRows() {
            slider("minecraft.world.offset", m -> m.world.offset, (m,v) -> m.world.offset=v, -2000, 2000, 50);
            slider("minecraft.world.fontSize", m -> m.scale, (m,v) -> m.scale=v, .5, 3, .05);
            slider("minecraft.world.distance", m -> m.world.distance, (m,v) -> m.world.distance=v, 3, 40, .5);
            slider("minecraft.world.offsetX", m -> m.world.offsetX, (m,v) -> m.world.offsetX=v, -20, 20, .1);
            slider("minecraft.world.offsetY", m -> m.world.offsetY, (m,v) -> m.world.offsetY=v, -20, 20, .1);
            toggle("minecraft.world.glow", m -> m.world.glow, (m,v) -> m.world.glow=v);
            choice("minecraft.world.glowColor", m -> m.world.glowColor, (m,v) -> m.world.glowColor=v, "Text", "Pink", "Blue", "Gold");
            when(() -> module().world.glow);
            slider("minecraft.world.glowStrength", m -> m.world.glowStrength, (m,v) -> m.world.glowStrength=v, 0, 3, .05);
            when(() -> module().world.glow);
            slider("minecraft.world.glowRadius", m -> m.world.glowRadius, (m,v) -> m.world.glowRadius=v, 0, 1, .05);
            when(() -> module().world.glow);
            toggle("minecraft.world.smoothFont", m -> m.world.smoothFont, (m,v) -> m.world.smoothFont=v);
            toggle("minecraft.world.rainbow", m -> m.world.rainbow, (m,v) -> m.world.rainbow=v);
            addChild(new SettingsPanel.ColorRow("minecraft.world.color", preference(m -> m.color, (m,v) -> m.color=v), false));
            toggle("minecraft.world.wiggle", m -> m.world.wiggle, (m,v) -> m.world.wiggle=v);
            slider("minecraft.world.wiggleFps", m -> m.world.wiggleFps, (m,v) -> m.world.wiggleFps=v, 4, 24, 1);
            when(() -> module().world.wiggle);
            slider("minecraft.world.wiggleAmount", m -> m.world.wiggleAmount, (m,v) -> m.world.wiggleAmount=v, 0, 2, .05);
            when(() -> module().world.wiggle);
            toggle("minecraft.world.wordPop", m -> m.world.wordPop, (m,v) -> m.world.wordPop=v);
            toggle("minecraft.world.translation", m -> m.translation, (m,v) -> m.translation=v);
            toggle("minecraft.world.facePlayer", m -> m.world.facePlayer, (m,v) -> m.world.facePlayer=v);
            toggle("minecraft.world.keepAway", m -> m.world.keepAway, (m,v) -> m.world.keepAway=v);
            toggle("minecraft.world.stayOnScreen", m -> m.world.stayOnScreen, (m,v) -> m.world.stayOnScreen=v);
            slider("minecraft.world.spread", m -> m.world.spread, (m,v) -> m.world.spread=v, 0, 60, 1);
            toggle("minecraft.world.splitLines", m -> m.world.splitLines, (m,v) -> m.world.splitLines=v);
        }

        private void when(BooleanSupplier condition) {
            conditions.put(getChildren().get(getChildren().size() - 1), condition);
        }
        private <T> PreferenceValue<T> preference(Function<HudConfig.Module,T> get, BiConsumer<HudConfig.Module,T> set) {
            return new PreferenceValue<T>("Minecraft", get.apply(module())) {
                @Override public T getValue() { return get.apply(module()); }
                @Override public void setValue(T value) { edit(m -> set.accept(m, value)); }
            };
        }
        private void toggle(String label, Function<HudConfig.Module,Boolean> get, BiConsumer<HudConfig.Module,Boolean> set) {
            addChild(new SettingsPanel.ToggleRow(label, preference(get, set)));
        }
        private void slider(String label, Function<HudConfig.Module,Double> get, BiConsumer<HudConfig.Module,Double> set, double min, double max, double step) {
            NumberPreference pref = new NumberPreference(label, get.apply(module()), min, max, step) {
                @Override public Double getValue() { return get.apply(module()); }
                @Override public void setValue(Double value) { edit(m -> set.accept(m, value)); }
            };
            addChild(new SettingsPanel.SliderRow(label, pref, value -> String.format(Locale.ROOT, "%.2f", value).replaceAll("0+$", "").replaceAll("\\.$", "")));
        }
        private void choice(String label, Function<HudConfig.Module,String> get, BiConsumer<HudConfig.Module,String> set, String... modes) {
            ModePreference pref = new ModePreference(label, get.apply(module()), modes) {
                @Override public String getValue() { return get.apply(module()); }
                @Override public void setValue(String value) { edit(m -> set.accept(m, value)); }
            };
            addChild(new SettingsPanel.ChoiceRow(label, pref));
        }
    }
}
