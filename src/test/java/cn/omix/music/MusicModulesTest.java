package cn.omix.music;

import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.impl.render.MusicInfo;
import cn.omix.module.impl.render.MusicLyrics;
import cn.omix.module.impl.render.MusicSpectrum;
import cn.omix.module.impl.render.MusicToast;
import cn.omix.module.impl.render.WorldLyrics;
import cn.omix.module.value.Value;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ColorValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import org.junit.jupiter.api.Test;
import tritium.minecraft.protocol.HudConfig;

import java.awt.Color;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class MusicModulesTest {

    private static Map<String, Value> valuesOf(Module module) throws IllegalAccessException {
        Map<String, Value> map = new LinkedHashMap<>();
        Class<?> clazz = module.getClass();
        while (clazz != null && clazz != Object.class) {
            for (Field field : clazz.getDeclaredFields()) {
                if (Value.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    Value value = (Value) field.get(module);
                    if (value != null) map.putIfAbsent(value.getName(), value);
                }
            }
            clazz = clazz.getSuperclass();
        }
        return map;
    }

    @Test
    void musicInfoMapsDefaultsAndUpdates() throws Exception {
        MusicInfo module = new MusicInfo();
        assertEquals("MusicInfo", module.getName());
        assertEquals(Category.Render, module.getCategory());
        Map<String, Value> values = valuesOf(module);

        HudConfig.Module initial = module.toHudModule();
        assertEquals("musicInfo", initial.id);
        assertFalse(initial.enabled);
        assertEquals(0.02, initial.x, 1e-4);
        assertEquals(0.03, initial.y, 1e-4);
        assertEquals(230.0, initial.width, 1e-4);
        assertEquals(56.0, initial.height, 1e-4);
        assertEquals(1.0, initial.scale, 1e-4);
        assertEquals(1.0, initial.opacity, 1e-4);
        assertFalse(initial.artistLyric);
        assertFalse(values.get("Position X").isVisible());
        assertFalse(values.get("Position Y").isVisible());

        ((NumberValue) values.get("Scale")).setValue(1.5F);
        ((NumberValue) values.get("Opacity")).setValue(0.65F);
        ((BoolValue) values.get("Artist Lyric")).setValue(true);
        module.setPosition(0.4, 0.8);

        HudConfig.Module updated = module.toHudModule();
        assertEquals(0.4, updated.x, 1e-4);
        assertEquals(0.8, updated.y, 1e-4);
        assertEquals(1.5, updated.scale, 1e-4);
        assertEquals(0.65, updated.opacity, 1e-4);
        assertTrue(updated.artistLyric);
    }

    @Test
    void musicLyricsMapsAllSettingsAndLayout() throws Exception {
        MusicLyrics module = new MusicLyrics();
        assertEquals("MusicLyrics", module.getName());
        assertEquals(Category.Render, module.getCategory());
        Map<String, Value> values = valuesOf(module);

        HudConfig.Module initial = module.toHudModule();
        assertEquals("musicLyrics", initial.id);
        assertEquals(0.5, initial.x, 1e-4);
        assertEquals(0.72, initial.y, 1e-4);
        assertEquals(450.0, initial.width, 1e-4);
        assertEquals(120.0, initial.height, 1e-4);
        assertEquals("Scroll", initial.scrollEffect);
        assertEquals("Center", initial.align);
        assertFalse(initial.singleLine);
        assertFalse(initial.shadow);
        assertTrue(initial.graceScroll);
        assertEquals(20.0, initial.lyricHeight, 1e-4);
        assertTrue(initial.translation);
        assertFalse(initial.romanization);

        ((ModeValue) values.get("Scroll Effect")).setValue("FadeIn");
        ((ModeValue) values.get("Align")).setValue("Right");
        ((BoolValue) values.get("Single Line")).setValue(true);
        ((BoolValue) values.get("Shadow")).setValue(true);
        ((BoolValue) values.get("Smooth Scroll")).setValue(false);
        ((NumberValue) values.get("Lyric Height")).setValue(28.5F);
        ((BoolValue) values.get("Translation")).setValue(false);
        ((BoolValue) values.get("Romanization")).setValue(true);
        module.setLayout(0.25, 0.6, 520.0, 180.0);

        HudConfig.Module updated = module.toHudModule();
        assertEquals("FadeIn", updated.scrollEffect);
        assertEquals("Right", updated.align);
        assertTrue(updated.singleLine);
        assertTrue(updated.shadow);
        assertFalse(updated.graceScroll);
        assertEquals(28.5, updated.lyricHeight, 1e-4);
        assertFalse(updated.translation);
        assertTrue(updated.romanization);
        assertEquals(0.25, updated.x, 1e-4);
        assertEquals(0.6, updated.y, 1e-4);
        assertEquals(520.0, updated.width, 1e-4);
        assertEquals(180.0, updated.height, 1e-4);
    }

    @Test
    void musicSpectrumCombinesColorAndAlpha() throws Exception {
        MusicSpectrum module = new MusicSpectrum();
        assertEquals("MusicSpectrum", module.getName());
        assertEquals(Category.Render, module.getCategory());
        Map<String, Value> values = valuesOf(module);

        HudConfig.Module initial = module.toHudModule();
        assertEquals("musicSpectrum", initial.id);
        assertEquals(0.5, initial.x, 1e-4);
        assertEquals(1.0, initial.y, 1e-4);
        assertEquals(640.0, initial.width, 1e-4);
        assertEquals(85.0, initial.height, 1e-4);
        assertEquals("Rect", initial.spectrumStyle);
        assertFalse(initial.compact);
        assertTrue(initial.indicator);
        assertTrue(initial.absoluteVolume);
        assertEquals(1.0, initial.multiplier, 1e-4);
        assertEquals(0xc87d7d7d, initial.color);

        ((ModeValue) values.get("Style")).setValue("Line");
        ((BoolValue) values.get("Compact")).setValue(true);
        ((BoolValue) values.get("Indicator")).setValue(false);
        ((BoolValue) values.get("Absolute Volume")).setValue(false);
        ((NumberValue) values.get("Multiplier")).setValue(2.3F);
        ((ColorValue) values.get("Color")).setValue(new Color(0x12, 0x34, 0x56));
        ((NumberValue) values.get("Color Alpha")).setValue(0x80);

        HudConfig.Module updated = module.toHudModule();
        assertEquals("Line", updated.spectrumStyle);
        assertTrue(updated.compact);
        assertFalse(updated.indicator);
        assertFalse(updated.absoluteVolume);
        assertEquals(2.3, updated.multiplier, 1e-3);
        assertEquals(0x80, (updated.color >>> 24) & 0xFF);
        assertEquals(0x12, (updated.color >>> 16) & 0xFF);
        assertEquals(0x34, (updated.color >>> 8) & 0xFF);
        assertEquals(0x56, updated.color & 0xFF);
    }

    @Test
    void musicToastRegistersInRenderCategory() {
        MusicToast module = new MusicToast();
        assertEquals("MusicToast", module.getName());
        assertEquals(Category.Render, module.getCategory());
        assertFalse(module.isEnabled());
    }

    @Test
    void worldLyricsMapsSettingsAndVisibilityConditions() throws Exception {
        WorldLyrics module = new WorldLyrics();
        assertEquals("WorldLyrics", module.getName());
        assertEquals(Category.Render, module.getCategory());
        Map<String, Value> values = valuesOf(module);
        assertEquals(35, values.size());

        HudConfig.Module initial = module.toHudModule();
        assertEquals("worldLyrics", initial.id);
        assertEquals("Single", initial.world.mode);
        assertEquals(2, initial.world.blinkCount);
        assertFalse(values.get("Blink Count").isVisible());
        assertTrue(values.get("Split Lines").isVisible());
        assertEquals(0xfff7e1d7, initial.color);
        assertEquals(1.0, initial.scale, 1e-4);
        assertTrue(initial.translation);
        assertEquals(0.0, initial.world.offset, 1e-4);
        assertEquals(8.0, initial.world.minDistance, 1e-4);
        assertEquals(12.0, initial.world.maxDistance, 1e-4);
        assertEquals(-1.0, initial.world.minOffsetX, 1e-4);
        assertEquals(1.0, initial.world.maxOffsetX, 1e-4);
        assertEquals(-0.5, initial.world.minOffsetY, 1e-4);
        assertEquals(0.5, initial.world.maxOffsetY, 1e-4);
        assertFalse(initial.world.blockOcclusion);
        assertEquals("None", initial.scrollEffect);
        assertFalse(values.get("Scroll Direction").isVisible());
        ((ModeValue) values.get("Scroll Effect")).setValue("SlideIn");
        assertTrue(values.get("Scroll Direction").isVisible());
        var direction = (ModeValue) values.get("Scroll Direction");
        assertArrayEquals(new String[]{"Right", "Left"}, direction.getModes());
        direction.setValue("Left");
        assertEquals("Scale", initial.world.beatMode);
        assertTrue(values.get("Beat Strength").isVisible());
        ((ModeValue) values.get("Beat Mode")).setValue("Off");
        assertFalse(values.get("Beat Strength").isVisible());
        assertTrue(initial.world.glow);
        assertTrue(initial.world.dynamicLighting);
        assertEquals(6, initial.world.lightRadius, 1e-4);
        assertEquals("Text", initial.world.glowColor);
        assertEquals(0.3, initial.world.glowStrength, 1e-4);
        assertEquals(0.5, initial.world.glowRadius, 1e-4);
        assertTrue(initial.world.smoothFont);
        assertFalse(initial.world.rainbow);
        assertTrue(initial.world.wiggle);
        assertEquals(8.0, initial.world.wiggleFps, 1e-4);
        assertEquals(0.8, initial.world.wiggleAmount, 1e-4);
        assertTrue(initial.world.wordPop);
        assertTrue(initial.world.facePlayer);
        assertFalse(initial.world.yawOnly);
        assertTrue(initial.world.keepAway);
        assertFalse(initial.world.stayOnScreen);
        assertEquals(30.0, initial.world.spread, 1e-4);
        assertTrue(initial.world.splitLines);

        assertTrue(values.get("Glow Color").isVisible());
        assertTrue(values.get("Glow Strength").isVisible());
        assertTrue(values.get("Glow Radius").isVisible());
        assertTrue(values.get("Light Radius").isVisible());
        ((NumberValue) values.get("Light Radius")).setValue(8.5F);
        ((BoolValue) values.get("Dynamic Lighting")).setValue(false);
        assertFalse(values.get("Light Radius").isVisible());
        ((BoolValue) values.get("Glow")).setValue(false);
        assertFalse(values.get("Dynamic Lighting").isVisible());
        assertFalse(values.get("Glow Color").isVisible());
        assertFalse(values.get("Glow Strength").isVisible());
        assertFalse(values.get("Glow Radius").isVisible());

        assertTrue(values.get("Wiggle FPS").isVisible());
        assertTrue(values.get("Wiggle Amount").isVisible());
        ((BoolValue) values.get("Wiggle")).setValue(false);
        assertFalse(values.get("Wiggle FPS").isVisible());
        assertFalse(values.get("Wiggle Amount").isVisible());

        ((NumberValue) values.get("Lyric Offset")).setValue(-450.0F);
        ((NumberValue) values.get("Font Size")).setValue(2.25F);
        ((NumberValue) values.get("Min Distance")).setValue(18.5F);
        ((NumberValue) values.get("Max Distance")).setValue(9.0F);
        ((NumberValue) values.get("Min Offset X")).setValue(-3.5F);
        ((NumberValue) values.get("Max Offset Y")).setValue(4.2F);
        ((BoolValue) values.get("Block Occlusion")).setValue(true);
        ((ModeValue) values.get("Beat Mode")).setValue("Shake");
        ((NumberValue) values.get("Beat Strength")).setValue(1.5F);
        ((ModeValue) values.get("Glow Color")).setValue("Pink");
        ((NumberValue) values.get("Glow Strength")).setValue(1.45F);
        ((NumberValue) values.get("Glow Radius")).setValue(0.85F);
        ((BoolValue) values.get("Smooth Font")).setValue(false);
        ((BoolValue) values.get("Rainbow")).setValue(true);
        ((ColorValue) values.get("Text Color")).setValue(new Color(0xAA, 0xBB, 0xCC));
        ((NumberValue) values.get("Wiggle FPS")).setValue(16.0F);
        ((NumberValue) values.get("Wiggle Amount")).setValue(1.25F);
        ((BoolValue) values.get("Word Pop")).setValue(false);
        ((BoolValue) values.get("Translation")).setValue(false);
        ((BoolValue) values.get("Face Player")).setValue(false);
        ((BoolValue) values.get("Yaw Only")).setValue(true);
        ((BoolValue) values.get("Keep Away")).setValue(false);
        ((BoolValue) values.get("Stay On Screen")).setValue(true);
        ((NumberValue) values.get("Spread")).setValue(45.0F);
        ((BoolValue) values.get("Split Lines")).setValue(false);
        ((ModeValue) values.get("Mode")).setValue("Multi");
        assertTrue(values.get("Blink Count").isVisible());
        ((ModeValue) values.get("Blink Count")).setValue("Once");
        assertFalse(values.get("Split Lines").isVisible());

        HudConfig.Module updated = module.toHudModule();
        assertEquals("Multi", updated.world.mode);
        assertEquals(1, updated.world.blinkCount);
        assertEquals(-450.0, updated.world.offset, 1e-4);
        assertEquals(2.25, updated.scale, 1e-4);
        assertEquals(9.0, updated.world.minDistance, 1e-4);
        assertEquals(18.5, updated.world.maxDistance, 1e-4);
        assertEquals(-3.5, updated.world.minOffsetX, 1e-3);
        assertEquals(4.2, updated.world.maxOffsetY, 1e-3);
        assertTrue(updated.world.blockOcclusion);
        assertEquals("SlideIn", updated.scrollEffect);
        assertEquals("Left", updated.world.scrollDirection);
        assertEquals("Shake", updated.world.beatMode);
        assertEquals(1.5, updated.world.beatStrength, 1e-4);
        assertFalse(updated.world.glow);
        assertFalse(updated.world.dynamicLighting);
        assertEquals(8.5, updated.world.lightRadius, 1e-4);
        assertEquals("Pink", updated.world.glowColor);
        assertEquals(1.45, updated.world.glowStrength, 1e-3);
        assertEquals(0.85, updated.world.glowRadius, 1e-3);
        assertFalse(updated.world.smoothFont);
        assertTrue(updated.world.rainbow);
        assertEquals(0xFF, (updated.color >>> 24) & 0xFF);
        assertEquals(0xAA, (updated.color >>> 16) & 0xFF);
        assertEquals(0xBB, (updated.color >>> 8) & 0xFF);
        assertEquals(0xCC, updated.color & 0xFF);
        assertFalse(updated.world.wiggle);
        assertEquals(16.0, updated.world.wiggleFps, 1e-4);
        assertEquals(1.25, updated.world.wiggleAmount, 1e-4);
        assertFalse(updated.world.wordPop);
        assertFalse(updated.translation);
        assertFalse(updated.world.facePlayer);
        assertTrue(updated.world.yawOnly);
        assertFalse(updated.world.keepAway);
        assertTrue(updated.world.stayOnScreen);
        assertEquals(45.0, updated.world.spread, 1e-4);
        assertFalse(updated.world.splitLines);
    }
}
