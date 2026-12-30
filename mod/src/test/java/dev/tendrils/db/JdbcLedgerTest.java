package dev.tendrils.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tendrils.transfer.Ledger;
import dev.tendrils.transfer.LedgerContract;
import dev.tendrils.transfer.Transfer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The same crash tests, against a real MariaDB. */
class JdbcLedgerTest {
    private final Map<String, Database> connections = new HashMap<>();
    private Database admin;

    @BeforeEach
    void open() throws Exception {
        admin = TestDatabase.open();
        TestDatabase.clear(admin);
    }

    @AfterEach
    void close() {
        connections.values().forEach(Database::close);
        if (admin != null) admin.close();
    }

    private Ledger connect(String server, String instance) {
        return new JdbcLedger(connections.computeIfAbsent(server, s -> {
            try {
                return TestDatabase.open();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }), server, instance);
    }

    private void empty() throws Exception {
        assertEquals(0, TestDatabase.count(admin, "transfers"), "transfers never finished");
        assertEquals(0, TestDatabase.count(admin, "frozen_links"));
    }

    @Test
    void oneCrashAtEveryStep() throws Exception {
        int runs = LedgerContract.oneCrashAtEveryStep(this::connect, () -> TestDatabase.clear(admin), this::empty);
        assertTrue(runs > 300, "only " + runs);
    }

    @Test
    void randomCrashes() throws Exception {
        LedgerContract.random(this::connect, () -> TestDatabase.clear(admin), this::empty, 60);
    }

    @Test
    void anOldProcessIsLockedOut() throws Exception {
        Ledger old = connect("home-1", "old"), young = connect("home-1", "new");
        old.open(true);
        young.open(true);
        Transfer t = new Transfer(UUID.randomUUID(), "power/x", "home-1", "hub", "energy", 5);
        assertThrows(Ledger.FencedException.class, () -> old.prepare(t));
        assertThrows(Ledger.FencedException.class, () -> old.open(false));
        young.prepare(t);
        assertEquals(5L, young.poll().inTransit().get("power/x"));
    }

    @Test
    void manyServersAtOnce() throws Exception {
        List<Thread> threads = new ArrayList<>();
        List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());
        connect("hub", "h").open(true);
        for (int n = 1; n <= 6; n++) {
            String home = "home-" + n;
            Ledger ledger = connect(home, "i");
            threads.add(new Thread(() -> {
                try {
                    ledger.open(true);
                    for (int i = 0; i < 100; i++) {
                        Transfer t = new Transfer(UUID.randomUUID(), "power/" + home, home, "hub", "energy", 1);
                        ledger.prepare(t);
                        ledger.taken(List.of(t.id()));
                        ledger.saved(i, List.of(t.id()));
                    }
                } catch (Throwable e) {
                    errors.add(e);
                }
            }));
        }
        threads.forEach(Thread::start);
        Ledger hub = connect("hub", "h");
        int arrived = 0;
        long end = System.currentTimeMillis() + 60_000;
        while (arrived < 600 && errors.isEmpty() && System.currentTimeMillis() < end) {
            List<UUID> ids = hub.poll().incoming().stream().map(Transfer::id).toList();
            hub.delivered(ids);
            hub.saved(arrived, ids);
            arrived += ids.size();
        }
        for (Thread t : threads) t.join();
        assertEquals(List.of(), errors);
        assertEquals(600, arrived);
    }
}
