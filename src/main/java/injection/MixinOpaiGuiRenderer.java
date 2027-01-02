package injection;

import cn.omix.util.imgui.ImGuiRuntime;
import cn.omix.util.opai.OpaiRuntime;
import cn.omix.util.opai.render.HudBackdrop;
import cn.omix.util.opai.render.NVGRenderer;
import net.minecraft.client.gui.render.GuiRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderer.class)
public abstract class MixinOpaiGuiRenderer {
    @Inject(method = "render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V", at = @At("HEAD"))
    private void omix$renderHud(CallbackInfo ci) {
        HudBackdrop.prepare();
        OpaiRuntime.renderHud();
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V", at = @At("TAIL"))
    private void omix$renderScreen(CallbackInfo ci) {
        OpaiRuntime.renderScreen();
        ImGuiRuntime.renderScreen();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void omix$closeNano(CallbackInfo ci) {
        ImGuiRuntime.close();
        NVGRenderer.close();
    }
}
