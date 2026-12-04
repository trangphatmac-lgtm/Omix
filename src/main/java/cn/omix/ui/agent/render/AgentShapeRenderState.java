package cn.omix.ui.agent.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import org.joml.Matrix3x2fc;
import org.jspecify.annotations.Nullable;

/**
 * A quad list submitted to Minecraft 1.21.11's GUI render state. {@code positions} holds x/y pairs
 * and {@code colors} one ARGB value per vertex; every four vertices form a quad (triangles repeat
 * their apex as the fourth vertex so GUI quad indexing remains valid).
 */
public record AgentShapeRenderState(
        RenderPipeline pipeline,
        Matrix3x2fc pose,
        float[] positions,
        int[] colors,
        int vertexCount,
        @Nullable ScreenRect scissorArea,
        @Nullable ScreenRect bounds
) implements SimpleGuiElementRenderState {

    @Override
    public void setupVertices(VertexConsumer consumer) {
        for (int i = 0; i < vertexCount; i++) {
            consumer.vertex(pose, positions[i * 2], positions[i * 2 + 1]).color(colors[i]);
        }
    }

    @Override
    public TextureSetup textureSetup() {
        return TextureSetup.empty();
    }
}
