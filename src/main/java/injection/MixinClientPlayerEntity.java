package injection;

import cn.omix.util.ai.AiContainerTools;
import cn.omix.Client;
import cn.omix.event.impl.*;
import cn.omix.module.impl.player.Freecam;
import cn.omix.module.impl.move.NoSlowDown;
import cn.omix.module.impl.move.Sprint;
import cn.omix.util.player.chest.ChestScreenGuard;
import cn.omix.module.impl.world.GhostHand;
import cn.omix.module.impl.world.ScaffoldX;
import cn.omix.util.IMinecraft;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.client.input.Input;
import net.minecraft.entity.MovementType;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.world.RaycastContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayerEntity.class)
public abstract class MixinClientPlayerEntity extends AbstractClientPlayerEntity implements IMinecraft {

    @Shadow
    protected int ticksLeftToDoubleTapSprint;

    @Shadow
    private double lastXClient;
    @Shadow
    private double lastYClient;
    @Shadow
    private double lastZClient;
    @Shadow
    private float lastYawClient;
    @Shadow
    private float lastPitchClient;

    @Shadow
    private boolean lastOnGround;
    @Shadow
    private boolean lastHorizontalCollision;
    @Shadow
    private boolean autoJumpEnabled;
    @Shadow
    private int ticksSinceLastPositionPacketSent;

    @Shadow @Final
    public ClientPlayNetworkHandler networkHandler;
    @Shadow @Final
    protected MinecraftClient client;

    @Shadow
    public Input input;

    @Unique
    private Input omix$freecamInput;

    @Unique
    private int omix$freecamInputSwapDepth;

    @Shadow
    private void sendSprintingPacket() {}
    @Shadow
    protected abstract boolean isCamera();

    public MixinClientPlayerEntity(ClientWorld world, GameProfile profile) {
        super(world, profile);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void tick(CallbackInfo ci) {
        UpdateEvent event = new UpdateEvent();
        Client.instance.getEventManager().call(event);
        if (event.isCancelled()) {
            ci.cancel();
            return;
        }
        omix$swapFreecamInput();
    }

    @Inject(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/AbstractClientPlayerEntity;tick()V"),
            cancellable = true, require = 1)
    private void omix$beforePlayerUpdate(CallbackInfo ci) {
        PlayerUpdateEvent event = new PlayerUpdateEvent();
        Client.instance.getEventManager().call(event);
        if (event.isCancelled()) {
            ChestScreenGuard.playerTickCompleted();
            omix$restoreFreecamInput();
            ci.cancel();
        }
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void omix$restoreFreecamInput(CallbackInfo ci) {
        ChestScreenGuard.playerTickCompleted();
        omix$restoreFreecamInput();
        Client.instance.getEventManager().call(new PlayerPostTickEvent());
    }

    @Inject(method = "tickRiding", at = @At("HEAD"))
    private void omix$swapFreecamRidingInput(CallbackInfo ci) {
        omix$swapFreecamInput();
    }

    @Inject(method = "tickRiding", at = @At("RETURN"))
    private void omix$restoreFreecamRidingInput(CallbackInfo ci) {
        omix$restoreFreecamInput();
    }

    @Unique
    private void omix$swapFreecamInput() {
        if (!Freecam.isActive()) return;

        omix$freecamInputSwapDepth++;
        if (omix$freecamInputSwapDepth > 1) return;

        omix$freecamInput = this.input;
        omix$freecamInput.tick();
        this.input = new Input();
    }

    @Unique
    private void omix$restoreFreecamInput() {
        if (omix$freecamInputSwapDepth > 0) {
            omix$freecamInputSwapDepth--;
        }

        if (omix$freecamInputSwapDepth > 0 || omix$freecamInput == null) return;

        this.input = omix$freecamInput;
        omix$freecamInput = null;
    }

    @Inject(method = "tickMovement", at = @At("HEAD"))
    private void tickMovement(CallbackInfo ci) {
        ChestScreenGuard.beforePlayerMovement();
        Client.instance.getEventManager().call(new LivingUpdateEvent());
    }

    // Run after vanilla sprint decisions, before the sprint impulse is calculated by jump().
    @Inject(method = "tickMovement", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/AbstractClientPlayerEntity;tickMovement()V"))
    private void omix$scaffoldSprint(CallbackInfo ci) {
        if (instance == null || instance.getModuleManager() == null || (Object) this != mc.player) return;
        ScaffoldX scaffold = instance.getModuleManager().getModule(ScaffoldX.class);
        if (scaffold != null) scaffold.applySprint();
    }

    @Inject(method = "closeHandledScreen", at = @At("HEAD"), cancellable = true)
    private void omix$waitForNeutralChestInput(CallbackInfo ci) {
        if (ChestScreenGuard.deferClose()) ci.cancel();
    }

    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void move(MovementType movementType, Vec3d movement, CallbackInfo ci) {
        MoveEvent event = new MoveEvent(movement.x, movement.y, movement.z, movementType);
        Client.instance.getEventManager().call(event);

        if (event.isCancelled()) {
            ci.cancel();
        } else if (event.getX() != movement.x || event.getY() != movement.y || event.getZ() != movement.z) {
            super.move(movementType, new Vec3d(event.getX(), event.getY(), event.getZ()));
            ci.cancel();
        }
    }

    @Inject(method = "isSneaking", at = @At("HEAD"), cancellable = true)
    private void omix$freecamSneaking(CallbackInfoReturnable<Boolean> cir) {
        if (Freecam.isActive()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "getCrosshairTarget", at = @At("HEAD"), cancellable = true)
    private void omix$freecamCrosshair(float tickDelta, net.minecraft.entity.Entity cameraEntity,
                                        CallbackInfoReturnable<HitResult> cir) {
        if (!Freecam.isActive()) return;

        Vec3d start = Freecam.getCameraPosition(tickDelta);
        Vec3d end = start.add(Freecam.getCameraDirection(this.getBlockInteractionRange()));
        cir.setReturnValue(this.getEntityWorld().raycast(new RaycastContext(
                start,
                end,
                RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE,
                this
        )));
    }

    @Inject(method = "getCrosshairTarget", at = @At("RETURN"), cancellable = true)
    private void omix$ghostHandCrosshair(float tickProgress, net.minecraft.entity.Entity cameraEntity,
                                         CallbackInfoReturnable<HitResult> cir) {
        if (instance.getModuleManager() == null) return;

        GhostHand ghostHand = instance.getModuleManager().getModule(GhostHand.class);
        if (ghostHand == null || !ghostHand.canReachThroughWalls()) return;

        HitResult vanillaTarget = cir.getReturnValue();
        if (vanillaTarget instanceof BlockHitResult blockTarget
                && ghostHand.isInteractable(this.getEntityWorld().getBlockState(blockTarget.getBlockPos()), blockTarget.getBlockPos())) {
            return;
        }

        BlockHitResult throughWallTarget = ghostHand.findThroughWallTarget(cameraEntity, tickProgress);
        if (throughWallTarget != null) {
            cir.setReturnValue(throughWallTarget);
        }
    }

    @Inject(method = "isBlockedFromSprinting", at = @At("RETURN"), cancellable = true)
    private void omix$noSlowSprint(CallbackInfoReturnable<Boolean> cir) {
        if (instance == null || instance.getModuleManager() == null) return;
        NoSlowDown noSlow = instance.getModuleManager().getModule(NoSlowDown.class);
        if (noSlow != null && noSlow.allowGrimSprint()) cir.setReturnValue(false);
    }

    @ModifyExpressionValue(
            method = {"canStartSprinting", "shouldStopSprinting", "shouldStopSwimSprinting"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/input/Input;hasForwardMovement()Z")
    )
    private boolean omix$omniSprintMovement(boolean forwardMovement) {
        if (forwardMovement || instance == null || instance.getModuleManager() == null) return forwardMovement;
        Sprint sprint = instance.getModuleManager().getModule(Sprint.class);
        return sprint != null && sprint.isOmniSprintActive()
                && this.input != null && this.input.getMovementInput().lengthSquared() > 1.0E-10F;
    }

    @Redirect(method = "applyMovementSpeedFactors", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/network/ClientPlayerEntity;isUsingItem()Z"))
    private boolean bypassVanillaItemSlowdown(ClientPlayerEntity player) {
        return false;
    }

    @Inject(method = "applyMovementSpeedFactors", at = @At("RETURN"), cancellable = true)
    private void applyCustomItemSlowdown(Vec2f input, CallbackInfoReturnable<Vec2f> cir) {
        if (this.isUsingItem() && !this.hasVehicle()) {
            SlowEvent event = new SlowEvent(0.2F, 0.2F);
            instance.getEventManager().call(event);

            if (!event.isCancelled()) {
                cir.setReturnValue(new Vec2f(cir.getReturnValue().x * event.getSideways(), cir.getReturnValue().y * event.getForward()));
                this.ticksLeftToDoubleTapSprint = 0;
            }
        }
    }

    @Inject(method = "sendMovementPackets", at = @At("HEAD"), cancellable = true)
    private void sendMovementPackets(final CallbackInfo ci) {
        this.sendSprintingPacket();

        if (this.isCamera()) {
            MotionEvent event = new MotionEvent(this.getX(), this.getY(), this.getZ(), this.getYaw(), this.getPitch(), this.isOnGround(), this.horizontalCollision);
            Client.instance.getEventManager().call(event);

            if (!event.isCancelled()) {
                double d = event.getX() - this.lastXClient;
                double e = event.getY() - this.lastYClient;
                double f = event.getZ() - this.lastZClient;
                double g = event.getYaw() - this.lastYawClient;
                double h = event.getPitch() - this.lastPitchClient;

                ++this.ticksSinceLastPositionPacketSent;

                boolean isPosChanged = !event.isPositionOmitted()
                        && (MathHelper.squaredMagnitude(d, e, f) > MathHelper.square(2.0E-4) || this.ticksSinceLastPositionPacketSent >= 20);
                boolean isLookChanged = g != 0.0 || h != 0.0;

                if (isPosChanged && isLookChanged) {
                    this.networkHandler.sendPacket(new PlayerMoveC2SPacket.Full(new Vec3d(event.getX(), event.getY(), event.getZ()), event.getYaw(), event.getPitch(), event.isOnGround(), event.isHorizontalCollision()));
                } else if (isPosChanged) {
                    this.networkHandler.sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(new Vec3d(event.getX(), event.getY(), event.getZ()), event.isOnGround(), event.isHorizontalCollision()));
                } else if (isLookChanged) {
                    this.networkHandler.sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(event.getYaw(), event.getPitch(), event.isOnGround(), event.isHorizontalCollision()));
                } else if (this.lastOnGround != event.isOnGround() || this.lastHorizontalCollision != event.isHorizontalCollision()) {
                    this.networkHandler.sendPacket(new PlayerMoveC2SPacket.OnGroundOnly(event.isOnGround(), event.isHorizontalCollision()));
                }

                if (isPosChanged) {
                    this.lastXClient = event.getX();
                    this.lastYClient = event.getY();
                    this.lastZClient = event.getZ();
                    this.ticksSinceLastPositionPacketSent = 0;
                }

                if (isLookChanged) {
                    this.lastYawClient = event.getYaw();
                    this.lastPitchClient = event.getPitch();
                }

                this.lastOnGround = event.isOnGround();
                this.lastHorizontalCollision = event.isHorizontalCollision();
                this.autoJumpEnabled = this.client.options.getAutoJump().getValue();
                AiContainerTools.playerMovementUpdated(this.client);
            }

            event.setPost();
            Client.instance.getEventManager().call(event);
        }

        ci.cancel();
    }
}
