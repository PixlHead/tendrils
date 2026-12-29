package dev.tendrils.transfer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Runs the transfer protocol for one server.
 *
 * World changes happen on the main thread and database calls on the database thread, which
 * must run its tasks one at a time and in order. The main thread never waits for the database.
 *
 * Any database error leads to the same place as a restart: throw away what was in flight,
 * read everything again, and compare it with the world. So there's only one recovery path.
 */
public final class TransferEngine {
    public enum Status { CONNECTING, READY, FROZEN }

    public interface Listener {
        void info(String message);

        /** Something the owner must look at. */
        void alert(String message);
    }

    private interface DbCall<T> {
        T run() throws Exception;
    }

    /** A save that is on disk but may not have been reported yet. */
    private record Durable(long epoch, Set<UUID> ids) {}

    private final String server;
    private final WorldLedger world;
    private final Ledger db;
    private final Executor dbThread;
    private final Executor mainThread;
    private final Function<String, Endpoint> endpoints;
    private final Listener listener;
    private final long loadedEpoch;
    private final long loadedAcked;

    private Status status = Status.CONNECTING;
    private String frozenReason;
    private boolean claimed;
    private boolean busyConnecting;
    private boolean busyPolling;
    private boolean busyReporting;
    private boolean outageLogged;
    private int generation;                       // answers to older questions are ignored
    private Map<String, String> frozenLinks = Map.of();
    private Map<String, Long> inTransit = Map.of();
    private final Set<String> sending = new HashSet<>();
    private final Set<UUID> toForget = new HashSet<>();     // DONE, and no longer in the live world
    private Durable durable;
    private long reportedEpoch = -1;

    /** @param world must have just been loaded from disk
     *  @param endpoints finds what handles a link on this server, or null */
    public TransferEngine(String server, WorldLedger world, Ledger db, Executor dbThread, Executor mainThread,
                          Function<String, Endpoint> endpoints, Listener listener) {
        this.server = server;
        this.world = world;
        this.db = db;
        this.dbThread = dbThread;
        this.mainThread = mainThread;
        this.endpoints = endpoints;
        this.listener = listener;
        this.loadedEpoch = world.epoch();
        this.loadedAcked = world.ackedEpoch();
        this.durable = new Durable(world.epoch(), Set.copyOf(world.applied().keySet()));
    }

    public Status status() {
        return status;
    }

    public String frozenReason() {
        return frozenReason;
    }

    public Map<String, String> frozenLinks() {
        return frozenLinks;
    }

    /** Sent by this server but not delivered yet, as of the last poll. */
    public long inTransit(String link) {
        return inTransit.getOrDefault(link, 0L);
    }

    /** Call about once a second. */
    public void tick() {
        switch (status) {
            case CONNECTING -> connect();
            case READY -> {
                reportSave();
                poll();
            }
            case FROZEN -> { }
        }
    }

    /**
     * Starts a transfer from this server. False means it can't start now: not connected, the
     * link is frozen, or its previous transfer is still being taken.
     */
    public boolean send(String link, String dest, String resource, long amount) {
        Endpoint endpoint = endpoints.apply(link);
        if (status != Status.READY || endpoint == null || frozenLinks.containsKey(link)) return false;
        if (!sending.add(link)) return false;
        Transfer t = new Transfer(UUID.randomUUID(), link, server, dest, resource, amount);
        async(() -> { db.prepare(t); return null; }, x -> {
            if (endpoint.take(t)) {
                world.record(t);
                async(() -> { db.taken(List.of(t.id())); return null; }, y -> sending.remove(link));
            } else {
                async(() -> { db.cancel(List.of(t.id())); return null; }, y -> sending.remove(link));
            }
        });
        return true;
    }

    /** Call on the main thread once a snapshot is safely on disk. */
    public void savedToDisk(WorldLedger.Snapshot snapshot) {
        if (snapshot.epoch() <= durable.epoch) return;
        durable = new Durable(snapshot.epoch(), Set.copyOf(snapshot.applied().keySet()));
        if (status == Status.READY) reportSave();
    }

    /** Reports the newest save without waiting for the next tick. For shutting down. */
    public void reportIfReady() {
        if (status == Status.READY) reportSave();
    }

    /** True if nothing is left to report, or it can't be reported now. The next start then does it. */
    public boolean idle() {
        return status != Status.READY || (!busyReporting && reportedEpoch == durable.epoch);
    }

    /** The owner accepts a frozen link as it is. Anything unfinished on it is written off. */
    public void resetLink(String link) {
        listener.alert("The owner reset link " + link + ". Unfinished transfers on it are written off.");
        async(() -> {
            db.reset(link);
            return db.open(false);
        }, opening -> {
            dropUnknown(opening, world.idsOn(link));
            restart();
        });
    }

    /** The owner accepts this whole world as it is, for example after restoring a backup. */
    public void acceptWorld() {
        if (status != Status.FROZEN) return;
        listener.alert("The owner accepted this world as it is. Unfinished transfers are written off.");
        Set<String> links = new HashSet<>(world.applied().values());
        long epoch = durable.epoch;
        async(() -> {
            for (Row row : db.open(true).rows()) links.add(row.transfer().link());
            for (String link : links) db.reset(link);
            db.acceptWorld(epoch);
            return db.open(false);
        }, opening -> {
            claimed = true;
            dropUnknown(opening, List.copyOf(world.applied().keySet()));
            restart();
        });
    }

    private void dropUnknown(Ledger.Opening opening, List<UUID> ids) {
        Set<UUID> known = new HashSet<>();
        opening.rows().forEach(r -> known.add(r.transfer().id()));
        for (UUID id : ids) if (!known.contains(id)) world.forget(id);
    }

    // ---- connecting ----

    private void connect() {
        if (busyConnecting) return;
        busyConnecting = true;
        boolean claim = !claimed;
        async(() -> db.open(claim), this::compare);
    }

    private void compare(Ledger.Opening opening) {
        if (!claimed) {
            if (opening.savedEpoch() > loadedEpoch) {
                freezeServer("this world is older than the database remembers (save " + loadedEpoch
                        + ", expected " + opening.savedEpoch() + "). Was a backup restored?");
                return;
            }
            if (opening.savedEpoch() < loadedAcked) {
                freezeServer("the database is older than this world remembers (save " + opening.savedEpoch()
                        + ", expected at least " + loadedAcked + "). Was the database restored or replaced?");
                return;
            }
            claimed = true;
        }
        frozenLinks = new HashMap<>(opening.frozen());
        Reconciler.Plan plan = Reconciler.plan(server, world, opening.rows(), frozenLinks.keySet());
        for (Transfer t : plan.retake) replay(plan, t, true);
        for (Transfer t : plan.redeliver) replay(plan, t, false);
        plan.forget.forEach(this::forget);
        plan.freeze.forEach(this::announceFrozen);
        int replayed = plan.retake.size() + plan.redeliver.size();
        if (replayed > 0) listener.info("Replayed " + replayed + " transfers that this world lost in a crash.");
        async(() -> {
            for (var e : plan.freeze.entrySet()) db.freeze(e.getKey(), e.getValue());
            if (!plan.cancel.isEmpty()) db.cancel(plan.cancel);
            if (!plan.taken.isEmpty()) db.taken(plan.taken);
            if (!plan.delivered.isEmpty()) db.delivered(plan.delivered);
            return null;
        }, x -> {
            busyConnecting = false;
            outageLogged = false;
            status = Status.READY;
            reportedEpoch = -1;
            reportSave();
            listener.info("Transfers are ready.");
        });
    }

    private void replay(Reconciler.Plan plan, Transfer t, boolean take) {
        if (plan.freeze.containsKey(t.link())) return;
        Endpoint endpoint = endpoints.apply(t.link());
        if (endpoint != null && (take ? endpoint.retake(t) : endpoint.redeliver(t))) {
            world.record(t);
        } else {
            plan.freeze.put(t.link(), "a crash undid transfer " + t.id() + " (" + t.amount() + " " + t.resource()
                    + "), and it can't be repeated");
        }
    }

    // ---- running ----

    private void poll() {
        if (busyPolling) return;
        busyPolling = true;
        async(() -> db.poll(), poll -> {
            busyPolling = false;
            inTransit = poll.inTransit();
            poll.frozen().forEach((link, reason) -> {
                if (!frozenLinks.containsKey(link) && endpoints.apply(link) != null) announceFrozen(link, reason);
            });
            frozenLinks = new HashMap<>(poll.frozen());
            List<UUID> arrived = new ArrayList<>();
            for (Transfer t : poll.incoming()) {
                if (frozenLinks.containsKey(t.link())) continue;
                if (!world.has(t.id())) {
                    Endpoint endpoint = endpoints.apply(t.link());
                    if (endpoint == null || !endpoint.deliver(t)) continue;
                    world.record(t);
                }
                arrived.add(t.id());
            }
            for (Row row : poll.finished()) {
                if (!frozenLinks.containsKey(row.transfer().link())) forget(row.transfer().id());
            }
            if (!arrived.isEmpty()) async(() -> { db.delivered(arrived); return null; }, x -> { });
        });
    }

    private void forget(UUID id) {
        world.forget(id);
        toForget.add(id);
    }

    private void reportSave() {
        Durable d = durable;
        List<UUID> forgotten = new ArrayList<>();
        for (UUID id : toForget) if (!d.ids.contains(id)) forgotten.add(id);
        if (busyReporting || (d.epoch == reportedEpoch && forgotten.isEmpty())) return;
        busyReporting = true;
        async(() -> {
            db.saved(d.epoch, d.ids);
            if (!forgotten.isEmpty()) db.forgot(forgotten);
            return null;
        }, x -> {
            busyReporting = false;
            reportedEpoch = d.epoch;
            world.acked(d.epoch);
            forgotten.forEach(toForget::remove);
        });
    }

    // ---- problems ----

    private void announceFrozen(String link, String reason) {
        frozenLinks = new HashMap<>(frozenLinks);
        frozenLinks.put(link, reason);
        listener.alert("Link " + link + " is frozen: " + reason);
    }

    private void freezeServer(String reason) {
        generation++;
        busyConnecting = false;
        status = Status.FROZEN;
        frozenReason = reason;
        listener.alert("All links on " + server + " are frozen: " + reason);
    }

    private void restart() {
        generation++;
        busyConnecting = busyPolling = busyReporting = false;
        sending.clear();
        status = Status.CONNECTING;
        frozenReason = null;
    }

    private void failed(Exception e) {
        if (e instanceof Ledger.FencedException) {
            freezeServer(e.getMessage());
            return;
        }
        boolean wasFrozen = status == Status.FROZEN;
        String reason = frozenReason;
        restart();
        if (wasFrozen) {
            status = Status.FROZEN;
            frozenReason = reason;
        }
        if (!outageLogged) listener.alert("The database can't be reached, so links are paused: " + e);
        outageLogged = true;
    }

    private <T> void async(DbCall<T> call, Consumer<T> then) {
        int asked = generation;
        dbThread.execute(() -> {
            T result;
            try {
                result = call.run();
            } catch (Exception e) {
                mainThread.execute(() -> { if (asked == generation) failed(e); });
                return;
            }
            mainThread.execute(() -> { if (asked == generation) then.accept(result); });
        });
    }
}
