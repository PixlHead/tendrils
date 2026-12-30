package dev.tendrils.transfer;

import java.util.ArrayDeque;
import java.util.Deque;

/** A home and a hub with the real engine and a database in memory. For testing what uses transfers. */
public final class TwoServers {
    private static final TransferEngine.Listener QUIET = new TransferEngine.Listener() {
        @Override
        public void info(String message) { }

        @Override
        public void alert(String message) {
            throw new AssertionError(message);
        }
    };

    private final MemoryDatabase db = new MemoryDatabase();
    private final Deque<Runnable> tasks = new ArrayDeque<>();
    private final WorldLedger homeWorld = new WorldLedger(WorldLedger.Snapshot.EMPTY, () -> { });
    private final WorldLedger hubWorld = new WorldLedger(WorldLedger.Snapshot.EMPTY, () -> { });
    public Endpoint homeEndpoint, hubEndpoint;
    private final TransferEngine home = new TransferEngine("home-1", homeWorld, db.connect("home-1", "a"),
            tasks::add, tasks::add, link -> homeEndpoint, QUIET);
    private final TransferEngine hub = new TransferEngine("hub", hubWorld, db.connect("hub", "b"),
            tasks::add, tasks::add, link -> hubEndpoint, QUIET);

    public WorldLedger homeWorld() {
        return homeWorld;
    }

    public WorldLedger hubWorld() {
        return hubWorld;
    }

    public TransferEngine home() {
        return home;
    }

    /** Both servers tick, and everything they asked for is done. */
    public void second() {
        home.tick();
        run();
        hub.tick();
        run();
        home.tick();
        run();
    }

    private void run() {
        while (!tasks.isEmpty()) tasks.poll().run();
    }
}
