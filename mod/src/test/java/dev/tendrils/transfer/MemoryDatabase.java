package dev.tendrils.transfer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A perfect database in memory: every call is atomic, and nothing committed is ever lost. */
final class MemoryDatabase {
    private static final class Entry {
        final Transfer t;
        TransferState state = TransferState.PREPARED;
        boolean sourceSaved, destSaved, sourceForgot, destForgot;

        Entry(Transfer t) {
            this.t = t;
        }

        Entry(Entry e) {
            t = e.t;
            state = e.state;
            sourceSaved = e.sourceSaved;
            destSaved = e.destSaved;
            sourceForgot = e.sourceForgot;
            destForgot = e.destForgot;
        }
    }

    final Map<UUID, Entry> rows = new LinkedHashMap<>();
    final Map<String, String> holders = new HashMap<>();
    final Map<String, Long> epochs = new HashMap<>();
    final Map<String, String> frozen = new HashMap<>();

    MemoryDatabase copy() {
        MemoryDatabase c = new MemoryDatabase();
        rows.forEach((id, e) -> c.rows.put(id, new Entry(e)));
        c.holders.putAll(holders);
        c.epochs.putAll(epochs);
        c.frozen.putAll(frozen);
        return c;
    }

    boolean isEmpty() {
        return rows.isEmpty();
    }

    Ledger connect(String server, String instance) {
        return new Client(server, instance);
    }

    private final class Client implements Ledger {
        final String server, instance;

        Client(String server, String instance) {
            this.server = server;
            this.instance = instance;
        }

        void check() throws FencedException {
            if (!instance.equals(holders.get(server))) throw new FencedException("another process is " + server);
        }

        void promote() {
            for (Entry e : rows.values()) {
                if (e.state == TransferState.DELIVERED && e.sourceSaved && e.destSaved) e.state = TransferState.DONE;
            }
        }

        void advance(Collection<UUID> ids, TransferState from, TransferState to) {
            for (UUID id : ids) {
                Entry e = rows.get(id);
                if (e != null && e.state == from) e.state = to;
            }
            promote();
        }

        @Override
        public Opening open(boolean claim) throws Exception {
            if (claim) holders.put(server, instance);
            check();
            List<Row> mine = new ArrayList<>();
            for (Entry e : rows.values()) {
                if (e.t.source().equals(server) || e.t.dest().equals(server)) mine.add(row(e));
            }
            return new Opening(epochs.getOrDefault(server, 0L), mine, Map.copyOf(frozen));
        }

        Row row(Entry e) {
            return new Row(e.t, e.state, e.sourceSaved, e.destSaved);
        }

        @Override
        public Poll poll() throws Exception {
            check();
            List<Transfer> incoming = new ArrayList<>();
            List<Row> finished = new ArrayList<>();
            Map<String, Long> inTransit = new HashMap<>();
            for (Entry e : rows.values()) {
                boolean source = e.t.source().equals(server), dest = e.t.dest().equals(server);
                if (dest && e.state == TransferState.TAKEN) incoming.add(e.t);
                if (source && e.state.compareTo(TransferState.DELIVERED) < 0) {
                    inTransit.merge(e.t.link(), e.t.amount(), Long::sum);
                }
                if (e.state == TransferState.DONE && (source && !e.sourceForgot || dest && !e.destForgot)) {
                    finished.add(row(e));
                }
            }
            return new Poll(incoming, finished, inTransit, Map.copyOf(frozen));
        }

        @Override
        public void prepare(Transfer t) throws Exception {
            check();
            rows.putIfAbsent(t.id(), new Entry(t));
        }

        @Override
        public void cancel(Collection<UUID> ids) throws Exception {
            check();
            for (UUID id : ids) rows.computeIfPresent(id, (k, e) -> e.state == TransferState.PREPARED ? null : e);
        }

        @Override
        public void taken(Collection<UUID> ids) throws Exception {
            check();
            advance(ids, TransferState.PREPARED, TransferState.TAKEN);
        }

        @Override
        public void delivered(Collection<UUID> ids) throws Exception {
            check();
            advance(ids, TransferState.TAKEN, TransferState.DELIVERED);
        }

        @Override
        public void saved(long epoch, Collection<UUID> ids) throws Exception {
            check();
            epochs.put(server, epoch);
            for (UUID id : ids) {
                Entry e = rows.get(id);
                if (e == null) continue;
                if (e.t.source().equals(server)) e.sourceSaved = true;
                if (e.t.dest().equals(server)) e.destSaved = true;
            }
            promote();
        }

        @Override
        public void forgot(Collection<UUID> ids) throws Exception {
            check();
            for (UUID id : ids) {
                Entry e = rows.get(id);
                if (e == null || e.state != TransferState.DONE) continue;
                if (e.t.source().equals(server)) e.sourceForgot = true;
                if (e.t.dest().equals(server)) e.destForgot = true;
                if (e.sourceForgot && e.destForgot) rows.remove(id);
            }
        }

        @Override
        public void freeze(String link, String reason) throws Exception {
            check();
            frozen.putIfAbsent(link, reason);
        }

        @Override
        public void reset(String link) throws Exception {
            check();
            frozen.remove(link);
            for (Entry e : rows.values()) if (e.t.link().equals(link)) e.state = TransferState.DONE;
        }

        @Override
        public void acceptWorld(long epoch) throws Exception {
            check();
            epochs.put(server, epoch);
        }
    }
}
