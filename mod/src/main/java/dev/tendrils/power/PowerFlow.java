package dev.tendrils.power;

import dev.tendrils.transfer.BalanceEndpoint;
import dev.tendrils.transfer.TransferEngine;
import dev.tendrils.transfer.WorldLedger;
import java.util.UUID;

/**
 * Moves power one way: from a player's channel at home to the same player's channel in the hub.
 * It moves amounts and never copies totals, so whatever happens to be in a channel stays there.
 *
 * On its way it passes through the {@link WorldLedger}, because that's what a transfer can be
 * undone and repeated in after a crash.
 */
final class PowerFlow {
    static final String PREFIX = "power/";
    /** If this many seconds of power haven't arrived, the hub is full or away. Keep it at home then. */
    private static final int MAX_SECONDS_ON_THE_WAY = 5;

    private final WorldLedger world;
    private final PowerPort port;

    PowerFlow(WorldLedger world, PowerPort port) {
        this.world = world;
        this.port = port;
    }

    static String link(UUID player) {
        return PREFIX + player;
    }

    static UUID player(String link) {
        return UUID.fromString(link.substring(PREFIX.length()));
    }

    /** The hub accepts only what the player's channel has room for. */
    BalanceEndpoint endpoint() {
        return new BalanceEndpoint(world, link -> port.room(player(link)));
    }

    /** At home, once a second. */
    void send(UUID owner, TransferEngine transfers, String hub, long perSecond) {
        String link = link(owner);
        if (transfers.status() != TransferEngine.Status.READY || transfers.frozenLinks().containsKey(link)) return;
        if (transfers.inTransit(link) >= Math.multiplyExact(perSecond, MAX_SECONDS_ON_THE_WAY)) return;
        // After a crash the balance can be below zero. That's a debt, and it's paid first.
        long wanted = perSecond - world.balance(link);
        long taken = Math.min(Math.max(0, wanted), port.stored(owner));
        if (taken > 0) {
            port.take(owner, taken);
            world.add(link, taken);
        }
        long ready = Math.min(world.balance(link), perSecond);
        if (ready > 0) transfers.send(link, hub, "energy", ready);
    }

    /** In the hub, every tick: hands over what arrived. */
    void receive() {
        world.balances().forEach((link, balance) -> {
            if (!link.startsWith(PREFIX) || balance <= 0) return;
            UUID owner = player(link);
            long amount = Math.min(balance, port.room(owner));
            if (amount <= 0) return;
            world.add(link, -amount);
            port.put(owner, amount);
        });
    }

    /** In the hub: a channel starts without any capacity, so give the player a buffer. */
    void prepare(UUID player, long perSecond, long buffer) {
        port.ensureCapacity(player, Math.max(buffer, 2 * perSecond));
    }
}
