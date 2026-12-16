package cn.omix.module.impl.render;

import cn.omix.module.Category;
import cn.omix.module.Module;
import cn.omix.module.value.impl.BoolValue;
import cn.omix.module.value.impl.ColorValue;
import cn.omix.module.value.impl.ModeValue;
import cn.omix.module.value.impl.NumberValue;
import tritium.minecraft.protocol.HudConfig;

import java.awt.Color;

public final class WorldLyrics extends Module {
    private final ModeValue mode = new ModeValue("Mode", "Single", "Single", "Multi");
    private final ModeValue blinkCount = new ModeValue("Blink Count", "Twice", () -> mode.is("Multi"), "Once", "Twice");
    private final NumberValue offset = new NumberValue("Lyric Offset", 0.0F, -2000.0F, 2000.0F, 50.0F);
    private final NumberValue fontSize = new NumberValue("Font Size", 1.0F, 0.5F, 3.0F, 0.05F);
    private final NumberValue minDistance = new NumberValue("Min Distance", 8.0F, 3.0F, 40.0F, 0.5F);
    private final NumberValue maxDistance = new NumberValue("Max Distance", 12.0F, 3.0F, 40.0F, 0.5F);
    private final NumberValue minOffsetX = new NumberValue("Min Offset X", -1.0F, -20.0F, 20.0F, 0.1F);
    private final NumberValue maxOffsetX = new NumberValue("Max Offset X", 1.0F, -20.0F, 20.0F, 0.1F);
    private final NumberValue minOffsetY = new NumberValue("Min Offset Y", -0.5F, -20.0F, 20.0F, 0.1F);
    private final NumberValue maxOffsetY = new NumberValue("Max Offset Y", 0.5F, -20.0F, 20.0F, 0.1F);
    private final NumberValue spread = new NumberValue("Spread", 30.0F, 0.0F, 60.0F, 1.0F);
    private final BoolValue blockOcclusion = new BoolValue("Block Occlusion", false);
    private final BoolValue glow = new BoolValue("Glow", true);
    private final ModeValue glowColor = new ModeValue("Glow Color", "Text", () -> glow.getValue(), "Text", "Pink", "Blue", "Gold");
    private final NumberValue glowStrength = new NumberValue("Glow Strength", 0.3F, 0.0F, 3.0F, 0.05F, () -> glow.getValue());
    private final NumberValue glowRadius = new NumberValue("Glow Radius", 0.5F, 0.0F, 1.0F, 0.05F, () -> glow.getValue());
    private final BoolValue dynamicLighting = new BoolValue("Dynamic Lighting", true, () -> glow.getValue());
    private final NumberValue lightRadius = new NumberValue("Light Radius", 6.0F, 2.0F, 10.0F, 0.5F, () -> glow.getValue() && dynamicLighting.getValue());
    private final BoolValue smoothFont = new BoolValue("Smooth Font", true);
    private final BoolValue rainbow = new BoolValue("Rainbow", false);
    private final ColorValue textColor = new ColorValue("Text Color", new Color(247, 225, 215));
    private final ModeValue scrollEffect = new ModeValue("Scroll Effect", "None", "None", "Scroll", "FadeIn", "SlideIn");
    private final ModeValue scrollDirection = new ModeValue("Scroll Direction", "Right", () -> !scrollEffect.is("None"),
            "Right", "Left");
    private final ModeValue beatMode = new ModeValue("Beat Mode", "Scale", "Off", "Scale", "Shake");
    private final NumberValue beatStrength = new NumberValue("Beat Strength", 1.0F, 0.0F, 3.0F, 0.05F, () -> !beatMode.is("Off"));
    private final BoolValue wiggle = new BoolValue("Wiggle", true);
    private final NumberValue wiggleFps = new NumberValue("Wiggle FPS", 8.0F, 4.0F, 24.0F, 1.0F, () -> wiggle.getValue());
    private final NumberValue wiggleAmount = new NumberValue("Wiggle Amount", 0.8F, 0.0F, 2.0F, 0.05F, () -> wiggle.getValue());
    private final BoolValue wordPop = new BoolValue("Word Pop", true);
    private final BoolValue translation = new BoolValue("Translation", true);
    private final BoolValue facePlayer = new BoolValue("Face Player", true);
    private final BoolValue yawOnly = new BoolValue("Yaw Only", false);
    private final BoolValue keepAway = new BoolValue("Keep Away", true);
    private final BoolValue stayOnScreen = new BoolValue("Stay On Screen", false);
    private final BoolValue splitLines = new BoolValue("Split Lines", true, () -> mode.is("Single"));

    public WorldLyrics() {
        super("WorldLyrics", Category.Render);
    }

    public HudConfig.Module toHudModule() {
        HudConfig.Module module = new HudConfig.Module("worldLyrics", 0.5, 0.5, 200.0, 24.0);
        module.enabled = isEnabled();
        module.scale = fontSize.getValue();
        module.color = 0xFF000000 | (textColor.getValue().getRGB() & 0xFFFFFF);
        module.translation = translation.getValue();
        module.scrollEffect = scrollEffect.getValue();
        module.world.mode = mode.getValue();
        module.world.blinkCount = blinkCount.is("Once") ? 1 : 2;
        module.world.scrollDirection = scrollDirection.getValue();
        module.world.offset = offset.getValue();
        module.world.minDistance = minDistance.getValue();
        module.world.maxDistance = maxDistance.getValue();
        module.world.minOffsetX = minOffsetX.getValue();
        module.world.maxOffsetX = maxOffsetX.getValue();
        module.world.minOffsetY = minOffsetY.getValue();
        module.world.maxOffsetY = maxOffsetY.getValue();
        module.world.spread = spread.getValue();
        module.world.blockOcclusion = blockOcclusion.getValue();
        module.world.glow = glow.getValue();
        module.world.glowColor = glowColor.getValue();
        module.world.glowStrength = glowStrength.getValue();
        module.world.glowRadius = glowRadius.getValue();
        module.world.dynamicLighting = dynamicLighting.getValue();
        module.world.lightRadius = lightRadius.getValue();
        module.world.smoothFont = smoothFont.getValue();
        module.world.rainbow = rainbow.getValue();
        module.world.beatMode = beatMode.getValue();
        module.world.beatStrength = beatStrength.getValue();
        module.world.wiggle = wiggle.getValue();
        module.world.wiggleFps = wiggleFps.getValue();
        module.world.wiggleAmount = wiggleAmount.getValue();
        module.world.wordPop = wordPop.getValue();
        module.world.facePlayer = facePlayer.getValue();
        module.world.yawOnly = yawOnly.getValue();
        module.world.keepAway = keepAway.getValue();
        module.world.stayOnScreen = stayOnScreen.getValue();
        module.world.splitLines = splitLines.getValue();
        module.normalize();
        return module;
    }
}
