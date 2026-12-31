package injection;

import cn.omix.module.impl.move.Fly;
import cn.omix.module.impl.move.NoSlowDown;
import cn.omix.module.impl.move.Speed;
import cn.omix.util.IMinecraft;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Intercept on the client thread before application, without throwing a network-thread exception. */
@Mixin(targets = "net.minecraft.network.PacketApplyBatcher$Entry")
public abstract class MixinPacketApplyBatcherEntry<T extends PacketListener> implements IMinecraft {
    @Shadow @Final private T listener;
    @Shadow @Final private Packet<T> packet;

    @Inject(method = "apply", at = @At("HEAD"), cancellable = true)
    private void omix$bufferMovementPackets(CallbackInfo ci) {
        if (!mc.isOnThread() || listener != mc.getNetworkHandler()) return;
        if (!listener.accepts(packet)) return;
        var grim = NoSlowDown.activeGrim();
        if (grim != null && grim.receive(packet, listener)) {
            ci.cancel();
            return;
        }
        if (instance != null && instance.getModuleManager() != null) {
            NoSlowDown noSlow = instance.getModuleManager().getModule(NoSlowDown.class);
            if (noSlow != null && noSlow.isNativeBehaviorActive() && noSlow.receiveLegit(packet, listener)) {
                ci.cancel();
                return;
            }
            if (instance.getRewoundTracker().receive(packet)) {
                ci.cancel();
                return;
            }
            Fly flight = instance.getModuleManager().getModule(Fly.class);
            if (flight != null && flight.receiveFlightPacket(packet)) {
                ci.cancel();
                return;
            }
            Speed speed = instance.getModuleManager().getModule(Speed.class);
            if (speed != null && speed.receiveGrimResyncPacket(packet)) ci.cancel();
        }
    }
}
