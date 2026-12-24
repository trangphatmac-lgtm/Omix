package injection;

import cn.omix.util.ai.AiContainerTools;
import cn.omix.Client;
import cn.omix.event.impl.RotationAppliedEvent;
import cn.omix.event.impl.HandleInputEvent;
import cn.omix.module.impl.move.Fly;
import cn.omix.module.impl.move.NoSlowDown;
import net.minecraft.entity.player.PlayerInventory;
import cn.omix.event.impl.TickEvent;
import cn.omix.event.impl.WorldEvent;
import cn.omix.module.impl.player.ChestArua;
import cn.omix.module.impl.world.BedBreaker;
import cn.omix.module.impl.world.Scaffold;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.util.player.chest.ChestScreenGuard;
import cn.omix.util.IMinecraft;
import cn.omix.util.Util;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.InactivityFpsLimiter;
import net.minecraft.client.world.ClientWorld;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
public abstract class MixinMinecraftClient implements IMinecraft {
    @Inject(method = "getFramebuffer", at = @At("HEAD"), cancellable = true)
    private void omix$sigmaRearFramebuffer(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<net.minecraft.client.gl.Framebuffer> cir) {
        var target = cn.omix.util.sigma.SigmaRearView.target();
        if (target != null) cir.setReturnValue(target);
    }
    @Inject(method = "hasOutline", at = @At("HEAD"), cancellable = true)
    private void omix$sigmaOutline(net.minecraft.entity.Entity entity,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (Client.instance == null || Client.instance.getModuleManager() == null) return;
        var esp = Client.instance.getModuleManager().getModule(cn.omix.module.impl.render.ESP.class);
        if (esp != null && esp.sigmaOutline(entity)) cir.setReturnValue(true);
    }
    @Final
    @Shadow
    public GameOptions options;

    @Inject(method = "<init>", at = @At(value = "FIELD", target = "Lnet/minecraft/client/MinecraftClient;instance:Lnet/minecraft/client/MinecraftClient;", shift = At.Shift.AFTER, opcode = Opcodes.PUTSTATIC))
    private void preInit(CallbackInfo ci) {
        Client.instance = new Client();
        Client.logger = LogManager.getLogger(Client.name);
    }

    @Inject(method = "<init>", at = @At(value = "FIELD", target = "Lnet/minecraft/client/MinecraftClient;inGameHud:Lnet/minecraft/client/gui/hud/InGameHud;", shift = At.Shift.AFTER, opcode = Opcodes.PUTFIELD))
    private void postInit(CallbackInfo ci) {
        Client.instance.init();
    }

    @Inject(method = "stop", at = @At("HEAD"))
    private void omix$shutdownBeforeGraphics(CallbackInfo ci) {
        // Save enabled states, then release scripts while the world and renderer still exist.
        if (Client.instance != null) Client.instance.shutdown();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void tick(CallbackInfo ci) {
        ChestScreenGuard.clientTick();
        AiContainerTools.clientTick(mc);
        if (mc.player == null || mc.world == null) return;

        if (mc.player.isOnGround()) {
            Util.offGroundTicks = 0;
            Util.onGroundTicks++;
        } else {
            Util.onGroundTicks = 0;
            Util.offGroundTicks++;
        }

        instance.getEventManager().call(new TickEvent());
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/MinecraftClient;handleInputEvents()V", shift = At.Shift.BEFORE))
    private void beforeHandleInputEvents(CallbackInfo ci) {
        if (mc.player == null || mc.world == null) return;
        instance.getEventManager().call(new RotationAppliedEvent());
    }

    @Inject(method = "handleInputEvents", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;isUsingItem()Z", ordinal = 0))
    private void omix$projectileInput(CallbackInfo ci) {
        instance.getEventManager().call(new HandleInputEvent());
    }

    @Redirect(method = "handleInputEvents", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/player/PlayerInventory;setSelectedSlot(I)V"))
    private void omix$noSlowHotbar(PlayerInventory inventory, int slot) {
        var grim = NoSlowDown.activeGrim();
        if (grim == null || !grim.lockSlot()) inventory.setSelectedSlot(slot);
    }

    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void omix$noSlowInventoryGuard(CallbackInfo ci) {
        var grim = NoSlowDown.activeGrim();
        if (grim != null && grim.blockUseThisTick()) ci.cancel();
    }

    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void omix$bedBreakerAttack(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (Fly.blocksRewoundInput() || BedBreaker.blocksBreakingInput()) cir.setReturnValue(false);
    }

    @Inject(method = "handleBlockBreaking", at = @At("HEAD"), cancellable = true)
    private void omix$bedBreakerBreaking(boolean breaking, CallbackInfo ci) {
        if (Fly.blocksRewoundInput() || BedBreaker.blocksBreakingInput()) ci.cancel();
    }

    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void omix$manualUse(CallbackInfo ci) {
        if (instance == null || instance.getModuleManager() == null) return;

        // Both clicks and held use reach doItemUse. Keep the key state for Keep Y
        // and let the scaffold modules place directly through interactBlock.
        var modules = instance.getModuleManager();
        NoSlowDown noSlow = modules.getModule(NoSlowDown.class);
        if (Fly.blocksRewoundInput() || noSlow != null && noSlow.blockRewoundUse()) {
            ci.cancel();
            return;
        }
        Scaffold scaffold = modules.getModule(Scaffold.class);
        ScaffoldX scaffoldX = modules.getModule(ScaffoldX.class);
        if ((scaffold != null && scaffold.isNativeBehaviorActive())
                || (scaffoldX != null && scaffoldX.isNativeBehaviorActive())) {
            ci.cancel();
            return;
        }

        ChestArua chestArua = modules.getModule(ChestArua.class);
        if (chestArua != null && chestArua.handleManualUse()) {
            ci.cancel();
        }
    }

    // The one-argument overload delegates here, while normal disconnect calls this overload directly.
    @Inject(method = "setWorld(Lnet/minecraft/client/world/ClientWorld;Z)V", at = @At("HEAD"))
    private void setWorld(ClientWorld world, boolean stopSounds, CallbackInfo ci) {
        ChestScreenGuard.clear();
        instance.getEventManager().call(new WorldEvent(world));
    }

    @Inject(method = "setScreen", at = @At("RETURN"))
    private void omix$chestAruaScreenChanged(CallbackInfo ci) {
        ChestScreenGuard.screenChanged();
        if (instance == null || instance.getModuleManager() == null) return;

        ChestArua chestArua = instance.getModuleManager().getModule(ChestArua.class);
        if (chestArua != null) chestArua.onScreenChanged();
    }

    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/option/InactivityFpsLimiter;update()I"))
    private int render(InactivityFpsLimiter instance) {
        return options.getMaxFps().getValue();
    }
}
