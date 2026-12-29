package dev.tendrils.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Situations that can't be reconciled must freeze the link and tell the owner, never guess. */
class FreezeTest {
    private MemoryDatabase db = new MemoryDatabase();
    private final Simulation sim = new Simulation((s, i) -> new Switching(s, i).ledger(), (step, s) -> { });

    /** Lets a test swap the database for an older copy. */
    private final class Switching {
        final String server, instance;

        Switching(String server, String instance) {
            this.server = server;
            this.instance = instance;
        }

        Ledger ledger() {
            return (Ledger) java.lang.reflect.Proxy.newProxyInstance(Ledger.class.getClassLoader(),
                    new Class<?>[] {Ledger.class}, (p, method, args) -> {
                        try {
                            return method.invoke(db.connect(server, instance), args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }
    }

    private void run(int seconds, boolean save) {
        for (int i = 0; i < seconds; i++) sim.second(i, 100, 60, 20, save, save);
    }

    @Test
    void restoredWorldBackup() {
        run(5, true);
        WorldLedger.Snapshot backup = sim.home.disk;
        run(5, true);
        sim.home.disk = backup;
        sim.home.crash();
        run(3, true);
        assertEquals(TransferEngine.Status.FROZEN, sim.home.engine.status());
        assertTrue(sim.home.engine.frozenReason().contains("older than the database"), sim.home.engine.frozenReason());
        assertFalse(sim.home.alerts.isEmpty());

        sim.home.engine.acceptWorld();
        run(5, true);
        assertEquals(TransferEngine.Status.READY, sim.home.engine.status());
        sim.settle();
        assertTrue(db.isEmpty());
        long off = sim.imbalance();
        run(10, true);
        sim.settle();
        assertEquals(off, sim.imbalance(), "the books must stay level after the owner accepts");
    }

    @Test
    void acceptedWorldThenCrashBeforeSaving() {
        run(5, true);
        WorldLedger.Snapshot backup = sim.home.disk;
        run(5, true);
        sim.home.disk = backup;
        sim.home.crash();
        run(2, false);
        sim.home.engine.acceptWorld();
        run(2, false);
        sim.home.crash();
        run(3, false);
        assertEquals(TransferEngine.Status.READY, sim.home.engine.status(), "" + sim.home.alerts);
    }

    @Test
    void newWorldUnderAnOldName() {
        run(5, true);
        sim.home.disk = WorldLedger.Snapshot.EMPTY;
        sim.home.crash();
        run(2, true);
        assertEquals(TransferEngine.Status.FROZEN, sim.home.engine.status());
    }

    @Test
    void restoredDatabase() {
        run(5, true);
        MemoryDatabase backup = db.copy();
        run(5, true);
        db = backup;
        sim.hub.crash();
        sim.home.crash();
        long before = sim.hub.world.balance(Simulation.LINK);
        run(1, false);
        assertEquals(TransferEngine.Status.FROZEN, sim.hub.engine.status());
        assertEquals(TransferEngine.Status.FROZEN, sim.home.engine.status());
        assertTrue(sim.hub.world.balance(Simulation.LINK) <= before, "an old transfer was delivered again");
    }

    @Test
    void emptyDatabase() {
        run(5, true);
        db = new MemoryDatabase();
        sim.hub.crash();
        run(1, false);
        assertEquals(TransferEngine.Status.FROZEN, sim.hub.engine.status());
    }

    @Test
    void missingTransferFreezesOnlyThatLink() {
        run(5, false);
        sim.home.save();
        sim.runQueues();
        db.rows.clear();
        sim.home.crash();
        run(2, false);
        assertEquals(TransferEngine.Status.READY, sim.home.engine.status());
        assertTrue(db.frozen.containsKey(Simulation.LINK));
        assertFalse(sim.home.engine.send(Simulation.LINK, "hub", "energy", 1), "a frozen link must not send");
        assertTrue(sim.hub.alerts.stream().anyMatch(a -> a.contains("frozen")), "the other side must hear it too");

        sim.home.engine.resetLink(Simulation.LINK);
        run(3, true);
        assertTrue(db.frozen.isEmpty());
        sim.settle();
        long off = sim.imbalance();
        run(10, true);
        sim.settle();
        assertTrue(db.isEmpty());
        assertEquals(off, sim.imbalance());
    }

    @Test
    void secondProcessWithTheSameName() {
        run(3, true);
        TransferEngine old = sim.home.engine;
        var oldDb = sim.home.db;
        var oldMain = sim.home.main;
        sim.home.boot();
        run(1, true);
        old.tick();
        while (!oldDb.isEmpty() || !oldMain.isEmpty()) {
            if (!oldDb.isEmpty()) oldDb.poll().run();
            if (!oldMain.isEmpty()) oldMain.poll().run();
        }
        assertEquals(TransferEngine.Status.FROZEN, old.status());
        assertEquals(TransferEngine.Status.READY, sim.home.engine.status());
    }

    @Test
    void anUnhandledReplayFreezes() {
        WorldLedger world = new WorldLedger(WorldLedger.Snapshot.EMPTY, () -> { });
        Transfer t = new Transfer(java.util.UUID.randomUUID(), "item/x", "home-1", "hub", "iron", 1);
        Reconciler.Plan plan = Reconciler.plan("home-1", world,
                java.util.List.of(new Row(t, TransferState.DELIVERED, true, false)), java.util.Set.of());
        assertTrue(plan.retake.isEmpty());
        assertTrue(plan.freeze.containsKey("item/x"));
    }
}
