package dev.tendrils.travel;

import com.mojang.authlib.GameProfile;
import dev.tendrils.Config;
import dev.tendrils.Settings;
import dev.tendrils.Tendrils;
import dev.tendrils.rift.WayBack;
import dev.tendrils.server.TendrilsServer;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * A home decides for itself who comes in: its owner, operators, and whoever has just stepped into
 * the owner's portal in the hub. It doesn't rely on the proxy having checked. If in doubt, it refuses.
 */
public final class HomeWorld {
    /** A friend carried a charm. A raider didn't. */
    private enum Role { OWNER, OPERATOR, FRIEND, RAIDER }

    private static final int RECHECK_TICKS = 200;
    private static final int GRACE_TICKS = 100;
    private static final String ARRIVED = "tendrils_arrived";
    /** Raiders can talk. Other commands could take them or their loot away, or claim land. */
    private static final Set<String> RAIDER_COMMANDS = Set.of("msg", "tell", "w", "r", "reply", "me", "teammsg", "tm");

    private static final Map<UUID, Role> admitted = new HashMap<>();
    /** Everyone who is here. The network threads read it too. */
    private static final Map<UUID, Role> present = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> leaving = new HashMap<>();

    private HomeWorld() {}

    public static boolean active() {
        TendrilsServer server = TendrilsServer.get();
        return server != null && !server.settings().isHub();
    }

    public static void register(IEventBus bus) {
        bus.addListener(EventPriority.HIGHEST, HomeWorld::joined);
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            present.remove(e.getEntity().getUUID());
            leaving.remove(e.getEntity().getUUID());
        });
        bus.addListener(HomeWorld::respawned);
        bus.addListener(HomeWorld::tick);
        bus.addListener(EventPriority.HIGHEST, HomeWorld::command);
    }

    // ---- the door ----

    /**
     * One player at the door, asked by {@link dev.tendrils.mixin.ServerLoginMixin}.
     *
     * This has to happen during login. Once a home has sent its registries, it's too late to
     * refuse: the proxy would send the player back to the hub, their game would get the
     * registries twice, and it would drop out with "Network Protocol Error".
     */
    public static final class DoorCheck {
        public enum Answer { WAIT, OPEN, SHUT }

        private Answer answer = Answer.WAIT;
        private String refusal;

        public DoorCheck(GameProfile who) {
            decide(who, (role, refusal) -> {
                if (role == null) {
                    Tendrils.LOGGER.info("Refused {}: {}", who.getName(), refusal);
                    this.refusal = refusal;
                    answer = Answer.SHUT;
                } else {
                    admitted.put(who.getId(), role);
                    answer = Answer.OPEN;
                }
            });
        }

        public Answer look() {
            return answer;
        }

        public String refusal() {
            return refusal;
        }
    }

    /** Gives the player's role if they may be here, otherwise null and the reason why not. */
    private static void decide(GameProfile who, BiConsumer<Role, String> then) {
        TendrilsServer server = TendrilsServer.get();
        String home = server.settings().server();
        UUID id = who.getId();
        record Answer(Optional<UUID> owner, Optional<Boolean> pass) {}
        server.db(() -> {
            Optional<UUID> owner = server.homes().ownerOf(home);
            return new Answer(owner, owner.isPresent() ? server.homes().pass(id, owner.get()) : Optional.empty());
        }, (answer, error) -> {
            if (error != null) {
                Tendrils.LOGGER.warn("Can't check whether {} may enter: {}", who.getName(), error.toString());
                then.accept(null, "This world can't check who may enter right now. Try again in a minute.");
                return;
            }
            data().owner(answer.owner().orElse(null));
            if (id.equals(data().owner)) {
                then.accept(Role.OWNER, null);
            } else if (server.minecraft().getPlayerList().isOp(who)) {
                then.accept(Role.OPERATOR, null);
            } else if (answer.pass().isPresent()) {
                then.accept(answer.pass().get() ? Role.FRIEND : Role.RAIDER, null);
            } else if (answer.owner().isEmpty()) {
                then.accept(null, "This home doesn't belong to anyone yet.");
            } else {
                then.accept(null, "The only way into this world is its portal.");
            }
        });
    }

    private static void joined(PlayerEvent.PlayerLoggedInEvent e) {
        if (!active() || !(e.getEntity() instanceof ServerPlayer player)) return;
        Role role = admitted.remove(player.getUUID());
        if (role == null) {
            // Can't happen unless something changes how players join. Then keep them out.
            player.connection.disconnect(Component.literal("This home couldn't check whether you may enter."));
            return;
        }
        present.put(player.getUUID(), role);
        // Owners come back to where they were. Everyone else has to start at the portal.
        CompoundTag kept = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if (role == Role.FRIEND || role == Role.RAIDER || !kept.getBoolean(ARRIVED)) WayBack.bring(player);
        kept.putBoolean(ARRIVED, true);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, kept);
        if (role == Role.RAIDER) raid(player);
    }

    /** The owner, as far as this world knows. Null if there's none, or nobody has joined yet. */
    public static UUID owner() {
        return data().owner;
    }

    public static boolean isOwner(ServerPlayer player) {
        return player.getUUID().equals(data().owner);
    }

    // ---- raiders ----

    private static boolean isRaider(Player player) {
        return active() && present.get(player.getUUID()) == Role.RAIDER;
    }

    private static void raid(ServerPlayer raider) {
        TendrilsServer server = TendrilsServer.get();
        UUID owner = data().owner;
        String name = raider.getGameProfile().getName();
        Tendrils.LOGGER.info("{} came in as a raider", name);
        raider.sendSystemMessage(Component.literal("This isn't your world. The portal is the only way out."));
        server.db(() -> server.homes().nameOf(owner), (ownerName, error) -> {
            if (error == null && ownerName.isPresent() && !raider.hasDisconnected()) {
                ProxyLink.tell(raider, ownerName.get(), name + " has come through your portal without a charm. Your world is being raided!");
            }
        });
    }

    /** Whoever dies in a raid is out of it. */
    private static void respawned(PlayerEvent.PlayerRespawnEvent e) {
        if (e.getEntity() instanceof ServerPlayer player && !e.isEndConquered() && isRaider(player)) {
            sendAway(player, "You died, and the rift throws you out.");
        }
    }

    private static void command(CommandEvent e) {
        var parse = e.getParseResults();
        ServerPlayer player = parse.getContext().getSource().getPlayer();
        if (player == null || !isRaider(player)) return;
        String text = parse.getReader().getString();
        String name = (text.startsWith("/") ? text.substring(1) : text).split(" ", 2)[0];
        if (RAIDER_COMMANDS.contains(name.startsWith("minecraft:") ? name.substring(10) : name)) return;
        e.setCanceled(true);
        player.sendSystemMessage(Component.literal("Commands don't work in someone else's world."));
    }

    /** For {@link dev.tendrils.mixin.ServerGameMixin}, which asks on a network thread. */
    public static boolean ignores(ServerPlayer player, ResourceLocation message) {
        return message.getNamespace().equals("ftbchunks") && isRaider(player);
    }

    /** A raid ends when its owner has been away for a while. Not at once, or leaving would be a way to stop it. */
    private static void tick(ServerTickEvent.Post e) {
        if (!active()) return;
        int now = e.getServer().getTickCount();
        for (ServerPlayer player : Set.copyOf(e.getServer().getPlayerList().getPlayers())) {
            Integer since = leaving.get(player.getUUID());
            if (since != null && now - since > GRACE_TICKS) {
                player.connection.disconnect(Component.literal("Your visit has ended."));
            } else if (since == null && now % RECHECK_TICKS == 0 && isRaider(player)) {
                recheck(player);
            }
        }
    }

    private static void recheck(ServerPlayer raider) {
        TendrilsServer server = TendrilsServer.get();
        UUID owner = data().owner;
        int seconds = Config.RAID_MINUTES.get() * 60;
        server.db(() -> owner != null && server.homes().seenWithin(owner, seconds), (may, error) -> {
            // While the database is away, they may stay.
            if (error == null && !may && !raider.hasDisconnected()) sendAway(raider, "The owner is gone, and the rift throws you out.");
        });
    }

    private static void sendAway(ServerPlayer player, String why) {
        player.sendSystemMessage(Component.literal(why));
        leaving.putIfAbsent(player.getUUID(), player.server.getTickCount());
        TendrilsServer.get().sync().send(player, Settings.HUB, true);
    }

    // ---- what the world remembers ----

    private static Data data() {
        return TendrilsServer.get().minecraft().overworld().getDataStorage().computeIfAbsent(Data.FACTORY, "tendrils_home");
    }

    /** Remembers the owner, for everything that can't wait for the database. */
    private static final class Data extends SavedData {
        static final Factory<Data> FACTORY = new Factory<>(Data::new, (tag, r) -> new Data(tag));
        UUID owner;

        Data() {}

        Data(CompoundTag tag) {
            if (tag.hasUUID("owner")) owner = tag.getUUID("owner");
        }

        void owner(UUID now) {
            if (Objects.equals(owner, now)) return;
            owner = now;
            setDirty();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            if (owner != null) tag.putUUID("owner", owner);
            return tag;
        }
    }
}
