package dev.tendrils.mixin;

import dev.tendrils.travel.HomeWorld;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stops raiders from claiming land in someone else's home. FTB Chunks sends claims like this. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGameMixin {
    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleCustomPayload", at = @At("HEAD"), cancellable = true)
    private void tendrils$noClaims(ServerboundCustomPayloadPacket packet, CallbackInfo ci) {
        if (HomeWorld.ignores(player, packet.payload().type().id())) ci.cancel();
    }
}
