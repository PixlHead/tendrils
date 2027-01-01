package dev.tendrils.mixin;

import dev.tendrils.sync.Limbo;
import dev.tendrils.travel.HomeWorld;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGameMixin implements Limbo {
    @Shadow
    public ServerPlayer player;
    /** The network threads read it too. */
    @Unique
    private volatile boolean tendrils$left;

    @Shadow
    private void removePlayerFromWorld() {}

    /** Stops raiders from claiming land in someone else's home. FTB Chunks sends claims like this. */
    @Inject(method = "handleCustomPayload", at = @At("HEAD"), cancellable = true)
    private void tendrils$noClaims(ServerboundCustomPayloadPacket packet, CallbackInfo ci) {
        if (HomeWorld.ignores(player, packet.payload().type().id())) ci.cancel();
    }

    @Override
    public void tendrils$leaveWorld() {
        removePlayerFromWorld();
        tendrils$left = true;
    }

    /** They've left already. Minecraft does this again when the connection closes. */
    @Inject(method = "removePlayerFromWorld", at = @At("HEAD"), cancellable = true)
    private void tendrils$leaveOnce(CallbackInfo ci) {
        if (tendrils$left) ci.cancel();
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void tendrils$noTicks(CallbackInfo ci) {
        if (tendrils$left) ci.cancel();
    }

    @Inject(method = "shouldHandleMessage", at = @At("HEAD"), cancellable = true)
    private void tendrils$noMessages(Packet<?> packet, CallbackInfoReturnable<Boolean> cir) {
        if (tendrils$left) cir.setReturnValue(false);
    }
}
