package cn.omix.util.imgui;

import cn.omix.util.opai.render.GLUtility;
import com.mojang.blaze3d.systems.RenderSystem;
import imgui.ImGui;
import imgui.gl3.ImGuiImplGl3;
import imgui.internal.ImGuiContext;
import net.minecraft.client.MinecraftClient;
import org.slf4j.LoggerFactory;

import java.util.OptionalInt;

/** The GUI renderer owns the GL resources. No native calls until a screen opts in. */
public final class ImGuiRuntime {
    private static ImGuiContext context;
    private static ImGuiImplGl3 renderer;
    private static ImGuiLayer owner;
    private static ImGuiInput input;
    private static long lastFrame;
    private static boolean failed;

    private ImGuiRuntime() {}

    public static boolean isUnavailable() { return failed; }

    public static ImGuiInput input(long window) {
        if (owner == null) return null;
        var mc = MinecraftClient.getInstance();
        return mc.currentScreen == owner && mc.getOverlay() == null && mc.isWindowFocused()
                && mc.getWindow().getHandle() == window ? input : null;
    }

    public static void renderScreen() {
        var mc = MinecraftClient.getInstance();
        if (owner != null && mc.currentScreen != owner) close();
        if (failed || !(mc.currentScreen instanceof ImGuiLayer layer)) return;
        if (mc.getOverlay() != null) {
            if (input != null) input.reset();
            return;
        }

        var target = mc.getFramebuffer();
        var window = mc.getWindow();
        int width = window.getWidth(), height = window.getHeight();
        if (width <= 0 || height <= 0 || target == null || target.getColorAttachmentView() == null
                || target.textureWidth <= 0 || target.textureHeight <= 0) return;

        GLUtility.setup();
        GLUtility.push();
        try {
            // Reset the sampler and pixel unpack state before uploading the font atlas.
            GLUtility.prepareNanoVG();
            var previous = ImGui.getCurrentContext();
            try {
                if (context == null) {
                    context = ImGui.createContext();
                    ImGui.setCurrentContext(context);
                    ImGui.getIO().setIniFilename(null);
                    layer.initImGui();
                    renderer = new ImGuiImplGl3();
                    renderer.init("#version 150");
                    input = new ImGuiInput(mc);
                    owner = layer;
                } else {
                    ImGui.setCurrentContext(context);
                }

                var io = ImGui.getIO();
                io.setDisplaySize(width, height);
                io.setDisplayFramebufferScale((float) target.textureWidth / width, (float) target.textureHeight / height);
                long now = System.nanoTime();
                io.setDeltaTime(lastFrame == 0 ? 1f / 60 : Math.clamp((now - lastFrame) * 1e-9f, 0.00001f, 0.1f));
                lastFrame = now;
                input.update(mc, io);
                renderer.newFrame();
                ImGui.newFrame();
                layer.renderImGui();
                ImGui.render();
                input.capture(io);

                var data = ImGui.getDrawData();
                if (data.getCmdListsCount() == 0) return;
                try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                        () -> "omix/imgui", target.getColorAttachmentView(), OptionalInt.empty())) {
                    renderer.renderDrawData(data);
                }
            } finally {
                ImGui.setCurrentContext(previous);
            }
        } catch (LinkageError error) {
            failed = true;
            owner = null;
            LoggerFactory.getLogger("omix-imgui").error("ImGui native backend unavailable", error);
        } finally {
            GLUtility.pop();
        }
    }

    public static void close() {
        if (context == null) return;
        var previous = ImGui.getCurrentContext();
        ImGui.setCurrentContext(context);
        try {
            if (renderer != null) renderer.shutdown();
        } finally {
            ImGui.destroyContext(context);
            ImGui.setCurrentContext(previous);
            context = null;
            renderer = null;
            owner = null;
            input = null;
            lastFrame = 0;
        }
    }
}
