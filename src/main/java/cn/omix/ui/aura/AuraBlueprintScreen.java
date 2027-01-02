package cn.omix.ui.aura;

import cn.omix.Client;
import cn.omix.module.impl.combat.aura.AuraRotation;
import cn.omix.module.impl.combat.aura.RotationGraph;
import cn.omix.util.imgui.ImGuiLayer;
import cn.omix.util.imgui.ImGuiRuntime;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.io.IOException;

public final class AuraBlueprintScreen extends Screen implements ImGuiLayer {
    private final Screen parent;
    private final AuraRotation rotation;
    private final BlueprintEditor editor;

    public AuraBlueprintScreen(Screen parent, AuraRotation rotation) {
        super(Text.literal("Aura Rotation Blueprint"));
        this.parent = parent;
        this.rotation = rotation;
        editor = new BlueprintEditor(rotation.edit(), this::apply);
    }

    private void apply(RotationGraph graph) throws IOException {
        RotationGraph previous = rotation.edit();
        rotation.apply(graph);
        try {
            Client.instance.getConfigManager().saveConfigChecked("Default");
        } catch (IOException | RuntimeException error) {
            rotation.apply(previous);
            Client.logger.warn("Could not persist Aura rotation blueprint", error);
            throw new IOException(error);
        }
    }

    @Override public void initImGui() { editor.init(); }
    @Override public void renderImGui() { editor.render(); }
    @Override public boolean shouldPause() { return false; }
    @Override public boolean shouldCloseOnEsc() { return ImGuiRuntime.isUnavailable(); }

    @Override public void tick() {
        if (editor.closed()) close();
    }

    @Override public void close() { client.setScreen(parent); }

    @Override public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {}

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, width, height, 0xff101318);
        if (ImGuiRuntime.isUnavailable()) {
            context.drawCenteredTextWithShadow(textRenderer, "ImGui could not start. Check the log and press Esc to go back.",
                    width / 2, height / 2, 0xffffffff);
        }
    }
}
