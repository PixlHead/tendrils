package dev.tendrils.power;

import java.util.UUID;

/** A player's reserved power channel on this server. Main thread only. */
interface PowerPort {
    long stored(UUID player);

    /** How much more fits. */
    long room(UUID player);

    /** Makes sure the channel can hold at least this much. Never makes it smaller. */
    void ensureCapacity(UUID player, long capacity);

    /**
     * Everything that {@link #take} and {@link #put} have ever moved. It's saved in the same file
     * as the channel, so it says which changes are in that file. 0 if nothing was ever moved.
     */
    long moved(UUID player);

    /** @param amount at most what's stored */
    void take(UUID player, long amount);

    /** @param amount at most what fits */
    void put(UUID player, long amount);
}
