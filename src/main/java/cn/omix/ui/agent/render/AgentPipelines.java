package cn.omix.ui.agent.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;

/**
 * Custom GUI render pipelines for Codex / ZCode Agent screens on Minecraft 1.21.11.
 */
public final class AgentPipelines {
    /**
     * Vanilla GUI snippet (position + colour, translucent blending, gui shader) with culling
     * disabled so arbitrary anti-aliased shapes (rounded rectangles, rings, Gaussian shadows,
     * gradient bars, circles) can be submitted directly as quad batches to {@code DrawContext}.
     */
    public static final RenderPipeline GUI_SHAPES = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_SNIPPET)
                    .withLocation(Identifier.of("omix", "pipeline/agent_gui_shapes"))
                    .withVertexFormat(VertexFormats.POSITION_COLOR, VertexFormat.DrawMode.QUADS)
                    .withCull(false)
                    .build()
    );

    private AgentPipelines() {
    }

    /** Forces pipeline registration before Minecraft reloads shaders. */
    public static void init() {
    }
}
