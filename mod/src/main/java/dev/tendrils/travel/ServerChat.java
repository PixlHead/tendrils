package dev.tendrils.travel;

import dev.tendrils.Tendrils;
import dev.tendrils.server.TendrilsServer;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * One chat for all worlds. Whatever a player says here is also shown in the others, exactly like here: after
 * other mods have changed or stopped it, and with the items they link. {@link dev.tendrils.mixin.PlayerListMixin}
 * tells us. Main thread only.
 */
public final class ServerChat {
    private static final String CHANNEL = "tendrils:chat";
    /** An item that someone links can be huge. Longer messages go without what pops up. */
    private static final int LONGEST = 16_000;

    private ServerChat() {}

    public static void said(ServerPlayer player, PlayerChatMessage message, ChatType.Bound type) {
        TendrilsServer server = TendrilsServer.get();
        ResourceKey<ChatType> key = type.chatType().unwrapKey().orElse(ChatType.CHAT);
        ProxyLink.toOtherServers(player, CHANNEL, server.settings().server(), key.location().toString(),
                write(type.name(), player.registryAccess()),
                type.targetName().map(name -> write(name, player.registryAccess())).orElse(""),
                write(message.decoratedContent(), player.registryAccess()));
    }

    private static String write(Component text, HolderLookup.Provider registries) {
        String json = Component.Serializer.toJson(text, registries);
        return json.length() <= LONGEST ? json : Component.Serializer.toJson(Component.literal(text.getString(LONGEST / 8)), registries);
    }

    static void receive(byte[] data) {
        TendrilsServer server = TendrilsServer.get();
        if (server == null) return;
        MinecraftServer minecraft = server.minecraft();
        HolderLookup.Provider registries = minecraft.registryAccess();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (!in.readUTF().equals(CHANNEL)) return;
            String from = in.readUTF();
            ResourceKey<ChatType> key = ResourceKey.create(Registries.CHAT_TYPE, ResourceLocation.parse(in.readUTF()));
            Component name = Component.Serializer.fromJson(in.readUTF(), registries);
            String target = in.readUTF();
            Component text = Component.Serializer.fromJson(in.readUTF(), registries);
            var types = registries.lookupOrThrow(Registries.CHAT_TYPE);
            ChatType.Bound type = new ChatType.Bound(types.get(key).orElseGet(() -> types.getOrThrow(ChatType.CHAT)), name,
                    target.isEmpty() ? Optional.empty() : Optional.ofNullable(Component.Serializer.fromJson(target, registries)));
            minecraft.logChatMessage(text, type, from);
            OutgoingChatMessage message = new OutgoingChatMessage.Disguised(text);
            for (ServerPlayer player : minecraft.getPlayerList().getPlayers()) player.sendChatMessage(message, false, type);
        } catch (IOException | RuntimeException e) {
            Tendrils.LOGGER.warn("Can't show what someone said in another world: {}", e.toString());
        }
    }
}
