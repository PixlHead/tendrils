package dev.tendrils.power;

import java.util.UUID;

/** A player's reserved power channel on this server. Main thread only. */
interface PowerPort {
    long stored(UUID player);

    /** How much more fits. */
    long room(UUID player);

    /** Makes sure the channel can hold at least this much. Never makes it smaller. */
    void ensureCapacity(UUID player, long capacity);

    /** @param amount at most what's stored */
    void take(UUID player, long amount);

    /** @param amount at most what fits */
    void put(UUID player, long amount);
}
