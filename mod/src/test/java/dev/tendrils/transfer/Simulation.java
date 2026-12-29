package dev.tendrils.transfer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Two servers running the real engine, on a simulated disk. Everything that can happen is
 * one numbered step, so a test can stop a server before any of them.
 */
final class Simulation {
    static final String LINK = "power/alex";
    static final String MADE = "made", USED = "used";
    static final long CAPACITY = 1_000;

    enum Fault { NONE, BEFORE_COMMIT, AFTER_COMMIT }

    /** Called before every step. It may crash servers. */
    interface Script {
        void before(int step, Simulation sim);

        default Fault fault(int dbCall) {
            return Fault.NONE;
        }
    }

    final class Node implements TransferEngine.Listener {
        final String name;
        WorldLedger.Snapshot disk = WorldLedger.Snapshot.EMPTY;
        WorldLedger world;
        TransferEngine engine;
        Deque<Runnable> db, main, io;
        List<String> alerts = new ArrayList<>();
        int crashes;

        Node(String name) {
            this.name = name;
            boot();
        }

        /** Also what a crash is: everything not on disk is gone. */
        void boot() {
            db = new ArrayDeque<>();
            main = new ArrayDeque<>();
            io = new ArrayDeque<>();
            WorldLedger w = new WorldLedger(disk, () -> { });
            world = w;
            Ledger ledger = connect.apply(name, name + "#" + instances++);
            Deque<Runnable> d = db, m = main;
            engine = new TransferEngine(name, w, faulty(ledger), d::add, m::add,
                    link -> link.equals(LINK) ? new BalanceEndpoint(w, () -> CAPACITY) : null, this);
        }

        void crash() {
            crashes++;
            boot();
        }

        void save() {
            WorldLedger.Snapshot s = world.nextSave();
            TransferEngine e = engine;
            Deque<Runnable> m = main;
            io.add(() -> {
                disk = s;
                m.add(() -> e.savedToDisk(s));
            });
        }

        @Override
        public void info(String message) { }

        @Override
        public void alert(String message) {
            alerts.add(message);
        }
    }

    private final BiFunction<String, String, Ledger> connect;
    private final Script script;
    private int instances;
    private int dbCalls;
    private boolean calm;
    int steps;
    final Node home, hub;

    Simulation(BiFunction<String, String, Ledger> connect, Script script) {
        this.connect = connect;
        this.script = script;
        home = new Node("home-1");
        hub = new Node("hub");
    }

    void step(Runnable action) {
        script.before(steps++, this);
        action.run();
    }

    void runQueues() {
        boolean any = true;
        while (any) {
            any = false;
            for (Node n : List.of(home, hub)) {
                // Look the queue up inside the step: a crash just before it replaces the queues.
                if (!n.db.isEmpty()) { any = true; step(() -> run(n.db)); }
                if (!n.main.isEmpty()) { any = true; step(() -> run(n.main)); }
                if (!n.io.isEmpty()) { any = true; step(() -> run(n.io)); }
            }
        }
    }

    private static void run(Deque<Runnable> queue) {
        Runnable r = queue.poll();
        if (r != null) r.run();
    }

    /** One second in the game: power is made at home, sent, and used in the hub. */
    void second(int number, long made, long sent, long used, boolean saveHome, boolean saveHub) {
        step(() -> { home.world.add(LINK, made); home.world.add(MADE, made); });
        step(() -> home.engine.send(LINK, "hub", "energy", sent));
        step(() -> home.engine.tick());
        step(() -> hub.engine.tick());
        step(() -> {
            long use = Math.max(0, Math.min(used, hub.world.balance(LINK)));
            hub.world.add(LINK, -use);
            hub.world.add(USED, use);
        });
        if (saveHome) step(() -> home.save());
        if (saveHub) step(() -> hub.save());
        runQueues();
    }

    /** Lets everything finish: no new transfers, crashes or faults. */
    void settle() {
        calm = true;
        for (int i = 0; i < 12; i++) {
            home.engine.tick();
            hub.engine.tick();
            drain();
            // Make room, so that nothing waits for a full buffer.
            long use = Math.max(0, hub.world.balance(LINK));
            hub.world.add(LINK, -use);
            hub.world.add(USED, use);
            home.save();
            hub.save();
            drain();
        }
        calm = false;
    }

    private void drain() {
        for (Node n : List.of(home, hub, home, hub, home, hub)) {
            while (!n.db.isEmpty() || !n.main.isEmpty() || !n.io.isEmpty()) {
                run(n.db);
                run(n.main);
                run(n.io);
            }
        }
    }

    /** Zero if nothing was lost or duplicated. Positive means something was duplicated. */
    long imbalance() {
        return home.world.balance(LINK) + hub.world.balance(LINK) + hub.world.balance(USED) - home.world.balance(MADE);
    }

    private Ledger faulty(Ledger real) {
        return (Ledger) java.lang.reflect.Proxy.newProxyInstance(Ledger.class.getClassLoader(),
                new Class<?>[] {Ledger.class}, (proxy, method, args) -> {
                    Fault fault = calm ? Fault.NONE : script.fault(dbCalls++);
                    if (fault == Fault.BEFORE_COMMIT) throw new java.io.IOException("simulated: connection refused");
                    Object result;
                    try {
                        result = method.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                    if (fault == Fault.AFTER_COMMIT) throw new java.io.IOException("simulated: connection lost");
                    return result;
                });
    }
}
