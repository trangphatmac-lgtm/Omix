package tritium.desktop;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import tritium.ncm.music.CloudMusic;
import tritium.ncm.music.Quality;
import tritium.settings.ClientSettings;
import tritium.i18n.Language;

public class MusicPreferences {
    // The slider's final position disables the frame-rate limit.
    public static final int UNLIMITED_FPS = 241;
    static final String VERSION_KEY = "version";
    static final String QUALITY_KEY = "music.quality";
    static final String MUSIC_CACHE_LIMIT_KEY = "cache.musicLimitGb";
    static final String DOWNLOAD_QUALITY_KEY = "download.quality";
    static final String DOWNLOAD_DIRECTORY_KEY = "download.directory";
    static final String DOWNLOAD_DIRECTORY_VERSION_KEY = "download.directoryVersion";
    static final String MUSIC_TOAST_KEY = "music.toast";
    static final String SHOW_WIDGET_BOUNDARY_KEY = "ui.showWidgetBoundary";
    static final String SHOW_FPS_KEY = "ui.showFps";
    static final String MAX_FPS_KEY = "ui.maxFps";
    static final String ACCENT_COLOR_KEY = "ui.accentColor";
    static final String APPEARANCE_KEY = "ui.appearance";
    static final String LANGUAGE_KEY = "ui.language";
    static final String INTERFACE_STYLE_KEY = "ui.interfaceStyle";
    static final String LAYOUT_KEY = "ui.layout";
    static final String SETTINGS_LAYOUT_KEY = "ui.settingsLayout";
    static final String PLAYER_CONTROLS_KEY = "ui.playerControls";
    static final String MINI_AUTO_COLLAPSE_KEY = "ui.miniAutoCollapse";
    static final String COVERFLOW_COVER_REFLECTION_KEY = "ui.coverflowCoverReflection";
    static final String SONG_ROW_OPACITY_KEY = "ui.songRowOpacity";
    static final String LYRIC_HOVER_OPACITY_KEY = "ui.lyricHoverOpacity";
    static final String LYRIC_DEBUG_KEY = "lyrics.debug";
    static final String AUTO_MIX_DEBUG_KEY = "player.autoMixDebug";
    static final String AUDIO_EFFECT_DEBUG_KEY = "player.audioEffectDebug";
    static final String VOLUME_KEY = "player.volume";
    static final String AUTO_MIX_KEY = "player.autoMix";
    static final String AUTO_MIX_FULL_MODE_KEY = "player.autoMixFullMode";
    static final String AUTO_USE_BEST_LYRIC_KEY = "lyrics.autoUseBest";
    static final String PREFERRED_LYRIC_SOURCE_KEY = "lyrics.preferredSource";
    static final String SHOW_TRANSLATION_KEY = "lyrics.showTranslation";
    static final String SHOW_ROMAN_KEY = "lyrics.showRoman";
    static final String LYRIC_HEIGHT_KEY = "lyrics.height";
    static final String LYRIC_STYLE_KEY = "lyrics.style";
    static final String SHOW_BOTTOM_LYRICS_KEY = "lyrics.showBottomLyrics";
    static final String SPECTRUM_ABSOLUTE_VOLUME_KEY = "spectrum.absoluteVolume";

    private final ModePreference quality = new ModePreference("Music Quality", "Standard",
            new String[]{"Standard", "Higher", "ExHigh", "LossLess", "HiRes", "JyEffect", "Sky", "JyMaster"});
    private final NumberPreference musicCacheLimitGb = new NumberPreference("Music Cache Limit (GB)", 2, 0, 20, .5);
    private final ModePreference downloadQuality = new ModePreference("Download Quality", "Standard",
            new String[]{"Standard", "Higher", "ExHigh", "LossLess", "HiRes", "JyEffect", "Sky", "JyMaster"});
    private final PreferenceValue<String> downloadDirectory = new PreferenceValue<>("Download Directory", AppPaths.downloadDir().toString());
    private final PreferenceValue<Boolean> musicToast = new PreferenceValue<>("Music Toast", true);
    private final PreferenceValue<Boolean> showWidgetBoundary = new PreferenceValue<>("Show UI Widget Boundary", false);
    private final PreferenceValue<Boolean> showFps = new PreferenceValue<>("Show FPS", false);
    private final NumberPreference maxFps = new NumberPreference("Max FPS", 60, 30, UNLIMITED_FPS, 1);
    private final PreferenceValue<Integer> accentColor = new PreferenceValue<>("Accent Color", AppTheme.DEFAULT_ACCENT);
    private final ModePreference appearance = new ModePreference("Appearance", "Dark", new String[]{"Dark", "Light"});
    private final ModePreference language = new ModePreference("Language", "zh-CN", Language.tags());
    private final ModePreference interfaceStyle = new ModePreference("Interface Style", "Static",
            new String[]{"Static", "Blur", "LiquidGlass"});
    private final ModePreference layout = new ModePreference("Layout", "Sidebar",
            new String[]{"Sidebar", "TopBar"});
    private final ModePreference settingsLayout = new ModePreference("Settings Layout", "SingleColumn",
            new String[]{"SingleColumn", "TwoColumns"});
    private final ModePreference playerControls = new ModePreference("Player Controls", "BottomBar",
            new String[]{"BottomBar", "FoliaMini"});
    private final PreferenceValue<Boolean> miniAutoCollapse = new PreferenceValue<>("Mini Player Auto Collapse", true);
    private final PreferenceValue<Boolean> coverflowCoverReflection = new PreferenceValue<>("Coverflow Cover Reflection", true);
    private final NumberPreference songRowOpacity = new NumberPreference("Song Row Opacity", .28, 0, 1, .01);
    private final NumberPreference lyricHoverOpacity = new NumberPreference("Lyric Hover Opacity", .5, 0, 1, .01);
    private final PreferenceValue<Boolean> lyricDebug = new PreferenceValue<>("Per-word lyrics debug", false);
    private final PreferenceValue<Boolean> autoMixDebug = new PreferenceValue<>("AutoMix debug", false);
    private final PreferenceValue<Boolean> audioEffectDebug = new PreferenceValue<>("Audio effect debug", false);
    private final NumberPreference volume = new NumberPreference("Volume", 0.1, 0.0, 1.0, 0.01);
    private final PreferenceValue<Boolean> autoMix = new PreferenceValue<>("AutoMix", false);
    private final PreferenceValue<Boolean> autoMixFullMode = new PreferenceValue<>("AutoMix Full Mode", true);
    private final PreferenceValue<Boolean> autoUseBestLyric = new PreferenceValue<>("Automatically use best lyrics", true);
    private final ModePreference preferredLyricSource = new ModePreference("Lyric matching priority", "netease",
            new String[]{"netease", "amll", "qq", "kugou"});
    private Runnable lyricSourceChangeCallback = () -> {};
    private final PreferenceValue<Boolean> showTranslation = new PreferenceValue<>("Show Translation", true);
    private final PreferenceValue<Boolean> showBottomLyrics = new PreferenceValue<>("Show Bottom Lyrics", true);
    private final PreferenceValue<Boolean> showRoman = new PreferenceValue<>("Show Romanization in Japanese songs", false);
    private final NumberPreference lyricHeight = new NumberPreference("Lyric Height", 20.0, 14.0, 50.0, 0.5);
    private final ModePreference lyricStyle = new ModePreference("Lyric Page Style", "Normal",
            tritium.screens.ncm.lyrics.LyricStyle.ids());
    private final PreferenceValue<Boolean> spectrumAbsoluteVolume = new PreferenceValue<>("Absolute Volume", true);
    private final PreferenceValue<Boolean> mcpEnabled = new PreferenceValue<>("HTTP MCP", false);
    private final NumberPreference mcpPort = new NumberPreference("HTTP MCP Port", 17863, 1024, 65535, 1);
    private final HudPreferences hud = new HudPreferences(spectrumAbsoluteVolume);
    private final MinecraftPreferences minecraft = new MinecraftPreferences();
    private final NavigationPreferences navigation = new NavigationPreferences();
    private final AudioEffectPreferences audioEffects = new AudioEffectPreferences();
    private final BackgroundPreferences background = new BackgroundPreferences();
    private Runnable changeCallback = () -> {
    };
    private boolean loading;

    public MusicPreferences() {
        quality.setValueCallback(str -> {
            applyQuality(str);
            fireChanged();
        });
        downloadQuality.setValueCallback(value -> fireChanged());
        downloadDirectory.setValueCallback(value -> fireChanged());
        musicToast.setValueCallback(value -> fireChanged());
        musicCacheLimitGb.setValueCallback(value -> fireChanged());
        showFps.setValueCallback(value -> fireChanged());
        maxFps.setValueCallback(value -> fireChanged());
        accentColor.setValueCallback(value -> fireChanged());
        appearance.setValueCallback(value -> fireChanged());
        language.setValueCallback(value -> fireChanged());
        interfaceStyle.setValueCallback(value -> fireChanged());
        layout.setValueCallback(value -> fireChanged());
        settingsLayout.setValueCallback(value -> fireChanged());
        playerControls.setValueCallback(value -> fireChanged());
        miniAutoCollapse.setValueCallback(value -> fireChanged());
        coverflowCoverReflection.setValueCallback(value -> fireChanged());
        songRowOpacity.setValueCallback(value -> fireChanged());
        lyricHoverOpacity.setValueCallback(value -> fireChanged());
        showWidgetBoundary.setValueCallback(value -> {
            ClientSettings.SHOW_WIDGET_BOUNDARY = value;
            fireChanged();
        });
        lyricDebug.setValueCallback(value -> {
            ClientSettings.DEBUG_MODE = value;
            fireChanged();
        });
        autoMixDebug.setValueCallback(value -> fireChanged());
        audioEffectDebug.setValueCallback(value -> fireChanged());
        volume.setValueCallback(value -> {
            CloudMusic.setVolume(value.floatValue());
            fireChanged();
        });
        autoMix.setValueCallback(value -> {
            CloudMusic.autoMixSettingChanged();
            fireChanged();
        });
        autoMixFullMode.setValueCallback(value -> {
            CloudMusic.autoMixSettingChanged();
            fireChanged();
        });
        autoUseBestLyric.setValueCallback(value -> lyricSourceChanged());
        preferredLyricSource.setValueCallback(value -> lyricSourceChanged());
        showTranslation.setValueCallback(value -> fireChanged());
        showRoman.setValueCallback(value -> fireChanged());
        showBottomLyrics.setValueCallback(value -> fireChanged());
        lyricHeight.setValueCallback(value -> fireChanged());
        lyricStyle.setValueCallback(value -> fireChanged());
        spectrumAbsoluteVolume.setValueCallback(value -> fireChanged());
        mcpEnabled.setValueCallback(value -> fireChanged());
        mcpPort.setValueCallback(value -> fireChanged());
        hud.setChangeCallback(this::fireChanged);
        minecraft.setChangeCallback(this::fireChanged);
        background.setChangeCallback(this::fireChanged);
        navigation.setChangeCallback(this::fireChanged);
        audioEffects.setChangeCallback(() -> {
            if (!loading) {
                CloudMusic.audioEffectSettingChanged();
                fireChanged();
            }
        });

        applyQuality(quality.getValue());
        ClientSettings.SHOW_WIDGET_BOUNDARY = showWidgetBoundary.getValue();
        ClientSettings.DEBUG_MODE = lyricDebug.getValue();
    }

    public void setChangeCallback(Runnable changeCallback) {
        this.changeCallback = changeCallback == null ? () -> {
        } : changeCallback;
    }

    public void setLyricSourceChangeCallback(Runnable callback) {
        lyricSourceChangeCallback = callback == null ? () -> {} : callback;
    }

    private void lyricSourceChanged() {
        if (!loading) {
            lyricSourceChangeCallback.run();
            fireChanged();
        }
    }

    private void fireChanged() {
        if (!loading) {
            changeCallback.run();
        }
    }

    private void applyQuality(String qualityName) {
        for (Quality value : Quality.values()) {
            if (value.getQuality().equalsIgnoreCase(qualityName)) {
                CloudMusic.quality = value;
                break;
            }
        }
    }

    JsonObject toJsonObject() {
        JsonObject json = new JsonObject();
        json.addProperty(VERSION_KEY, 1);
        json.addProperty(QUALITY_KEY, quality.getValue());
        json.addProperty(MUSIC_CACHE_LIMIT_KEY, musicCacheLimitGb.getValue());
        json.addProperty(DOWNLOAD_QUALITY_KEY, downloadQuality.getValue());
        json.addProperty(DOWNLOAD_DIRECTORY_KEY, downloadDirectory.getValue());
        json.addProperty(DOWNLOAD_DIRECTORY_VERSION_KEY, 1);
        json.addProperty(MUSIC_TOAST_KEY, musicToast.getValue());
        json.addProperty(SHOW_WIDGET_BOUNDARY_KEY, showWidgetBoundary.getValue());
        json.addProperty(SHOW_FPS_KEY, showFps.getValue());
        json.addProperty(MAX_FPS_KEY, maxFps.getValue());
        json.addProperty(ACCENT_COLOR_KEY, accentColor.getValue());
        json.addProperty(APPEARANCE_KEY, appearance.getValue());
        json.addProperty(LANGUAGE_KEY, language.getValue());
        json.addProperty(INTERFACE_STYLE_KEY, interfaceStyle.getValue());
        json.addProperty(LAYOUT_KEY, layout.getValue());
        json.addProperty(SETTINGS_LAYOUT_KEY, settingsLayout.getValue());
        json.addProperty(PLAYER_CONTROLS_KEY, playerControls.getValue());
        json.addProperty(MINI_AUTO_COLLAPSE_KEY, miniAutoCollapse.getValue());
        json.addProperty(COVERFLOW_COVER_REFLECTION_KEY, coverflowCoverReflection.getValue());
        json.addProperty(SONG_ROW_OPACITY_KEY, songRowOpacity.getValue());
        json.addProperty(LYRIC_HOVER_OPACITY_KEY, lyricHoverOpacity.getValue());
        json.addProperty(LYRIC_DEBUG_KEY, lyricDebug.getValue());
        json.addProperty(AUTO_MIX_DEBUG_KEY, autoMixDebug.getValue());
        json.addProperty(AUDIO_EFFECT_DEBUG_KEY, audioEffectDebug.getValue());
        json.addProperty(VOLUME_KEY, volume.getValue());
        json.addProperty(AUTO_MIX_KEY, autoMix.getValue());
        json.addProperty(AUTO_MIX_FULL_MODE_KEY, autoMixFullMode.getValue());
        json.addProperty(AUTO_USE_BEST_LYRIC_KEY, autoUseBestLyric.getValue());
        json.addProperty(PREFERRED_LYRIC_SOURCE_KEY, preferredLyricSource.getValue());
        json.addProperty(SHOW_TRANSLATION_KEY, showTranslation.getValue());
        json.addProperty(SHOW_ROMAN_KEY, showRoman.getValue());
        json.addProperty(SHOW_BOTTOM_LYRICS_KEY, showBottomLyrics.getValue());
        json.addProperty(LYRIC_HEIGHT_KEY, lyricHeight.getValue());
        json.addProperty(LYRIC_STYLE_KEY, lyricStyle.getValue());
        json.addProperty(SPECTRUM_ABSOLUTE_VOLUME_KEY, spectrumAbsoluteVolume.getValue());
        json.addProperty("mcp.enabled", mcpEnabled.getValue());
        json.addProperty("mcp.port", mcpPort.getValue());
        json.add(HudPreferences.HUD_KEY, hud.toJsonObject());
        json.add("minecraft", minecraft.toJsonObject());
        json.add("background", background.toJsonObject());
        json.add("navigation", navigation.toJsonObject());
        json.add(AudioEffectPreferences.JSON_KEY, audioEffects.toJsonObject());
        return json;
    }

    void loadFromJsonObject(JsonObject json) {
        if (json != null && json.has("minecraft") && json.get("minecraft").isJsonObject())
            minecraft.loadFromJsonObject(json.getAsJsonObject("minecraft"));
        if (json == null) {
            return;
        }

        loading = true;
        try {
            JsonElement audioEffectElement = json.get(AudioEffectPreferences.JSON_KEY);
            if (audioEffectElement != null && audioEffectElement.isJsonObject()) {
                audioEffects.loadFromJsonObject(audioEffectElement.getAsJsonObject());
            }
            if (json.has("navigation") && json.get("navigation").isJsonObject())
                navigation.loadFromJsonObject(json.getAsJsonObject("navigation"));
            applyMode(json, QUALITY_KEY, quality);
            applyMusicCacheLimit(json);
            applyMode(json, DOWNLOAD_QUALITY_KEY, downloadQuality);
            JsonElement downloadPath = json.get(DOWNLOAD_DIRECTORY_KEY);
            if (downloadPath != null && downloadPath.isJsonPrimitive()
                    && downloadPath.getAsJsonPrimitive().isString() && !downloadPath.getAsString().isBlank()) {
                String saved = downloadPath.getAsString();
                try {
                    // Migrate only the former default, once; keep all explicit choices after this version.
                    boolean oldDefault = !json.has(DOWNLOAD_DIRECTORY_VERSION_KEY)
                            && java.nio.file.Path.of(saved).normalize().equals(AppPaths.legacyDownloadDir());
                    downloadDirectory.setValue(oldDefault ? AppPaths.downloadDir().toString() : saved);
                } catch (java.nio.file.InvalidPathException ignored) {
                    // Retain the usable default for a malformed stored path.
                }
            }
            applyBoolean(json, MUSIC_TOAST_KEY, musicToast);
            applyBoolean(json, SHOW_WIDGET_BOUNDARY_KEY, showWidgetBoundary);
            applyBoolean(json, SHOW_FPS_KEY, showFps);
            applyNumber(json, MAX_FPS_KEY, maxFps);
            applyAccentColor(json);
            applyMode(json, APPEARANCE_KEY, appearance);
            applyMode(json, LANGUAGE_KEY, language);
            applyMode(json, INTERFACE_STYLE_KEY, interfaceStyle);
            applyMode(json, LAYOUT_KEY, layout);
            applyMode(json, SETTINGS_LAYOUT_KEY, settingsLayout);
            applyMode(json, PLAYER_CONTROLS_KEY, playerControls);
            applyBoolean(json, MINI_AUTO_COLLAPSE_KEY, miniAutoCollapse);
            applyBoolean(json, COVERFLOW_COVER_REFLECTION_KEY, coverflowCoverReflection);
            applyOpacity(json, SONG_ROW_OPACITY_KEY, songRowOpacity);
            applyOpacity(json, LYRIC_HOVER_OPACITY_KEY, lyricHoverOpacity);
            JsonElement backgroundElement = json.get("background");
            if (backgroundElement != null && backgroundElement.isJsonObject()) {
                background.loadFromJsonObject(backgroundElement.getAsJsonObject());
            }
            applyBoolean(json, LYRIC_DEBUG_KEY, lyricDebug);
            applyBoolean(json, AUTO_MIX_DEBUG_KEY, autoMixDebug);
            applyBoolean(json, AUDIO_EFFECT_DEBUG_KEY, audioEffectDebug);
            applyNumber(json, VOLUME_KEY, volume);
            applyBoolean(json, AUTO_MIX_KEY, autoMix);
            applyBoolean(json, AUTO_MIX_FULL_MODE_KEY, autoMixFullMode);
            applyBoolean(json, AUTO_USE_BEST_LYRIC_KEY, autoUseBestLyric);
            applyMode(json, PREFERRED_LYRIC_SOURCE_KEY, preferredLyricSource);
            applyBoolean(json, SHOW_TRANSLATION_KEY, showTranslation);
            applyBoolean(json, SHOW_ROMAN_KEY, showRoman);
            applyBoolean(json, SHOW_BOTTOM_LYRICS_KEY, showBottomLyrics);
            applyNumber(json, LYRIC_HEIGHT_KEY, lyricHeight);
            applyMode(json, LYRIC_STYLE_KEY, lyricStyle);
            applyBoolean(json, SPECTRUM_ABSOLUTE_VOLUME_KEY, spectrumAbsoluteVolume);
            applyBoolean(json, "mcp.enabled", mcpEnabled);
            JsonElement port = json.get("mcp.port");
            if (port != null && port.isJsonPrimitive() && port.getAsJsonPrimitive().isNumber()) {
                double value = port.getAsDouble();
                if (Double.isFinite(value) && value == Math.rint(value)
                        && value >= mcpPort.getMin() && value <= mcpPort.getMax()) mcpPort.setValue(value);
            }
            JsonElement hudElement = json.get(HudPreferences.HUD_KEY);
            if (hudElement != null && hudElement.isJsonObject()) {
                hud.loadFromJsonObject(hudElement.getAsJsonObject());
            }
        } finally {
            loading = false;
        }
    }

    private void applyAccentColor(JsonObject json) {
        JsonElement element = json.get(ACCENT_COLOR_KEY);
        if (element == null || !element.isJsonPrimitive()) {
            return;
        }
        try {
            long color = Long.parseLong(element.getAsString());
            if (color >= Integer.MIN_VALUE && color <= 0xFFFFFFFFL) {
                accentColor.setValue((int) color | 0xFF000000);
            }
        } catch (NumberFormatException ignored) {
            // Keep the default and continue loading the other settings.
        }
    }

    private void applyMusicCacheLimit(JsonObject json) {
        JsonElement element = json.get(MUSIC_CACHE_LIMIT_KEY);
        if (element == null || !element.isJsonPrimitive()) return;
        try {
            double value = element.getAsDouble();
            if (Double.isFinite(value) && value >= 0) musicCacheLimitGb.setValue(value);
        } catch (NumberFormatException ignored) {
            // Keep the default when the limit is malformed and continue loading other settings.
        }
    }

    private void applyMode(JsonObject json, String key, ModePreference preference) {
        JsonElement element = json.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            return;
        }

        String value = element.getAsString();
        if (preference.getModes().contains(value)) {
            preference.setValue(value);
        }
    }

    private void applyBoolean(JsonObject json, String key, PreferenceValue<Boolean> preference) {
        JsonElement element = json.get(key);
        if (element != null && element.isJsonPrimitive()) {
            preference.setValue(element.getAsBoolean());
        }
    }

    private void applyNumber(JsonObject json, String key, NumberPreference preference) {
        JsonElement element = json.get(key);
        if (element != null && element.isJsonPrimitive()) {
            preference.setValue(element.getAsDouble());
        }
    }

    private void applyOpacity(JsonObject json, String key, NumberPreference preference) {
        JsonElement element = json.get(key);
        if (element == null || !element.isJsonPrimitive()) return;
        try {
            double value = element.getAsDouble();
            if (Double.isFinite(value)) preference.setValue(value);
        } catch (NumberFormatException ignored) {
            // Keep the default when an opacity entry is malformed.
        }
    }

    public NavigationPreferences navigation() { return navigation; }

    public AudioEffectPreferences audioEffects() { return audioEffects; }

    public ModePreference quality() {
        return quality;
    }

    public NumberPreference musicCacheLimitGb() { return musicCacheLimitGb; }

    public long musicCacheLimitBytes() {
        return Math.round(musicCacheLimitGb.getValue() * 1024L * 1024L * 1024L);
    }

    public ModePreference downloadQuality() { return downloadQuality; }

    public PreferenceValue<String> downloadDirectory() { return downloadDirectory; }

    public Quality selectedDownloadQuality() {
        for (Quality value : Quality.values()) {
            if (value.getQuality().equalsIgnoreCase(downloadQuality.getValue())) return value;
        }
        return Quality.STANDARD;
    }

    public BackgroundPreferences background() {
        return background;
    }

    public PreferenceValue<Boolean> musicToast() {
        return musicToast;
    }

    public PreferenceValue<Boolean> showWidgetBoundary() {
        return showWidgetBoundary;
    }

    public PreferenceValue<Boolean> showFps() {
        return showFps;
    }

    public NumberPreference maxFps() {
        return maxFps;
    }

    public PreferenceValue<Integer> accentColor() {
        return accentColor;
    }

    public ModePreference appearance() {
        return appearance;
    }

    public ModePreference language() {
        return language;
    }

    public ModePreference interfaceStyle() {
        return interfaceStyle;
    }

    public ModePreference layout() {
        return layout;
    }

    public ModePreference settingsLayout() {
        return settingsLayout;
    }

    public ModePreference playerControls() {
        return playerControls;
    }

    public ModePreference lyricStyle() { return lyricStyle; }

    public PreferenceValue<Boolean> showBottomLyrics() { return showBottomLyrics; }

    public PreferenceValue<Boolean> miniAutoCollapse() {
        return miniAutoCollapse;
    }

    public PreferenceValue<Boolean> coverflowCoverReflection() {
        return coverflowCoverReflection;
    }

    public NumberPreference songRowOpacity() {
        return songRowOpacity;
    }

    public NumberPreference lyricHoverOpacity() {
        return lyricHoverOpacity;
    }

    public PreferenceValue<Boolean> lyricDebug() {
        return lyricDebug;
    }

    public PreferenceValue<Boolean> autoMixDebug() {
        return autoMixDebug;
    }

    public PreferenceValue<Boolean> audioEffectDebug() {
        return audioEffectDebug;
    }

    public NumberPreference volume() {
        return volume;
    }

    public PreferenceValue<Boolean> autoMix() {
        return autoMix;
    }

    public PreferenceValue<Boolean> autoMixFullMode() {
        return autoMixFullMode;
    }

    public PreferenceValue<Boolean> autoUseBestLyric() { return autoUseBestLyric; }

    public ModePreference preferredLyricSource() { return preferredLyricSource; }

    public PreferenceValue<Boolean> showTranslation() {
        return showTranslation;
    }

    public PreferenceValue<Boolean> showRoman() {
        return showRoman;
    }

    public NumberPreference lyricHeight() {
        return lyricHeight;
    }

    public PreferenceValue<Boolean> spectrumAbsoluteVolume() {
        return spectrumAbsoluteVolume;
    }

    public HudPreferences hud() {
        return hud;
    }

    public MinecraftPreferences minecraft() { return minecraft; }

    public PreferenceValue<Boolean> mcpEnabled() { return mcpEnabled; }

    public NumberPreference mcpPort() { return mcpPort; }
}
