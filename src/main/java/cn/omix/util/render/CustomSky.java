package cn.omix.util.render;

import cn.omix.module.impl.world.WorldTweaks;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.ColorHelper;
import net.minecraft.world.World;
import net.minecraft.world.dimension.DimensionType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.OptionalInt;

/** Overworld sky presets. Horizon colours and cycle lengths follow Nickel's game_sky.hpp. */
public enum CustomSky {
    AURORA(0, 100, 0.05f, 0.11f, 0.14f),
    NEBULA(1, 240, 0.07f, 0.04f, 0.10f),
    GALAXY(2, 300, 0.06f, 0.05f, 0.09f),
    GOLDEN_HOUR(3, 240, 0.96f, 0.66f, 0.46f);

    private static final Identifier SHADER = Identifier.of("omix", "core/custom_sky");
    private static final RenderPipeline PIPELINE = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET)
                    .withLocation(Identifier.of("omix", "pipeline/custom_sky"))
                    .withVertexShader(SHADER).withFragmentShader(SHADER)
                    .withVertexFormat(VertexFormats.EMPTY, VertexFormat.DrawMode.TRIANGLES)
                    .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                    .withDepthWrite(false).withCull(false).build());
    private static final long START = System.nanoTime();
    private static boolean packSky;

    private final int shaderId;
    private final long period;
    private final Vector3f horizon;
    public final int fogColor;

    CustomSky(int shaderId, int seconds, float red, float green, float blue) {
        this.shaderId = shaderId;
        this.period = seconds * 1_000_000_000L;
        this.horizon = new Vector3f(red, green, blue);
        this.fogColor = ColorHelper.fromFloats(1, red, green, blue);
    }

    public static void init() {}

    public static void reload(ResourceManager resources) {
        // Only sky replacements compete with this pass. Ordinary texture packs can coexist.
        packSky = replaces(resources, "shaders/core/sky.vsh") || replaces(resources, "shaders/core/sky.fsh")
                || !resources.findResources("optifine/sky/world0", id -> id.getPath().endsWith(".properties")).isEmpty()
                || !resources.findResources("sky", id -> id.getNamespace().equals("fabricskyboxes")
                        && id.getPath().endsWith(".json")).isEmpty();
    }

    private static boolean replaces(ResourceManager resources, String path) {
        return resources.getResource(Identifier.ofVanilla(path))
                .map(resource -> !resource.getPackId().equals("vanilla")).orElse(false);
    }

    public static CustomSky active(ClientWorld world) {
        WorldTweaks module = WorldTweaks.getActive();
        if (module == null || module.customSkyModes.is("Normal") || world.getRegistryKey() != World.OVERWORLD
                || world.getDimension().skybox() != DimensionType.Skybox.OVERWORLD) return null;
        if (!module.overridePack.getValue() && (packSky || ShaderPackCompat.active())) return null;

        return switch (module.customSkyModes.getValue()) {
            case "Aurora" -> AURORA;
            case "Nebula" -> NEBULA;
            case "Galaxy" -> GALAXY;
            case "GoldenHour" -> GOLDEN_HOUR;
            default -> null;
        };
    }

    public void draw(WorldTweaks module) {
        MinecraftClient client = MinecraftClient.getInstance();
        float phase = (System.nanoTime() - START) % period / (float) period;
        // Use the game's per-draw buffer for the horizon, phase and visibility flags.
        boolean clouds = module.clouds.getValue() && client.options.getCloudRenderModeValue() != CloudRenderMode.OFF;
        int flags = (module.stars.getValue() ? 1 : 0) | (clouds ? 2 : 0)
                | (module.sun.getValue() ? 4 : 0);
        var transforms = RenderSystem.getDynamicUniforms().write(RenderSystem.getModelViewMatrix(),
                new Vector4f(horizon, phase), new Vector3f(shaderId, flags, 0), new Matrix4f());
        var target = client.getFramebuffer().getColorAttachmentView();
        try (var pass = RenderSystem.getDevice().createCommandEncoder()
                .createRenderPass(() -> "Omix custom sky", target, OptionalInt.empty())) {
            pass.setPipeline(PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.draw(0, 3);
        }
    }
}
