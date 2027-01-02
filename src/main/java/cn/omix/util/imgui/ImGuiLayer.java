package cn.omix.util.imgui;

/** Opt in from a Minecraft Screen. Window coordinates are independent of the GUI scale. */
@FunctionalInterface
public interface ImGuiLayer {
    /** Called once with a fresh context before the renderer uploads the font atlas. */
    default void initImGui() {}

    /** Called between ImGui.newFrame() and ImGui.render(), after the ordinary GUI pass. */
    void renderImGui();
}
