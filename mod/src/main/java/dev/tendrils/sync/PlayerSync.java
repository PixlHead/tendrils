package dev.tendrils.sync;

import com.mojang.authlib.GameProfile;
import dev.tendrils.Config;
import dev.tendrils.Settings;
import dev.tendrils.Tendrils;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.travel.ProxyLink;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * Moves what a player carries between servers without losing or duplicating it. Main thread only.
 *
 * Whoever leaves, through a portal or by logging out, has changed this world too: what they took out
 * of a chest must be gone from it for good before another server hands it out. So when someone leaves:
 * 1. They're taken out of the world, which writes their file. Nothing can change what they carry any more.
 * 2. The world is saved, and we wait until it's on disk.
 * 3. Their things go from that file to the database, which lets another server have them in the same step.
 * 4. Only then does the proxy move them. The next server asks the database during login, and waits for step 3.
 *
 * After a crash, the world is what it was at its last save, and so is the player's file. If that file is from
 * the stay that the crash ended, it goes to the database. If not, they hadn't been saved here since they came,
 * and what they came with still counts. Until this server has started again, nobody else gets their things.
 */
public final class PlayerSync {
    private static final int RETRY_TICKS = 100;
    private static final int TRIP_TICKS = 400;            // how long the next server may take to let someone in
    public static final int LOGIN_TICKS = 400;          // the server gives up after 600, and the player's game after 30 s without news
    private static final int ALIVE_TICKS = 100;
    private static final int ALIVE_SECONDS = 20;
    private static final int CONFIRM_TICKS = 1200;

    private enum State {
        ARRIVING, HERE,
        /** Their file is written, and waits for the next time the world is saved. */
        LEFT,
        /** The database is being told. */
        HANDING_ON
    }

    /** One player's time on this server, from taking their things out of the database to handing them on. */
    private static final class Stay {
        final UUID player, id;
        final String name;
        State state = State.ARRIVING;
        Connection connection;
        CompoundTag packed;               // what they bring along. Null if that's what is here already
        boolean unchanged = true;         // they haven't been in the world yet
        boolean crashed;                  // this server did, while they were here
        int nextTry;
        ServerPlayer traveller;           // whose connection is still here, for the proxy
        String to;

        Stay(UUID player, UUID id, String name) {
            this.player = player;
            this.id = id;
            this.name = name;
        }
    }

    private final TendrilsServer server;
    private final MinecraftServer minecraft;
    private final SyncStore store;
    private final Map<UUID, Stay> stays = new HashMap<>();
    private final Map<ServerPlayer, String> departing = new LinkedHashMap<>();
    private final Map<ServerPlayer, Integer> travelling = new HashMap<>();      // when they were sent
    private final Map<UUID, Integer> warned = new HashMap<>();
    private final Map<UUID, ListTag> returning = new HashMap<>();               // what stayed behind last time
    private final Deque<Runnable> retries = new ArrayDeque<>();
    private Map<String, Contents> contents;
    private boolean recovered, recovering, stopping;
    private int nextRecovery;

    public PlayerSync(TendrilsServer server, SyncStore store) {
        this.server = server;
        this.minecraft = server.minecraft();
        this.store = store;
    }

    /** Register before anything else that looks at joining players. */
    public static void register(IEventBus bus) {
        bus.addListener(EventPriority.HIGHEST, (PlayerEvent.PlayerLoggedInEvent e) -> {
            if (TendrilsServer.get() != null && e.getEntity() instanceof ServerPlayer p) TendrilsServer.get().sync().joined(p);
        });
        bus.addListener(EventPriority.LOWEST, (PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (TendrilsServer.get() != null && e.getEntity() instanceof ServerPlayer p) TendrilsServer.get().sync().left(p);
        });
        bus.addListener(EventPriority.LOWEST, (ServerStoppingEvent e) -> {
            if (TendrilsServer.get() != null) TendrilsServer.get().sync().stopping();
        });
    }

    // ---- leaving ----

    /** Takes a player to another server. Without force, items that can't come along stop them once. */
    public void send(ServerPlayer player, String to, boolean force) {
        server.db(() -> store.isAlive(to, ALIVE_SECONDS), (alive, error) -> {
            if (player.hasDisconnected() || departing.containsKey(player)) return;
            if (error != null) {
                say(player, "You can't travel right now: the database can't be reached. Try again in a minute.");
            } else if (!alive) {
                say(player, (to.equals(Settings.HUB) ? "The shared world" : "That world") + " isn't running right now. Try again in a few minutes.");
            } else if (force || mayLeave(player)) {
                departing.put(player, to);
            }
        });
    }

    private boolean mayLeave(ServerPlayer player) {
        List<CompoundTag> staying = Luggage.takeOut(player.saveWithoutId(new CompoundTag()), this::staysBehind);
        if (staying.isEmpty()) return true;
        int now = minecraft.getTickCount();
        Integer last = warned.put(player.getUUID(), now);
        if (last != null && now - last < CONFIRM_TICKS) return true;
        say(player, "This can't leave this world: " + names(staying) + ". Put it away first, or go through again: "
                + "then it waits for you here.");
        return false;
    }

    private String names(List<CompoundTag> items) {
        return String.join(", ", items.stream().map(i -> ItemStack.parseOptional(minecraft.registryAccess(), i).getHoverName().getString()).distinct().toList());
    }

    /** Runs for everyone who leaves, before Minecraft writes their file. */
    private void left(ServerPlayer player) {
        player.stopRiding();        // or what they ride would go into their file, and leave this world
        Stay stay = stays.get(player.getUUID());
        if (stay == null || stay.state != State.HERE) return;
        CompoundTag kept = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        kept.putBoolean(Luggage.LEFT, true);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, kept);
        stay.state = State.LEFT;
        stay.nextTry = 0;
        stay.connection = null;
    }

    /** Call at the end of each tick, when nothing else is going on. */
    public void tick() {
        int now = minecraft.getTickCount();
        runRetries();
        if (now % ALIVE_TICKS == 0) beat();
        if (!recovered && !recovering && now >= nextRecovery) recover();
        for (Stay s : List.copyOf(stays.values())) {
            if (s.state == State.ARRIVING && s.connection != null && !s.connection.isConnected()) gaveUp(s);
        }
        travelling.entrySet().removeIf(e -> {
            if (!e.getKey().connection.getConnection().isConnected()) return true;
            if (now - e.getValue() < TRIP_TICKS) return false;
            e.getKey().connection.disconnect(Component.literal("The other world didn't let you in. Your items are safe. Join again."));
            return true;
        });

        boolean waiting = stays.values().stream().anyMatch(s -> s.state == State.LEFT && now >= s.nextTry);
        if (departing.isEmpty() && !waiting) return;
        if (minecraft.overworld().noSave()) {      // a backup is being made, and the world mustn't change on disk
            departing.keySet().forEach(p -> say(p, "This world is being backed up. Try again in a few minutes."));
            departing.clear();
            return;
        }
        Map<ServerPlayer, String> leaving = new LinkedHashMap<>(departing);
        departing.clear();
        leaving.forEach((player, to) -> {
            Stay stay = stays.get(player.getUUID());
            if (player.hasDisconnected() || !player.isAlive() || stay == null || stay.state != State.HERE) return;
            putAway(player);
            stay.traveller = player;
            stay.to = to;
            ((Limbo) player.connection).tendrils$leaveWorld();
            travelling.put(player, now);
        });
        long start = System.nanoTime();
        minecraft.saveEverything(true, true, false);
        long ms = (System.nanoTime() - start) / 1_000_000;
        List<String> gone = new ArrayList<>();
        for (Stay s : List.copyOf(stays.values())) {
            if (s.state != State.LEFT || now < s.nextTry) continue;
            gone.add(s.name);
            handOn(s);
        }
        Tendrils.LOGGER.info("Saved this world in {} ms, because someone left: {}", ms, String.join(", ", gone));
    }

    /** While they're connected, what's on the cursor goes back into their inventory. Later, it would be dropped. */
    private static void putAway(ServerPlayer player) {
        if (player.containerMenu != player.inventoryMenu) player.doCloseContainer();
        player.inventoryMenu.removed(player);
    }

    /** Sends what's in the player's file to the database. The world must be on disk. */
    private void handOn(Stay s) {
        byte[] data;
        try {
            CompoundTag file = file(s.player);
            if (file == null || !s.id.equals(Luggage.stay(file)) || !s.crashed && !Luggage.left(file)) {
                throw new IOException("their file wasn't saved");
            }
            data = pack(s, file);
        } catch (Exception e) {
            Tendrils.LOGGER.error("Can't hand on what {} carries. Trying again", s.name, e);
            s.state = State.LEFT;
            s.nextTry = minecraft.getTickCount() + RETRY_TICKS;
            return;
        }
        s.state = State.HANDING_ON;
        tell(s, data);
    }

    /** Tells the database, again and again until it answers. With no data, what it had before still counts. */
    private void tell(Stay s, byte[] data) {
        server.db(() -> data == null ? store.giveBack(s.player, s.id) : store.handOn(s.player, s.id, data), (ours, error) -> {
            if (error != null) {
                Tendrils.LOGGER.warn("Can't hand on what {} carries, trying again: {}", s.name, error.toString());
                s.nextTry = minecraft.getTickCount() + RETRY_TICKS;
                later(s, data);
                return;
            }
            if (!ours) Tendrils.LOGGER.error("An operator had already unlocked what {} carries, so it wasn't saved from here", s.name);
            stays.remove(s.player, s);
            Tendrils.LOGGER.info("{} can go on with what they carry", s.name);
            if (s.traveller != null && s.traveller.connection.getConnection().isConnected()) ProxyLink.connect(s.traveller, s.to);
        });
    }

    private void later(Stay s, byte[] data) {
        retries.add(() -> {
            if (minecraft.getTickCount() < s.nextTry && !stopping) later(s, data);
            else tell(s, data);
        });
    }

    private byte[] pack(Stay s, CompoundTag player) throws IOException {
        List<CompoundTag> staying = Luggage.takeOut(player, this::staysBehind);      // they stay in the file
        if (!staying.isEmpty()) {
            String names = names(staying);
            Tendrils.LOGGER.info("{} leaves this behind: {}", s.name, names);
            if (s.traveller != null) say(s.traveller, "You left this behind, and it waits for you there: " + names);
        }
        CompoundTag root = new CompoundTag();
        root.put("player", Luggage.pack(player));
        CompoundTag inside = new CompoundTag(), empty = new CompoundTag();
        visitContents(player, (store, id, found) -> {
            if (found != null) child(inside, store).put(id.toString(), found);
            else {
                if (!empty.contains(store)) empty.put(store, new ListTag());
                empty.getList(store, Tag.TAG_STRING).add(StringTag.valueOf(id.toString()));
            }
        });
        root.put("contents", inside);
        root.put("empty", empty);
        return Luggage.write(root);
    }

    private static CompoundTag child(CompoundTag in, String name) {
        if (!in.contains(name)) in.put(name, new CompoundTag());
        return in.getCompound(name);
    }

    private interface Visitor {
        void visit(String store, UUID id, Tag contents);
    }

    /** Everything that's inside what's in the tag, and inside that, as deep as it goes. */
    private void visitContents(Tag from, Visitor visitor) {
        Set<String> names = new HashSet<>();
        contents().values().forEach(c -> names.add(c.component()));
        Set<UUID> seen = new HashSet<>();
        Deque<Tag> todo = new ArrayDeque<>(List.of(from));
        while (!todo.isEmpty()) {
            Luggage.findIds(todo.poll(), names, (component, id) -> {
                if (!seen.add(id)) return;
                contents().forEach((name, c) -> {
                    if (!c.component().equals(component)) return;
                    Tag found = c.get(id);
                    visitor.visit(name, id, found);
                    if (found != null) todo.add(found);
                });
            });
        }
    }

    private boolean staysBehind(CompoundTag item) {
        Set<String> names = Set.copyOf(Config.STAYS_BEHIND.get());
        if (Luggage.mentions(item, names)) return true;
        boolean[] found = {false};
        visitContents(item, (store, id, inside) -> found[0] |= inside != null && Luggage.mentions(inside, names));
        return found[0];
    }

    private Map<String, Contents> contents() {
        if (contents == null) contents = Contents.installed(minecraft);
        return contents;
    }

    // ---- arriving ----

    /** One player at login, asked by {@link dev.tendrils.mixin.ServerLoginMixin} every tick until it's decided. */
    public static final class Arrival {
        private final PlayerSync sync;
        private final Connection connection;
        private final GameProfile who;
        private final UUID id = UUID.randomUUID();
        private boolean asking, open;
        private String refusal, heldBy;
        private int ticks, looks;

        /** @param ticks how long they've been waiting already */
        public Arrival(PlayerSync sync, Connection connection, GameProfile who, int ticks) {
            this.ticks = ticks;
            this.sync = sync;
            this.connection = connection;
            this.who = who;
        }

        /** True when they may go on. If not, look at the refusal: without one, they have to wait. */
        public boolean look() {
            ticks++;
            if (!open && refusal == null) sync.take(this);
            return open;
        }

        public String refusal() {
            return refusal;
        }
    }

    private void take(Arrival a) {
        if (a.asking) return;
        if (a.ticks > LOGIN_TICKS) {
            a.refusal = a.heldBy == null || a.heldBy.equals(server.settings().server())
                    ? "Your items are still being saved. Try again in a minute."
                    : "Your items are still in " + a.heldBy + ", and being saved. If it has stopped, it has to start again first. Try again in a few minutes.";
            Tendrils.LOGGER.info("Refused {}: {}", a.who.getName(), a.refusal);
            return;
        }
        if (!recovered || a.looks++ % 5 != 0) return;
        Stay before = stays.get(a.who.getId());
        if (before != null) {
            if (before.state == State.HERE) {
                minecraft.getPlayerList().disconnectAllPlayersWithProfile(a.who);      // like Minecraft does a moment later
            } else if (before.state == State.LEFT) {
                // Back before we could hand anything on. Then it's simply the same stay.
                before.state = State.ARRIVING;
                before.connection = a.connection;
                before.traveller = null;
                a.open = true;
            }
            return;
        }
        a.asking = true;
        UUID player = a.who.getId();
        server.db(() -> store.take(player, a.id), (taken, error) -> {
            a.asking = false;
            if (error == null && taken.heldBy() != null) {
                a.heldBy = taken.heldBy();
                return;
            }
            Stay stay = new Stay(player, a.id, a.who.getName());
            if (stays.putIfAbsent(player, stay) != null) return;      // two logins at once. The other one was first
            stay.connection = a.connection;
            try {
                if (error != null) throw error;
                if (taken.data() != null) stay.packed = bring(Luggage.read(taken.data()));
                a.open = true;
            } catch (Exception e) {
                Tendrils.LOGGER.error("Can't load what {} carries", stay.name, e);
                a.refusal = "Your items can't be loaded right now, so you can't join. They're safe. Try again in a minute.";
                gaveUp(stay);
            }
        });
    }

    /** Puts what's inside bags and disks into this world, and returns the player's own data. */
    private CompoundTag bring(CompoundTag root) throws IOException {
        CompoundTag inside = root.getCompound("contents"), empty = root.getCompound("empty");
        Set<String> needed = new HashSet<>(inside.getAllKeys());
        needed.addAll(empty.getAllKeys());
        if (!contents().keySet().containsAll(needed)) throw new IOException("a mod is missing here for " + needed);
        for (String name : inside.getAllKeys()) {
            CompoundTag of = inside.getCompound(name);
            for (String id : of.getAllKeys()) contents().get(name).put(UUID.fromString(id), of.get(id));
        }
        for (String name : empty.getAllKeys()) {
            for (Tag id : empty.getList(name, Tag.TAG_STRING)) contents().get(name).remove(UUID.fromString(id.getAsString()));
        }
        return root.getCompound("player");
    }

    /** They disconnected, or were refused, before they got into the world. */
    private void gaveUp(Stay s) {
        s.connection = null;
        if (s.unchanged) {
            s.state = State.HANDING_ON;
            tell(s, null);
        } else {
            s.state = State.LEFT;
            s.nextTry = 0;
        }
    }

    /**
     * What Minecraft should load for a player, given what their file here says (null without one).
     * Returns null if that's right already. Called by {@link dev.tendrils.mixin.PlayerDataMixin}.
     */
    public CompoundTag load(ServerPlayer player, CompoundTag file) {
        Stay stay = stays.get(player.getUUID());
        if (stay == null || stay.state != State.ARRIVING || stay.packed == null) return null;
        if (file != null && Luggage.stay(file) == null) keepOld(player);
        // Someone new here starts where Minecraft has just put them.
        CompoundTag here = file != null ? file : player.saveWithoutId(new CompoundTag());
        List<CompoundTag> waiting = file != null ? Luggage.takeOut(file.copy(), this::staysBehind) : List.of();
        stay.packed = Luggage.unpack(stay.packed, here);
        ListTag back = new ListTag();
        back.addAll(waiting);
        returning.put(player.getUUID(), back);
        return stay.packed;
    }

    /** What they had here before their items travelled. Nothing should, but then it's not lost. */
    private void keepOld(ServerPlayer player) {
        Path file = path(player.getUUID(), ".dat"), kept = path(player.getUUID(), ".before-tendrils");
        try {
            if (Files.exists(file) && !Files.exists(kept)) {
                Files.copy(file, kept);
                Tendrils.LOGGER.warn("{} had other items here from before items travelled. They're in {}", player.getGameProfile().getName(), kept);
            }
        } catch (IOException e) {
            Tendrils.LOGGER.error("Can't keep {}", file, e);
        }
    }

    private void joined(ServerPlayer player) {
        Stay stay = stays.get(player.getUUID());
        ListTag back = returning.remove(player.getUUID());
        if (stay == null || stay.state != State.ARRIVING) {
            // Can't happen unless something changes how players join. Nothing they do here may count.
            player.connection.disconnect(Component.literal("This world couldn't load your items. Join again."));
            return;
        }
        CompoundTag kept = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        kept.putUUID(Luggage.STAY, stay.id);
        kept.remove(Luggage.LEFT);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, kept);
        stay.state = State.HERE;
        stay.unchanged = false;
        stay.packed = null;
        if (back == null) return;
        for (Tag item : back) {
            ItemStack stack = ItemStack.parseOptional(minecraft.registryAccess(), (CompoundTag) item);
            if (!stack.isEmpty()) player.getInventory().placeItemBackInInventory(stack);
        }
    }

    // ---- starting and stopping ----

    public void started() {
        beat();
        recover();
    }

    /** Hands on what this server still had when it crashed. Nobody can join before that. */
    private void recover() {
        recovering = true;
        server.db(store::held, (held, error) -> {
            recovering = false;
            if (error != null) {
                nextRecovery = minecraft.getTickCount() + RETRY_TICKS;
                return;
            }
            recovered = true;
            held.forEach((player, id) -> {
                Stay s = new Stay(player, id, player.toString());
                s.unchanged = false;
                s.crashed = true;
                CompoundTag file;
                try {
                    file = file(player);
                } catch (IOException e) {
                    Tendrils.LOGGER.error("Can't read the file of {}, so their items stay locked. An operator can use "
                            + "'/tendrils unlock': then what they had when they last arrived here counts", player, e);
                    return;
                }
                stays.put(player, s);
                boolean saved = file != null && id.equals(Luggage.stay(file));
                Tendrils.LOGGER.warn("This server stopped while {} was here. {}", player, saved
                        ? "What they had when this world was last saved counts." : "What they came with counts.");
                if (saved) {
                    handOn(s);
                } else {
                    s.state = State.HANDING_ON;
                    tell(s, null);
                }
            });
        });
    }

    private void beat() {
        server.db(() -> { store.alive(); return null; }, (x, e) -> { });
    }

    /** Minecraft saves everyone's file next, but it doesn't wait until they've all left. */
    private void stopping() {
        for (ServerPlayer player : List.copyOf(minecraft.getPlayerList().getPlayers())) {
            putAway(player);
            left(player);
        }
    }

    /** The world was saved for the last time. */
    public void stopped() {
        stopping = true;
        server.db(() -> { store.stopping(); return null; }, (x, e) -> { });
        for (Stay s : List.copyOf(stays.values())) {
            if (s.state == State.ARRIVING) gaveUp(s);
            if (s.state == State.LEFT) handOn(s);
        }
    }

    /** Call often. True when everything has been handed on. */
    public boolean idle() {
        runRetries();
        return stays.values().stream().noneMatch(s -> s.state == State.HANDING_ON);
    }

    private void runRetries() {
        for (int i = retries.size(); i > 0; i--) retries.poll().run();
    }

    /** See {@link SyncStore#unlock}. Database thread only. */
    public String unlock(UUID player) throws Exception {
        return store.unlock(player);
    }

    // ---- files ----

    private Path path(UUID player, String suffix) {
        return minecraft.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player + suffix);
    }

    private CompoundTag file(UUID player) throws IOException {
        Path file = path(player, ".dat");
        return Files.exists(file) ? NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()) : null;
    }

    private static void say(ServerPlayer player, String text) {
        player.sendSystemMessage(Component.literal(text));
    }
}
