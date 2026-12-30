package dev.tendrils.travel;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * Asks the proxy to do something, by sending it a message over a player's connection. The proxy
 * keeps it, so the player's game never sees it. A player can't fake one: the proxy only
 * listens to servers here.
 */
public final class ProxyLink {
    private record Message(byte[] data) implements CustomPacketPayload {
        static final Type<Message> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("bungeecord", "main"));
        // The rest of the packet, without a length in front.
        static final StreamCodec<FriendlyByteBuf, Message> CODEC = StreamCodec.of(
                (buf, m) -> buf.writeBytes(m.data), buf -> {
                    byte[] data = new byte[buf.readableBytes()];
                    buf.readBytes(data);
                    return new Message(data);
                });

        @Override
        public Type<Message> type() {
            return TYPE;
        }
    }

    private ProxyLink() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(Message.TYPE, Message.CODEC, (message, context) -> { });
    }

    /** Moves the player to another server. If that server refuses, they stay here and see why. */
    public static void connect(ServerPlayer player, String server) {
        send(player, "Connect", server);
    }

    /** Shows a line of text to any player on the network, wherever they are. */
    public static void tell(ServerPlayer via, String playerName, String text) {
        send(via, "Message", playerName, text);
    }

    private static void send(ServerPlayer via, String... words) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            for (String word : words) out.writeUTF(word);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        PacketDistributor.sendToPlayer(via, new Message(bytes.toByteArray()));
    }
}
