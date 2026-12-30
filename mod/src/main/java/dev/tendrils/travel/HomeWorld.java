package dev.tendrils.travel;

import dev.tendrils.Settings;
import dev.tendrils.Tendrils;
import dev.tendrils.homes.HomeStore;
import dev.tendrils.server.TendrilsServer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import com.mojang.authlib.GameProfile;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;

/**
 * A home decides for itself who comes in: its owner, the owner's guests, and operators. It
 * doesn't rely on the hub or the proxy having checked. If in doubt, it refuses.
 */
public final class HomeWorld {
    private static final int RECHECK_TICKS = 200;
    private static final int GRACE_TICKS = 100;

    private static final Set<UUID> admitted = new HashSet<>();
    private static final Map<UUID, Integer> leaving = new HashMap<>();

    private HomeWorld() {}

    public static boolean active() {
        TendrilsServer server = TendrilsServer.get();
        return server != null && !server.settings().isHub();
    }

    public static void register(IEventBus modBus, IEventBus bus) {
        modBus.addListener((RegisterConfigurationTasksEvent e) -> {
            if (active() && e.getListener() instanceof ServerConfigurationPacketListenerImpl l) e.register(new DoorCheck(l));
        });
        bus.addListener(EventPriority.HIGHEST, HomeWorld::joined);
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> leaving.remove(e.getEntity().getUUID()));
        bus.addListener(HomeWorld::tick);
    }

    // ---- the door ----

    /** Runs while the player is still on the loading screen, so a stranger never sees the world. */
    private record DoorCheck(ServerConfigurationPacketListenerImpl listener) implements ConfigurationTask {
        static final Type TYPE = new Type(ResourceLocation.fromNamespaceAndPath(Tendrils.MOD_ID, "door_check"));

        @Override
        public void start(Consumer<Packet<?>> sender) {
            GameProfile who = listener.getOwner();
            decide(who, refusal -> {
                if (!listener.getConnection().isConnected()) return;
                if (refusal.isPresent()) {
                    Tendrils.LOGGER.info("Refused {}: {}", who.getName(), refusal.get());
                    listener.disconnect(Component.literal(refusal.get()));
                } else {
                    admitted.add(who.getId());
                    listener.finishCurrentTask(TYPE);
                }
            });
        }

        @Override
        public Type type() {
            return TYPE;
        }
    }

    /** Gives nothing if the player may be here, otherwise the reason why not. */
    private static void decide(GameProfile who, Consumer<Optional<String>> then) {
        TendrilsServer server = TendrilsServer.get();
        String home = server.settings().server();
        UUID id = who.getId();
        record Answer(Optional<UUID> owner, boolean mayVisit) {}
        server.db(() -> {
            Optional<UUID> owner = server.homes().ownerOf(home);
            return new Answer(owner, owner.isPresent() && server.homes().mayVisit(owner.get(), id));
        }, (answer, error) -> {
            if (error == null) data().owner(answer.owner().orElse(null));
            boolean operator = server.minecraft().getPlayerList().isOp(who);
            boolean owner = id.equals(data().owner);
            if (owner || operator || error == null && answer.mayVisit()) {
                then.accept(Optional.empty());
            } else if (error != null) {
                Tendrils.LOGGER.warn("Can't check whether {} may enter: {}", who.getName(), error.toString());
                then.accept(Optional.of("This home can't check its guest list right now. Try again in a minute."));
            } else if (answer.owner().isEmpty()) {
                then.accept(Optional.of("This home doesn't belong to anyone yet."));
            } else {
                then.accept(Optional.of("You need an invitation to visit this home."));
            }
        });
    }

    private static void joined(PlayerEvent.PlayerLoggedInEvent e) {
        if (!active() || !(e.getEntity() instanceof ServerPlayer player)) return;
        if (!admitted.remove(player.getUUID())) {
            // Can't happen unless something changes how players join. Then keep them out.
            player.connection.disconnect(Component.literal("This home couldn't check whether you may enter."));
            return;
        }
        if (!isOwner(player)) toVisitorSpot(player);
    }

    public static boolean isOwner(ServerPlayer player) {
        return player.getUUID().equals(data().owner);
    }

    /** Guests whose invitation ends, or whose trust is taken back, go to the hub. */
    private static void tick(ServerTickEvent.Post e) {
        if (!active()) return;
        int now = e.getServer().getTickCount();
        for (ServerPlayer player : Set.copyOf(e.getServer().getPlayerList().getPlayers())) {
            Integer since = leaving.get(player.getUUID());
            if (since != null && now - since > GRACE_TICKS) {
                player.connection.disconnect(Component.literal("Your visit has ended."));
            } else if (since == null && now % RECHECK_TICKS == 0 && !isOwner(player)) {
                recheck(player);
            }
        }
    }

    /** Checks a guest again now, and sends them away if they may no longer be here. */
    static void recheck(ServerPlayer player) {
        TendrilsServer server = TendrilsServer.get();
        UUID owner = data().owner;
        UUID id = player.getUUID();
        if (id.equals(owner) || server.minecraft().getPlayerList().isOp(player.getGameProfile())) return;
        server.db(() -> owner != null && server.homes().mayVisit(owner, id), (may, error) -> {
            // While the database is away, guests who were let in may stay.
            if (error != null || may || player.hasDisconnected()) return;
            player.sendSystemMessage(Component.literal("Your visit has ended. Taking you back to the hub."));
            leaving.putIfAbsent(id, server.minecraft().getTickCount());
            ProxyLink.connect(player, Settings.HUB);
        });
    }

    // ---- the visitor spot ----

    static void setVisitorSpot(ServerPlayer owner) {
        data().spot(new Spot(owner.level().dimension(), owner.position(), owner.getYRot(), owner.getXRot()));
    }

    static void toVisitorSpot(ServerPlayer player) {
        Spot spot = data().spot;
        ServerLevel level = spot == null ? null : player.server.getLevel(spot.level);
        if (level != null) {
            player.teleportTo(level, spot.pos.x, spot.pos.y, spot.pos.z, spot.yaw, spot.pitch);
        } else {
            ServerLevel overworld = player.server.overworld();
            Vec3 pos = player.adjustSpawnLocation(overworld, overworld.getSharedSpawnPos()).getBottomCenter();
            player.teleportTo(overworld, pos.x, pos.y, pos.z, overworld.getSharedSpawnAngle(), 0);
        }
        player.resetFallDistance();
    }

    private record Spot(ResourceKey<net.minecraft.world.level.Level> level, Vec3 pos, float yaw, float pitch) {}

    private static Data data() {
        return TendrilsServer.get().minecraft().overworld().getDataStorage().computeIfAbsent(Data.FACTORY, "tendrils_home");
    }

    /** Also remembers the owner, who can then come home even when the database is away. */
    private static final class Data extends SavedData {
        static final Factory<Data> FACTORY = new Factory<>(Data::new, (tag, r) -> new Data(tag));
        UUID owner;
        Spot spot;

        Data() {}

        Data(CompoundTag tag) {
            if (tag.hasUUID("owner")) owner = tag.getUUID("owner");
            if (tag.contains("spotLevel")) {
                spot = new Spot(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString("spotLevel"))),
                        new Vec3(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z")), tag.getFloat("yaw"), tag.getFloat("pitch"));
            }
        }

        void owner(UUID now) {
            if (java.util.Objects.equals(owner, now)) return;
            owner = now;
            setDirty();
        }

        void spot(Spot now) {
            spot = now;
            setDirty();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            if (owner != null) tag.putUUID("owner", owner);
            if (spot != null) {
                tag.putString("spotLevel", spot.level.location().toString());
                tag.putDouble("x", spot.pos.x);
                tag.putDouble("y", spot.pos.y);
                tag.putDouble("z", spot.pos.z);
                tag.putFloat("yaw", spot.yaw);
                tag.putFloat("pitch", spot.pitch);
            }
            return tag;
        }
    }
}
