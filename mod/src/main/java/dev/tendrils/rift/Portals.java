package dev.tendrils.rift;

import dev.tendrils.Config;
import dev.tendrils.Settings;
import dev.tendrils.Tendrils;
import dev.tendrils.homes.HomeStore;
import dev.tendrils.hub.HubWorld;
import dev.tendrils.hub.SpawnProtection;
import dev.tendrils.power.PowerLink;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.travel.HomeWorld;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Portals. In the hub, each leads to one player's home: see {@link PortalBook}. In a home, one
 * leads back: see {@link WayBack}. Main thread only.
 */
public final class Portals {
    /** Loading ATM10 takes a while, and a player on their way between servers isn't on any. */
    private static final int ONLINE_SECONDS = 120;

    private static final Set<UUID> opening = new HashSet<>();
    /** Who is standing in a portal. It takes them along once, when they step in. */
    private static final Set<UUID> inside = new HashSet<>();

    /** What the database says about raids. Null if we don't know. */
    private static Boolean toldRaids;

    private Portals() {}

    public static void register(IEventBus bus) {
        // Whoever arrives may be standing in a portal already. Don't send them off again. If they
        // aren't in one, the next tick forgets this.
        bus.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (TendrilsServer.get() != null) inside.add(e.getEntity().getUUID());
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            inside.remove(e.getEntity().getUUID());
            opening.remove(e.getEntity().getUUID());
        });
        bus.addListener((ServerStartedEvent e) -> {
            if (HomeWorld.active()) WayBack.ensure(e.getServer().overworld());
            if (!HubWorld.active()) return;
            Map<UUID, UUID> rifts = PortalBook.of(e.getServer().overworld()).riftsByOwner();
            tell(homes -> homes.portals(rifts));
            toldRaids = null;
        });
        bus.addListener((ServerTickEvent.Post e) -> {
            if (TendrilsServer.get() == null) return;
            e.getServer().getPlayerList().getPlayers().forEach(Portals::look);
            if (HubWorld.active() && e.getServer().getTickCount() % 20 == 0) tellRaids();
        });
    }

    // ---- what homes have to know ----

    private interface News {
        void tell(HomeStore homes) throws Exception;
    }

    private static void tell(News news) {
        TendrilsServer server = TendrilsServer.get();
        server.db(() -> { news.tell(server.homes()); return null; }, (x, error) -> {
            // Nobody is let in by mistake for long: the next trip through a portal corrects it.
            if (error != null) Tendrils.LOGGER.warn("Can't tell the homes about the portals: {}", error.toString());
        });
    }

    /** Only the hub's setting counts, and homes ask for it when a raider comes back. */
    private static void tellRaids() {
        boolean on = Config.RAIDS.get();
        if (toldRaids != null && toldRaids == on) return;
        toldRaids = on;
        TendrilsServer server = TendrilsServer.get();
        server.db(() -> { server.homes().raids(on); return null; }, (x, error) -> {
            if (error != null) toldRaids = null;       // try again
        });
    }

    /** Someone broke it. Its charms are useless now. */
    static void closed(ServerLevel level, HomePortalEntity portal) {
        if (!HubWorld.isHubWorld(level)) return;
        UUID owner = portal.owner(), rift = portal.rift();
        PortalBook.of(level).remove(owner, rift);
        tell(homes -> homes.closed(owner, rift));
    }

    // ---- opening ----

    /** Uses up the key in the player's hand, and puts a portal here. If anything is wrong, they keep the key. */
    static void open(ServerPlayer player, InteractionHand hand, BlockPos pos, Direction.Axis axis) {
        ServerLevel level = player.serverLevel();
        ItemStack used = player.getItemInHand(hand);
        if (KeyOwner.locks(used, player)) {
            say(player, "This key is locked to " + KeyOwner.of(used).name() + ". Only they can open a portal with it.");
            return;
        }
        if (HomeWorld.active()) {
            moveWayBack(player, hand, pos, axis);
            return;
        }
        if (!HubWorld.isHubWorld(level)) {
            say(player, "A Rift Key does nothing here.");
            return;
        }
        if (!mayStand(player, level, pos) || !opening.add(player.getUUID())) return;
        TendrilsServer server = TendrilsServer.get();
        UUID id = player.getUUID();
        server.db(() -> server.homes().homeOf(id), (home, error) -> {
            opening.remove(id);
            if (player.hasDisconnected()) return;
            if (error != null) {
                say(player, "That didn't work: the database can't be reached. You still have your key. Try again in a minute.");
                return;
            }
            if (home.isEmpty()) {
                say(player, "You don't have your own world yet, so there's nowhere to go. Ask the server owner for one. You still have your key.");
                return;
            }
            ItemStack key = player.getItemInHand(hand);       // time has passed: look again
            if (!key.is(RiftContent.RIFT_KEY.get()) || KeyOwner.locks(key, player) || !player.isAlive() || player.level() != level
                    || !mayStand(player, level, pos)) return;
            PortalBook book = PortalBook.of(level);
            PortalBook.Place old = book.get(id);
            boolean closed = old != null && isRift(level, old);
            if (closed) remove(level, old.pos());
            UUID rift = UUID.randomUUID();
            place(level, pos, axis);
            if (level.getBlockEntity(pos) instanceof HomePortalEntity e) e.owner(id, player.getGameProfile().getName(), rift);
            book.put(id, new PortalBook.Place(pos, rift));
            tell(homes -> homes.opened(id, rift));
            opened(player, key, pos);
            // Breaking the old one first would have given its key back too.
            if (closed && !player.isCreative()) returnKey(player, pos, new KeyOwner(id, player.getGameProfile().getName()));
            say(player, closed ? "A new portal to your world is open. The old one has closed, and its charms are useless now. You get its key back, locked to you."
                    : "The portal to your world is open. Step in to go home. Another one there leads back.");
            if (Config.RAIDS.get()) say(player, "Anyone who reaches it can go through while you're online. Build walls around it, and claim the land.");
        });
    }

    private static void moveWayBack(ServerPlayer player, InteractionHand hand, BlockPos pos, Direction.Axis axis) {
        ServerLevel level = player.serverLevel();
        if (!HomeWorld.isOwner(player)) {
            say(player, "Only the owner of this world can move its portal.");
        } else if (level.dimension() != Level.OVERWORLD) {
            say(player, "The portal can't leave the Overworld.");
        } else if (mayStand(player, level, pos)) {
            WayBack.move(level, pos, axis);
            opened(player, player.getItemInHand(hand), pos);
            say(player, "The way back to the shared world is here now. Visitors arrive here too.");
        }
    }

    private static void opened(ServerPlayer player, ItemStack key, BlockPos pos) {
        key.consume(1, player);
        player.level().playSound(null, pos, SoundEvents.END_PORTAL_SPAWN, SoundSource.BLOCKS, 0.4F, 1.4F);
    }

    private static boolean mayStand(ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (SpawnProtection.forbids(level, pos, player)) {
            say(player, SpawnProtection.NO_PORTAL);
            return false;
        }
        if (!hasRoom(level, pos)) {
            say(player, "There isn't enough room here. A portal needs two free blocks above each other.");
            return false;
        }
        // Asks claim mods. Only its owner can break a portal, so it may not end up on someone else's land.
        for (BlockPos p : new BlockPos[] {pos, pos.above()}) {
            if (EventHooks.onBlockPlace(player, BlockSnapshot.create(level.dimension(), level, p), Direction.UP)) {
                say(player, "You can't build here, so you can't open a portal here either.");
                return false;
            }
        }
        return true;
    }

    static boolean hasRoom(ServerLevel level, BlockPos pos) {
        for (BlockPos p : new BlockPos[] {pos, pos.above()}) {
            BlockState there = level.getBlockState(p);
            if (level.isOutsideBuildHeight(p) || !there.canBeReplaced() || !there.getFluidState().isEmpty()) return false;
        }
        return true;
    }

    static void place(ServerLevel level, BlockPos pos, Direction.Axis axis) {
        HomePortalBlock portal = RiftContent.HOME_PORTAL.get();
        level.setBlock(pos, portal.half(axis, DoubleBlockHalf.LOWER), Block.UPDATE_ALL);
        level.setBlock(pos.above(), portal.half(axis, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
    }

    /** Gives a key back when its portal is broken or replaced, locked to the portal's owner. */
    static void returnKey(ServerPlayer breaker, BlockPos pos, KeyOwner owner) {
        if (breaker.getUUID().equals(owner.id()) && !(breaker instanceof FakePlayer)) {
            breaker.getInventory().placeItemBackInInventory(owner.key());      // drops it if there's no room
        } else {
            Block.popResource(breaker.serverLevel(), pos, owner.key());
        }
    }

    /** Also loads the chunk. */
    static boolean stands(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).is(RiftContent.HOME_PORTAL.get());
    }

    private static boolean isRift(ServerLevel level, PortalBook.Place place) {
        return level.getBlockEntity(place.pos()) instanceof HomePortalEntity e && place.rift().equals(e.rift());
    }

    /** The upper half goes with it. */
    static void remove(ServerLevel level, BlockPos pos) {
        if (stands(level, pos)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }

    // ---- using ----

    private static HomePortalEntity at(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.is(RiftContent.HOME_PORTAL.get()) ? HomePortalBlock.portal(level, pos, state) : null;
    }

    /** A click with an empty hand: where does this lead, and how is the owner's power doing? */
    static void describe(ServerPlayer player, BlockPos pos) {
        HomePortalEntity portal = at(player.level(), pos);
        if (portal == null || TendrilsServer.get() == null) return;
        boolean back = HomeWorld.active();
        if (!back && portal.owner() == null) return;
        say(player, back ? "This portal leads back to the shared world." : "This portal leads to " + portal.ownerName() + "'s world.");
        if (player.getUUID().equals(back ? HomeWorld.owner() : portal.owner())) {
            PowerLink.describe(player.getUUID()).forEach(line -> say(player, line));
        }
    }

    static void attune(ServerPlayer player, ItemStack charm, BlockPos pos) {
        HomePortalEntity portal = at(player.level(), pos);
        if (portal == null || !HubWorld.active()) {
            say(player, "A Rift Charm belongs to your portal in the shared world. Use it there.");
        } else if (!player.getUUID().equals(portal.owner())) {
            say(player, "This isn't your portal. Only " + portal.ownerName() + " can make charms for it.");
        } else {
            charm.set(RiftContent.ATTUNED.get(), new Attuned(portal.rift(), portal.ownerName()));
            player.level().playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1, 1);
            say(player, "Whoever carries this charm can go through your portal at any time, also when you're away.");
        }
    }

    private static void look(ServerPlayer player) {
        if (!player.level().isLoaded(player.blockPosition())) return;      // they've just arrived
        HomePortalEntity portal = player.isAlive() && !player.isSpectator() ? at(player.level(), player.blockPosition()) : null;
        if (portal == null) inside.remove(player.getUUID());
        else if (inside.add(player.getUUID())) {
            if (HomeWorld.active()) TendrilsServer.get().sync().send(player, Settings.HUB, false);
            else if (portal.owner() != null) enter(player, portal);
        }
    }

    private static void enter(ServerPlayer player, HomePortalEntity portal) {
        UUID owner = portal.owner(), rift = portal.rift(), id = player.getUUID();
        String name = portal.ownerName();
        ServerLevel level = player.serverLevel();
        PortalBook book = PortalBook.of(level);
        PortalBook.Place current = book.get(owner);
        if (current != null && !current.rift().equals(rift) && isRift(level, current)) {
            remove(level, portal.getBlockPos());      // left behind by a crash
            say(player, "This portal is an old one, and falls apart.");
            return;
        }
        book.put(owner, new PortalBook.Place(portal.getBlockPos(), rift));

        boolean own = id.equals(owner), charm = RiftCharmItem.carries(player, rift), raids = Config.RAIDS.get();
        TendrilsServer server = TendrilsServer.get();
        record Trip(Optional<String> home, boolean allowed) {}
        server.db(() -> {
            Optional<String> home = server.homes().homeOf(owner);
            boolean allowed = own || charm || raids && server.homes().seenWithin(owner, ONLINE_SECONDS);
            if (home.isPresent() && allowed && !own) server.homes().givePass(id, owner, charm, rift);
            return new Trip(home, allowed);
        }, (trip, error) -> {
            if (player.hasDisconnected()) return;
            if (error != null) {
                say(player, "The portal flickers: the database can't be reached. Try again in a minute.");
            } else if (trip.home().isEmpty()) {
                say(player, "This portal leads nowhere: " + name + " has no world.");
            } else if (!trip.allowed()) {
                say(player, "This portal leads to " + name + "'s world. " + (raids
                        ? "It only opens while they're online, or for whoever carries a Rift Charm from them."
                        : "It only opens for whoever carries a Rift Charm from them."));
            } else {
                server.sync().send(player, trip.home().get(), false);
            }
        });
    }

    private static void say(ServerPlayer player, String text) {
        player.sendSystemMessage(Component.literal(text));
    }
}
