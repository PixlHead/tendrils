package dev.tendrils.power;

import dev.tendrils.transfer.BalanceEndpoint;
import dev.tendrils.transfer.TransferEngine;
import dev.tendrils.transfer.WorldLedger;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Moves power one way: from a player's channel at home to the same player's channel in the hub.
 * It moves amounts and never copies totals, so whatever happens to be in a channel stays there.
 *
 * On its way it passes through the {@link WorldLedger}, because that's what a transfer can be
 * undone and repeated in after a crash.
 *
 * Powah and the ledger save to different files, and a crash can come between the two. So both
 * also save how much was ever moved between them. The difference is what one of them missed.
 */
final class PowerFlow {
    static final String PREFIX = "power/";
    private static final String MOVED = "power-moved/";      // an account in the ledger, not a link
    /** If this many seconds of power haven't arrived, the hub is full or away. Keep it at home then. */
    private static final int MAX_SECONDS_ON_THE_WAY = 5;

    private final WorldLedger world;
    private final PowerPort port;
    private final boolean isHub;
    private final Consumer<String> log;
    private final Set<UUID> compared = new HashSet<>();

    /** @param isHub in the hub, power goes from the ledger to Powah. At home it's the other way around. */
    PowerFlow(WorldLedger world, PowerPort port, boolean isHub, Consumer<String> log) {
        this.world = world;
        this.port = port;
        this.isHub = isHub;
        this.log = log;
    }

    /** Must be done before the first change to a player's power after a start. */
    private void compareFiles(UUID player) {
        if (!compared.add(player)) return;
        long inPowah = port.moved(player);
        long missed = inPowah - world.balance(MOVED + player);
        if (missed == 0) return;
        world.add(MOVED + player, missed);
        if (inPowah == 0) {
            // Not a crash: Powah's file is gone, and all of its power with it. Start counting again.
            log.accept("Powah has forgotten the power channel of " + player + ".");
            return;
        }
        log.accept("A crash came between two files. Corrected the power of " + player + " by " + missed + " FE.");
        world.add(link(player), isHub ? -missed : missed);
    }

    private void take(UUID player, long amount) {
        port.take(player, amount);
        world.add(link(player), amount);
        world.add(MOVED + player, amount);
    }

    private void put(UUID player, long amount) {
        world.add(link(player), -amount);
        port.put(player, amount);
        world.add(MOVED + player, amount);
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
        compareFiles(owner);
        // After a crash the balance can be below zero. That's a debt, and it's paid first.
        long wanted = perSecond - world.balance(link);
        long taken = Math.min(Math.max(0, wanted), port.stored(owner));
        if (taken > 0) take(owner, taken);
        long ready = Math.min(world.balance(link), perSecond);
        if (ready > 0) transfers.send(link, hub, "energy", ready);
    }

    /** In the hub, every tick: hands over what arrived. */
    void receive() {
        world.balances().forEach((link, balance) -> {
            if (!link.startsWith(PREFIX)) return;
            UUID owner = player(link);
            compareFiles(owner);
            long amount = Math.min(world.balance(link), port.room(owner));
            if (amount > 0) put(owner, amount);
        });
    }

    /** In the hub: a channel starts without any capacity, so give the player a buffer. */
    void prepare(UUID player, long perSecond, long buffer) {
        port.ensureCapacity(player, Math.max(buffer, 2 * perSecond));
    }
}
