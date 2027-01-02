package injection;

import cn.omix.event.impl.KeyInputEvent;
import cn.omix.music.TritiumMusicScreen;
import cn.omix.util.IMinecraft;
import cn.omix.util.imgui.ImGuiRuntime;
import net.minecraft.client.Keyboard;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static org.lwjgl.glfw.GLFW.GLFW_KEY_UNKNOWN;
import static org.lwjgl.glfw.GLFW.GLFW_PRESS;
import static org.lwjgl.glfw.GLFW.GLFW_RELEASE;
import static org.lwjgl.glfw.GLFW.GLFW_REPEAT;

@Mixin(Keyboard.class)
public class MixinKeyboard implements IMinecraft {
    @Unique private int omix$musicShortcutKey = GLFW_KEY_UNKNOWN;
    @Unique private boolean omix$ignoreShortcutChar;

    @Inject(method = "onKey", at = @At(value = "HEAD"), cancellable = true)
    private void onKey(long window, int action, KeyInput input, CallbackInfo ci) {
        if (window != mc.getWindow().getHandle()) return;

        omix$ignoreShortcutChar = false;
        var imgui = ImGuiRuntime.input(window);
        if (imgui != null && imgui.key(input.key(), action)) {
            ci.cancel();
            return;
        }
        if (omix$musicShortcutKey != GLFW_KEY_UNKNOWN && input.key() == omix$musicShortcutKey) {
            if (action == GLFW_REPEAT) {
                omix$ignoreShortcutChar = true;
                ci.cancel();
                return;
            }
            omix$musicShortcutKey = GLFW_KEY_UNKNOWN;
        }
        if (action == GLFW_PRESS && mc.currentScreen instanceof TritiumMusicScreen music
                && music.closeOnShortcut(input.key())) {
            omix$ignoreMusicShortcutFollowups(input.key());
            ci.cancel();
            return;
        }

        if (action == GLFW_RELEASE || action == GLFW_PRESS) {
            boolean hadScreen = mc.currentScreen != null;
            KeyInputEvent event = new KeyInputEvent(input.key(), action);
            instance.getEventManager().call(event);
            if (!hadScreen && mc.currentScreen != null) {
                // The module already consumed this key to open a screen. Vanilla would otherwise
                // dispatch the same press to that new screen (and immediately close ClickGUI).
                if (mc.currentScreen instanceof cn.omix.ui.sigma.SigmaClickGuiScreen sigma) {
                    sigma.ignoreOpeningKeyUntilRelease(input.key());
                }
                if (mc.currentScreen instanceof cn.omix.ui.skeet.SkeetClickGuiScreen skeet) {
                    skeet.ignoreOpeningKeyUntilRelease(input.key());
                }
                if (mc.currentScreen instanceof cn.omix.ui.setsuna.SetsunaClickGuiScreen setsuna) {
                    setsuna.ignoreOpeningKeyUntilRelease(input.key());
                }
                if (mc.currentScreen instanceof cn.omix.ui.panel.PanelClickGuiScreen panel) {
                    panel.ignoreOpeningKeyUntilRelease(input.key());
                }
                if (action == GLFW_PRESS && mc.currentScreen instanceof TritiumMusicScreen) {
                    omix$ignoreMusicShortcutFollowups(input.key());
                }
                ci.cancel();
            }
        }
    }

    @Unique
    private void omix$ignoreMusicShortcutFollowups(int key) {
        // GLFW sends character and repeat events separately from the press that switched screens.
        omix$musicShortcutKey = key;
        omix$ignoreShortcutChar = true;
    }

    @Inject(method = "onChar", at = @At("HEAD"), cancellable = true)
    private void onChar(long window, CharInput input, CallbackInfo ci) {
        if (omix$ignoreShortcutChar && window == mc.getWindow().getHandle()) {
            ci.cancel();
            return;
        }
        var imgui = ImGuiRuntime.input(window);
        if (imgui != null && imgui.character(input.codepoint())) ci.cancel();
    }
}
