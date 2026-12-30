package dev.tendrils.transfer;

import java.util.function.ToLongFunction;

/**
 * An endpoint for something that is only a number, such as power. The balance is kept in the
 * {@link WorldLedger}, one account per link.
 *
 * After a crash the source may have less than it already sent, because its world went back in
 * time and the database didn't. The balance then goes below zero: a debt, which the next
 * power that comes in pays off before anything new is sent. That keeps the books exact.
 */
public final class BalanceEndpoint implements Endpoint {
    private final WorldLedger world;
    private final ToLongFunction<String> capacity;

    /** @param capacity how much a link's balance may hold before deliveries have to wait */
    public BalanceEndpoint(WorldLedger world, ToLongFunction<String> capacity) {
        this.world = world;
        this.capacity = capacity;
    }

    @Override
    public boolean take(Transfer t) {
        if (world.balance(t.link()) < t.amount()) return false;
        world.add(t.link(), -t.amount());
        return true;
    }

    @Override
    public boolean deliver(Transfer t) {
        long room = capacity.applyAsLong(t.link()) - Math.max(0, world.balance(t.link()));
        if (room < t.amount()) return false;
        world.add(t.link(), t.amount());
        return true;
    }

    @Override
    public boolean retake(Transfer t) {
        world.add(t.link(), -t.amount());
        return true;
    }

    @Override
    public boolean redeliver(Transfer t) {
        world.add(t.link(), t.amount());
        return true;
    }
}
