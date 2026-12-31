package injection;

import cn.omix.event.impl.Render3DEvent;
import cn.omix.event.impl.RenderFrameEvent;
import cn.omix.module.impl.move.Fly;
import cn.omix.module.impl.move.Speed;
import cn.omix.module.impl.player.Freecam;
import cn.omix.module.impl.render.NoHurtCam;
import cn.omix.module.impl.render.OrbitParticles;
import cn.omix.module.impl.render.Zoom;
import cn.omix.util.IMinecraft;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.render.*;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
public abstract class MixinGameRenderer implements IMinecraft {

    @Shadow
    public abstract Camera getCamera();

    @Shadow
    @Final
    private BufferBuilderStorage buffers;

    @Unique private float omix$handFov;

    @Inject(method = "render", at = @At("HEAD"))
    private void omix$driveWebUi(CallbackInfo ci) {
        cn.omix.util.opai.layout.HudLayouts.INSTANCE.beginFrame();
        cn.omix.util.opai.island.DynamicIslandManager.beginExtraction();
        cn.omix.util.sigma.SigmaRearView.get().prepareFrame();
        cn.omix.util.sigma.SigmaMaskEffect.releaseUnused();
        cn.omix.util.sigma.SigmaBlur.releaseUnused();
    }

    @Inject(method = "renderWorld", at = @At("HEAD"))
    private void omix$sigmaRearView(RenderTickCounter tickCounter, CallbackInfo ci) {
        cn.omix.util.sigma.SigmaRearView.get().renderWorld(tickCounter);
    }

    @Inject(method = "renderWorld", at = @At("RETURN"))
    private void omix$sigmaBlur(RenderTickCounter tickCounter, CallbackInfo ci) {
        cn.omix.util.sigma.SigmaBlur.capture();
    }

    @Inject(method = "getCamera", at = @At("HEAD"), cancellable = true)
    private void omix$sigmaRearCamera(CallbackInfoReturnable<Camera> cir) {
        Camera camera = cn.omix.util.sigma.SigmaRearView.renderingCamera();
        if (camera != null) cir.setReturnValue(camera);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void omix$afterRenderFrame(RenderTickCounter tickCounter, boolean tick, CallbackInfo ci) {
        if (!mc.skipGameRender && mc.isFinishedLoading() && tick && mc.world != null && mc.player != null) {
            instance.getEventManager().call(new RenderFrameEvent());
        }
    }

    @Inject(method = "renderWorld", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/WorldRenderer;render(Lnet/minecraft/client/util/memory/ObjectAllocator;Lnet/minecraft/client/render/RenderTickCounter;ZLnet/minecraft/client/render/Camera;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V", shift = At.Shift.AFTER))
    private void renderWorld(RenderTickCounter renderTickCounter, CallbackInfo ci, @Local(ordinal = 0) Matrix4f projectionMatrix, @Local(ordinal = 1) Matrix4f modelViewMatrix) {
        MatrixStack matrixStack = new MatrixStack();
        matrixStack.peek().getPositionMatrix().set(modelViewMatrix);

        VertexConsumerProvider.Immediate consumers = this.buffers.getEntityVertexConsumers();
        Render3DEvent event = new Render3DEvent(matrixStack, consumers, renderTickCounter.getTickProgress(true), projectionMatrix, modelViewMatrix);
        instance.getEventManager().call(event);
        consumers.draw();
    }

    @Inject(at = @At("HEAD"), method = "tiltViewWhenHurt(Lnet/minecraft/client/util/math/MatrixStack;F)V", cancellable = true)
    private void tiltViewWhenHurt(MatrixStack matrices, float tickProgress, CallbackInfo ci) {
        if (instance.getModuleManager().getModule(NoHurtCam.class).isNativeBehaviorActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void getFov(Camera camera, float tickProgress, boolean changingFov, CallbackInfoReturnable<Float> cir) {
        Zoom zoom = Zoom.getInstance();
        if (zoom != null) {
            cir.setReturnValue(zoom.applyFov(cir.getReturnValue()));
        }
    }

    @Inject(method = "renderHand", at = @At("HEAD"), cancellable = true)
    private void renderHand(float tickProgress, boolean sleeping, Matrix4f positionMatrix, CallbackInfo ci) {
        Zoom zoom = Zoom.getInstance();
        if (zoom != null && zoom.shouldHideHand()) {
            ci.cancel();
        }
    }

    @ModifyArg(method = "renderWorld", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/render/ProjectionMatrix3;set(IIF)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"), index = 2)
    private float omix$captureHandFov(float fov) {
        omix$handFov = fov;
        return fov;
    }

    @Inject(method = "renderHand", at = @At("TAIL"))
    private void omix$drawOrbitParticles(float tickProgress, boolean sleeping, Matrix4f positionMatrix, CallbackInfo ci) {
        instance.getModuleManager().getModule(OrbitParticles.class).renderHand(omix$handFov);
    }

    @Inject(at = @At("HEAD"), method = "bobView(Lnet/minecraft/client/util/math/MatrixStack;F)V", cancellable = true)
    private void omix$disableFreecamBobbing(MatrixStack matrices, float tickProgress, CallbackInfo ci) {
        if (Freecam.isActive()) {
            ci.cancel();
        }
    }

    @ModifyExpressionValue(method = "bobView", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerLikeState;lerpMovement(F)F"))
    private float omix$rewoundBobbing(float movement) {
        if (mc.getCameraEntity() != mc.player || instance == null || instance.getModuleManager() == null) return movement;
        Fly fly = instance.getModuleManager().getModule(Fly.class);
        if (fly != null && fly.useRewoundBobbing()) return 0.1F;
        Speed speed = instance.getModuleManager().getModule(Speed.class);
        return speed != null && (speed.isGroundViewActive() || speed.disableRewoundBobbing()) ? 0F : movement;
    }
}
