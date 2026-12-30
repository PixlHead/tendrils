package dev.tendrils.version;

import dev.tendrils.Tendrils;
import dev.tendrils.server.TendrilsServer;
import java.util.Map;
import java.util.Set;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryComponent;

/**
 * Refuses players whose ATM10 or Tendrils version differs from the server's.
 *
 * NeoForge starts every join by asking the client for its channels and their versions, and
 * refuses with a vague message if any mod differs. To get in first, the client announces its
 * versions as the version of a channel that carries nothing, and a mixin checks it
 * before NeoForge compares the rest. Keep the channel's name and format forever:
 * that's what lets old clients get a clear message.
 */
public final class VersionGate {
    private static final ResourceLocation CHANNEL = ResourceLocation.fromNamespaceAndPath(Tendrils.MOD_ID, "client_versions");

    private record Announcement() implements CustomPacketPayload {
        static final Type<Announcement> TYPE = new Type<>(CHANNEL);

        @Override
        public Type<Announcement> type() {
            return TYPE;
        }
    }

    private VersionGate() {}

    public static void announce(RegisterPayloadHandlersEvent event) {
        if (!FMLEnvironment.dist.isClient()) return;
        Versions mine = new Versions(Versions.readPack(FMLPaths.CONFIGDIR.get()), Tendrils.version());
        event.registrar(mine.encode()).optional().configurationToClient(Announcement.TYPE,
                StreamCodec.unit(new Announcement()), (payload, context) -> { });
    }

    /** @return true if the player was refused */
    public static boolean refuse(ServerConfigurationPacketListener listener,
                                 Map<ConnectionProtocol, Set<ModdedNetworkQueryComponent>> channels) {
        TendrilsServer server = TendrilsServer.get();
        if (server == null) return false;
        Versions player = null;
        for (ModdedNetworkQueryComponent c : channels.getOrDefault(ConnectionProtocol.CONFIGURATION, Set.of())) {
            if (c.id().equals(CHANNEL)) player = Versions.decode(c.version());
        }
        String reason = server.versions().refuse(player).orElse(null);
        if (reason == null) return false;
        Tendrils.LOGGER.info("Refused a player with {}, this server has {}", player, server.versions());
        listener.disconnect(Component.literal(reason));
        return true;
    }
}
