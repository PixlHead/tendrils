package dev.tendrils.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Fixes a rare disconnect while switching servers.
 *
 * When a connection changes its protocol, the client starts to receive, tells the server that it's
 * ready, and only then sets up sending. NeoForge answers some packets at once, on the network
 * thread. If the server is faster than that last step, the answer can't be sent and the connection
 * breaks. So receiving starts last. What the server sends before that waits in the socket.
 */
@Mixin({ClientHandshakePacketListenerImpl.class, ClientConfigurationPacketListenerImpl.class, ClientPacketListener.class})
abstract class ClientProtocolMixin {
    @WrapOperation(method = {"handleGameProfile", "handleConfigurationFinished", "handleConfigurationStart"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/Connection;setupInboundProtocol(Lnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/PacketListener;)V"))
    private void tendrils$receiveLater(Connection connection, ProtocolInfo<?> protocol, PacketListener listener,
            Operation<Void> receive, @Share("receive") LocalRef<Runnable> later) {
        later.set(() -> receive.call(connection, protocol, listener));
    }

    @WrapOperation(method = {"handleGameProfile", "handleConfigurationFinished", "handleConfigurationStart"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/Connection;setupOutboundProtocol(Lnet/minecraft/network/ProtocolInfo;)V"))
    private void tendrils$sendFirst(Connection connection, ProtocolInfo<?> protocol, Operation<Void> send,
            @Share("receive") LocalRef<Runnable> later) {
        send.call(connection, protocol);
        later.get().run();
    }
}
