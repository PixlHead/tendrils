package dev.tendrils.ci.mixin;

import dev.tendrils.ci.ClientDriver;
import io.netty.channel.Channel;
import net.minecraft.network.Connection;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stretches a moment that's normally too short to test: the client can't send, but the server may already answer. */
@Mixin(Connection.class)
abstract class SlowSwitchMixin {
    @Shadow private Channel channel;

    @Shadow public abstract PacketFlow getSending();

    @Inject(method = "setupOutboundProtocol", at = @At("HEAD"))
    private void tendrils_ci$wait(ProtocolInfo<?> protocol, CallbackInfo ci) throws InterruptedException {
        if (ClientDriver.slowSwitch && getSending() == PacketFlow.SERVERBOUND && channel != null
                && !channel.eventLoop().inEventLoop()) Thread.sleep(200);
    }
}
