package injection;

import cn.omix.event.impl.MouseScrollEvent;
import cn.omix.module.impl.player.AutoBlockIn;
import cn.omix.util.IMinecraft;
import cn.omix.util.imgui.ImGuiRuntime;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mouse.class)
public class MixinMouse implements IMinecraft {

    @Inject(method = "onMouseButton", at = @At("HEAD"), cancellable = true)
    private void onMouseButton(long window, MouseInput input, int action, CallbackInfo ci) {
        var imgui = ImGuiRuntime.input(window);
        if (imgui != null && imgui.button(input.button(), action)) {
            ci.cancel();
            return;
        }
        // Let releases clear vanilla's mouse state even when a press was suppressed.
        if (action == GLFW.GLFW_PRESS && window == mc.getWindow().getHandle()
                && (AutoBlockIn.blocksMouseInput() || AutoBlockIn.isActivationMouseButton(input.button()))) {
            ci.cancel();
        }
    }

    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void onMouseScroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        var imgui = ImGuiRuntime.input(window);
        if (imgui != null && imgui.scroll(horizontal, vertical)) {
            ci.cancel();
            return;
        }
        MouseScrollEvent event = new MouseScrollEvent(horizontal, vertical);
        instance.getEventManager().call(event);

        if (event.isCancelled()) {
            ci.cancel();
        }
    }
}
