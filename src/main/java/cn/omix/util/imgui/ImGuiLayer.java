package cn.omix.util.imgui;

/** Opt in from a Minecraft Screen. Window coordinates are independent of the GUI scale. */
@FunctionalInterface
public interface ImGuiLayer {
    /** Called between ImGui.newFrame() and ImGui.render(), after the ordinary GUI pass. */
    void renderImGui();
}
