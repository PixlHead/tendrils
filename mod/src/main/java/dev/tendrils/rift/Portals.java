package dev.tendrils.rift;

import dev.tendrils.Tendrils;
import dev.tendrils.hub.HubWorld;
import dev.tendrils.hub.SpawnProtection;
import dev.tendrils.server.TendrilsServer;
import dev.tendrils.travel.ProxyLink;
import java.util.HashSet;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Portals in the hub, each to one player's home. Main thread only. */
public final class Portals {
    private static final Set<UUID> opening = new HashSet<>();
    /** Who is standing in a portal. It takes them along once, when they step in. */
    private static final Set<UUID> inside = new HashSet<>();

    private Portals() {}

    public static void register(IEventBus bus) {
        // Coming back from home, a player is still where they left: in the portal. Don't send them off again.
        bus.addListener(EventPriority.LOWEST, (PlayerEvent.PlayerLoggedInEvent e) -> {
            if (HubWorld.active() && e.getEntity() instanceof ServerPlayer p && under(p) != null) inside.add(p.getUUID());
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            inside.remove(e.getEntity().getUUID());
            opening.remove(e.getEntity().getUUID());
        });
        bus.addListener((ServerTickEvent.Post e) -> {
            if (HubWorld.active()) e.getServer().getPlayerList().getPlayers().forEach(Portals::look);
        });
    }

    /** Uses up the key in the player's hand, and puts a portal here. If anything is wrong, they keep the key. */
    static void open(ServerPlayer player, InteractionHand hand, BlockPos pos, Direction.Axis axis) {
        ServerLevel level = player.serverLevel();
        if (!HubWorld.isHubWorld(level)) {
            say(player, "A Rift Key only works in the shared world.");
            return;
        }
        ItemStack used = player.getItemInHand(hand);
        if (KeyOwner.locks(used, player)) {
            say(player, "This key is locked to " + KeyOwner.of(used).name() + ". Only they can open a portal with it.");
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
            place(level, pos, axis, id, player.getGameProfile().getName());
            key.consume(1, player);
            level.playSound(null, pos, SoundEvents.END_PORTAL_SPAWN, SoundSource.BLOCKS, 0.4F, 1.4F);
            say(player, "The portal to your world is open. Step in to go home, and type /hub to come back.");
            remember(server, id);
        });
    }

    private static boolean mayStand(ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (SpawnProtection.forbids(level, pos, player)) {
            say(player, SpawnProtection.NO_PORTAL);
            return false;
        }
        for (BlockPos p : new BlockPos[] {pos, pos.above()}) {
            BlockState there = level.getBlockState(p);
            if (level.isOutsideBuildHeight(p) || !there.canBeReplaced() || !there.getFluidState().isEmpty()) {
                say(player, "There isn't enough room here. A portal needs two free blocks above each other.");
                return false;
            }
        }
        return true;
    }

    private static void place(ServerLevel level, BlockPos pos, Direction.Axis axis, UUID owner, String name) {
        HomePortalBlock portal = RiftContent.HOME_PORTAL.get();
        level.setBlock(pos, portal.half(axis, DoubleBlockHalf.LOWER), Block.UPDATE_ALL);
        level.setBlock(pos.above(), portal.half(axis, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
        if (level.getBlockEntity(pos) instanceof HomePortalEntity e) e.owner(owner, name);
    }

    /** Gives the key back after a player broke a portal, locked to the portal's owner. */
    static void returnKey(ServerPlayer breaker, BlockPos pos, KeyOwner owner) {
        if (breaker.getUUID().equals(owner.id()) && !(breaker instanceof FakePlayer)) {
            breaker.getInventory().placeItemBackInInventory(owner.key());      // drops it if there's no room
        } else {
            Block.popResource(breaker.serverLevel(), pos, owner.key());
        }
    }

    /** From now on, friends may visit too. Repeated on every trip, in case the database was away. */
    private static void remember(TendrilsServer server, UUID owner) {
        server.db(() -> { server.homes().openedPortal(owner); return null; }, (x, error) -> {
            if (error != null) Tendrils.LOGGER.warn("Could not record the portal of {}: {}", owner, error.toString());
        });
    }

    // ---- going through ----

    private static HomePortalEntity under(ServerPlayer player) {
        BlockPos pos = player.blockPosition();
        if (!player.level().isLoaded(pos)) return null;
        BlockState state = player.level().getBlockState(pos);
        return state.is(RiftContent.HOME_PORTAL.get()) ? HomePortalBlock.portal(player.level(), pos, state) : null;
    }

    private static void look(ServerPlayer player) {
        HomePortalEntity portal = player.isAlive() && !player.isSpectator() ? under(player) : null;
        if (portal == null) inside.remove(player.getUUID());
        else if (inside.add(player.getUUID())) enter(player, portal);
    }

    private static void enter(ServerPlayer player, HomePortalEntity portal) {
        UUID owner = portal.owner();
        if (owner == null) return;
        String name = portal.ownerName();
        UUID id = player.getUUID();
        TendrilsServer server = TendrilsServer.get();
        record Trip(Optional<String> home, boolean allowed) {}
        server.db(() -> new Trip(server.homes().homeOf(owner), server.homes().mayVisit(owner, id)), (trip, error) -> {
            if (player.hasDisconnected()) return;
            if (error != null) {
                say(player, "The portal flickers: the database can't be reached. Try again in a minute.");
            } else if (trip.home().isEmpty()) {
                say(player, "This portal leads nowhere: " + name + " has no world.");
            } else if (!trip.allowed()) {
                say(player, "This portal leads to " + name + "'s world. You need an invitation from them.");
            } else {
                if (id.equals(owner)) remember(server, owner);
                ProxyLink.connect(player, trip.home().get());
            }
        });
    }

    private static void say(ServerPlayer player, String text) {
        player.sendSystemMessage(Component.literal(text));
    }
}
