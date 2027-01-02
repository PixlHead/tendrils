package dev.tendrils.travel;

import com.mojang.authlib.GameProfile;
import dev.tendrils.Config;
import dev.tendrils.Settings;
import dev.tendrils.Tendrils;
import dev.tendrils.homes.HomeStore;
import dev.tendrils.rift.WayBack;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.sync.PlayerSync;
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
 * A home decides for itself who comes in: its owner, operators, whoever has just stepped into the
 * owner's portal in the hub, and visitors who logged out here and may still be here. It doesn't rely
 * on the proxy having checked. If in doubt, it refuses.
 */
public final class HomeWorld {
    /** A friend carried a charm. A raider didn't. */
    private enum Role { OWNER, OPERATOR, FRIEND, RAIDER }

    /** @param back they logged out here, and continue where they were */
    private record Entry(Role role, boolean back) {}

    private static final String NO_ANSWER = "This world can't check who may enter right now. Try again in a minute.";
    private static final int RECHECK_TICKS = 200;
    private static final int GRACE_TICKS = 100;
    private static final String ARRIVED = "tendrils_arrived";
    /** Raiders can talk. Other commands could take them or their loot away, or claim land. */
    private static final Set<String> RAIDER_COMMANDS = Set.of("msg", "tell", "w", "r", "reply", "me", "teammsg", "tm");

    private static final Map<UUID, Entry> admitted = new HashMap<>();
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

        private int ticks;
        private Answer answer = Answer.WAIT;
        private String refusal;

        public DoorCheck(GameProfile who) {
            decide(who, (entry, refusal) -> {
                if (answer != Answer.WAIT) return;      // too late
                if (entry == null) {
                    Tendrils.LOGGER.info("Refused {}: {}", who.getName(), refusal);
                    this.refusal = refusal;
                    answer = Answer.SHUT;
                } else {
                    admitted.put(who.getId(), entry);
                    answer = Answer.OPEN;
                }
            });
        }

        public Answer look() {
            if (answer == Answer.WAIT && ++ticks > PlayerSync.LOGIN_TICKS) {
                refusal = NO_ANSWER;
                answer = Answer.SHUT;
            }
            return answer;
        }

        /** How long it took. Their items have to come in what's left. */
        public int ticks() {
            return ticks;
        }

        public String refusal() {
            return refusal;
        }
    }

    /** Says how the player enters if they may be here, otherwise null and the reason why not. */
    private static void decide(GameProfile who, BiConsumer<Entry, String> then) {
        TendrilsServer server = TendrilsServer.get();
        String home = server.settings().server();
        UUID id = who.getId();
        int seconds = Config.RAID_MINUTES.get() * 60;
        record Answer(Optional<UUID> owner, Optional<HomeStore.Visit> visit, boolean raid, Optional<Boolean> pass) {}
        server.db(() -> {
            HomeStore homes = server.homes();
            Optional<UUID> owner = homes.ownerOf(home);
            if (owner.isEmpty()) return new Answer(owner, Optional.empty(), false, Optional.empty());
            // A new pass ends the visit before it. So whoever has both has just come in with that pass, and logged out.
            Optional<HomeStore.Visit> visit = homes.visit(id, home).filter(v -> v.owner().equals(owner.get()));
            boolean raid = visit.isPresent() && !visit.get().friend() && !visit.get().ended() && homes.raidsOn() && homes.seenWithin(owner.get(), seconds);
            return new Answer(owner, visit, raid, homes.pass(id, owner.get()));
        }, (answer, error) -> {
            if (error != null) {
                Tendrils.LOGGER.warn("Can't check whether {} may enter: {}", who.getName(), error.toString());
                then.accept(null, NO_ANSWER);
                return;
            }
            data().owner(answer.owner().orElse(null));
            if (id.equals(data().owner)) {
                then.accept(new Entry(Role.OWNER, true), null);
            } else if (server.minecraft().getPlayerList().isOp(who)) {
                then.accept(new Entry(Role.OPERATOR, true), null);
            } else if (answer.visit().isPresent() && answer.visit().get().friend()) {
                if (answer.visit().get().charmWorks()) then.accept(new Entry(Role.FRIEND, true), null);
                else then.accept(null, "The Rift Charm you came with doesn't work any more.");
            } else if (answer.visit().isPresent()) {
                // Like the raiders who stayed: see recheck.
                if (answer.raid()) then.accept(new Entry(Role.RAIDER, true), null);
                else then.accept(null, "That raid is over. You still have everything you carried.");
            } else if (answer.pass().isPresent()) {
                then.accept(new Entry(answer.pass().get() ? Role.FRIEND : Role.RAIDER, false), null);
            } else if (answer.owner().isEmpty()) {
                then.accept(null, "This home doesn't belong to anyone yet.");
            } else {
                then.accept(null, "The only way into that world is its portal.");
            }
        });
    }

    private static void joined(PlayerEvent.PlayerLoggedInEvent e) {
        if (!active() || !(e.getEntity() instanceof ServerPlayer player)) return;
        Entry entry = admitted.remove(player.getUUID());
        if (entry == null) {
            // Can't happen unless something changes how players join. Then keep them out.
            player.connection.disconnect(Component.literal("This home couldn't check whether you may enter."));
            return;
        }
        Role role = entry.role();
        present.put(player.getUUID(), role);
        // Whoever comes back is where they were. Whoever steps in starts at the portal.
        CompoundTag kept = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if (!entry.back() || !kept.getBoolean(ARRIVED)) WayBack.bring(player);
        kept.putBoolean(ARRIVED, true);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, kept);
        if (entry.back()) {
            if (role == Role.RAIDER) Tendrils.LOGGER.info("{} is back in the raid", player.getGameProfile().getName());
            return;
        }
        remember(player.getUUID(), role == Role.FRIEND);
        if (role == Role.RAIDER) raid(player);
    }

    /** For when they log out here. Stepping into the hub, or into any portal there, ends it. */
    private static void remember(UUID guest, boolean friend) {
        TendrilsServer server = TendrilsServer.get();
        UUID owner = data().owner;
        server.db(() -> { server.homes().visiting(guest, server.settings().server(), owner, friend); return null; }, (x, error) -> {
            if (error != null) Tendrils.LOGGER.warn("Can't record a visit, so {} would come back in the hub: {}", guest, error.toString());
        });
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
        if (now % RECHECK_TICKS == 0) endRaids();
        for (ServerPlayer player : Set.copyOf(e.getServer().getPlayerList().getPlayers())) {
            Integer since = leaving.get(player.getUUID());
            if (since != null && now - since > GRACE_TICKS) {
                player.connection.disconnect(Component.literal("Your visit has ended."));
            } else if (since == null && now % RECHECK_TICKS == 0 && isRaider(player)) {
                recheck(player);
            }
        }
    }

    /** For raiders who have logged out. If the database is away, the next one is soon. */
    private static void endRaids() {
        TendrilsServer server = TendrilsServer.get();
        int seconds = Config.RAID_MINUTES.get() * 60;
        server.db(() -> { server.homes().endRaids(server.settings().server(), seconds); return null; }, (x, error) -> { });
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
        TendrilsServer server = TendrilsServer.get();
        UUID id = player.getUUID();
        server.db(() -> { server.homes().visitOver(id); return null; }, (x, error) -> { });      // or logging out now would undo it
        player.sendSystemMessage(Component.literal(why));
        leaving.putIfAbsent(player.getUUID(), player.server.getTickCount());
        server.sync().send(player, Settings.HUB, true);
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
