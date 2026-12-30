package dev.tendrils.transfer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Compares this world with the database, and decides how to make them agree. Decides only:
 * it changes nothing, so every case can be tested on its own.
 */
final class Reconciler {
    /** What to do. A link in {@code freeze} appears in none of the other lists. */
    static final class Plan {
        final List<Transfer> retake = new ArrayList<>();
        final List<Transfer> redeliver = new ArrayList<>();
        final List<UUID> cancel = new ArrayList<>();
        final List<UUID> taken = new ArrayList<>();
        final List<UUID> delivered = new ArrayList<>();
        final List<UUID> forget = new ArrayList<>();
        final Map<String, String> freeze = new TreeMap<>();
    }

    private Reconciler() {}

    static Plan plan(String server, WorldLedger world, List<Row> rows, Set<String> alreadyFrozen) {
        Plan plan = new Plan();
        Set<UUID> known = new HashSet<>();
        for (Row row : rows) {
            known.add(row.transfer().id());
            String problem = problem(server, world, row);
            if (problem != null) plan.freeze.putIfAbsent(row.transfer().link(), problem);
        }
        world.applied().forEach((id, link) -> {
            if (!known.contains(id)) {
                plan.freeze.putIfAbsent(link, "the world has transfer " + id + ", but the database doesn't");
            }
        });
        plan.freeze.keySet().removeAll(alreadyFrozen);

        for (Row row : rows) {
            Transfer t = row.transfer();
            if (plan.freeze.containsKey(t.link()) || alreadyFrozen.contains(t.link())) continue;
            boolean has = world.has(t.id());
            boolean isSource = t.source().equals(server);
            switch (row.state()) {
                case PREPARED -> {
                    if (isSource) (has ? plan.taken : plan.cancel).add(t.id());
                }
                case TAKEN -> {
                    if (isSource && !has) plan.retake.add(t);
                    // A missing ID on the destination is a normal delivery, which poll() handles.
                    if (!isSource && has) plan.delivered.add(t.id());
                }
                case DELIVERED -> {
                    if (!has) (isSource ? plan.retake : plan.redeliver).add(t);
                }
                case DONE -> plan.forget.add(t.id());
            }
        }
        return plan;
    }

    private static String problem(String server, WorldLedger world, Row row) {
        Transfer t = row.transfer();
        boolean has = world.has(t.id());
        boolean isSource = t.source().equals(server);
        boolean saved = isSource ? row.sourceSaved() : row.destSaved();
        if (row.state() == TransferState.DONE) return null;
        if (saved && !has) return "the world was saved with transfer " + t.id() + ", but no longer has it";
        if (!isSource && has && row.state() == TransferState.PREPARED) {
            return "transfer " + t.id() + " arrived before it was sent";
        }
        return null;
    }
}
