package dev.tendrils.transfer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What this world knows about transfers: the IDs it has applied, and the balances they changed.
 * It's saved as one file inside the world, so both always roll back together.
 * Main thread only.
 */
public final class WorldLedger {
    /** A copy that was, or is about to be, written to disk. */
    public record Snapshot(long epoch, long ackedEpoch, Map<UUID, String> applied, Map<String, Long> balances) {
        public static final Snapshot EMPTY = new Snapshot(0, 0, Map.of(), Map.of());
    }

    private final Runnable onChange;
    private final Map<UUID, String> applied;      // transfer ID -> link
    private final Map<String, Long> balances;
    private long epoch;                           // goes up by one with every save
    private long ackedEpoch;                      // the newest save the database has confirmed

    public WorldLedger(Snapshot from, Runnable onChange) {
        this.epoch = from.epoch;
        this.ackedEpoch = from.ackedEpoch;
        this.applied = new LinkedHashMap<>(from.applied);
        this.balances = new HashMap<>(from.balances);
        this.onChange = onChange;
    }

    /** Call for every save, and write the result to disk in one atomic step. */
    public Snapshot nextSave() {
        epoch++;
        return snapshot();
    }

    public Snapshot snapshot() {
        return new Snapshot(epoch, ackedEpoch, new LinkedHashMap<>(applied), new HashMap<>(balances));
    }

    public long balance(String account) {
        return balances.getOrDefault(account, 0L);
    }

    public void add(String account, long change) {
        if (change == 0) return;
        balances.merge(account, change, Math::addExact);
        onChange.run();
    }

    public Map<String, Long> balances() {
        return Map.copyOf(balances);
    }

    boolean has(UUID id) {
        return applied.containsKey(id);
    }

    Map<UUID, String> applied() {
        return applied;
    }

    void record(Transfer t) {
        if (applied.putIfAbsent(t.id(), t.link()) != null) {
            throw new IllegalStateException("transfer " + t.id() + " was applied twice");
        }
        onChange.run();
    }

    void forget(UUID id) {
        if (applied.remove(id) != null) onChange.run();
    }

    List<UUID> idsOn(String link) {
        List<UUID> ids = new ArrayList<>();
        applied.forEach((id, l) -> { if (l.equals(link)) ids.add(id); });
        return ids;
    }

    long epoch() {
        return epoch;
    }

    long ackedEpoch() {
        return ackedEpoch;
    }

    /** Not marked as a change, or every save would cause another one. */
    void acked(long epoch) {
        ackedEpoch = Math.max(ackedEpoch, epoch);
    }
}
