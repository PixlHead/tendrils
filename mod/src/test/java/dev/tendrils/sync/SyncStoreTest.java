package dev.tendrils.sync;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tendrils.db.Database;
import dev.tendrils.db.TestDatabase;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SyncStoreTest {
    private final UUID alex = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
    private Database db, db2;
    private SyncStore hub, home;

    @BeforeEach
    void open() throws Exception {
        db = TestDatabase.open();
        db2 = TestDatabase.open();
        TestDatabase.clear(db);
        hub = new SyncStore(db, "hub");
        home = new SyncStore(db2, "home-1");
    }

    @AfterEach
    void close() {
        if (db != null) db.close();
        if (db2 != null) db2.close();
    }

    @Test
    void onlyOneServerHasAPlayersThings() throws Exception {
        assertNull(hub.take(alex, first).heldBy());
        assertEquals("hub", home.take(alex, second).heldBy());
        assertTrue(hub.handOn(alex, first, new byte[] {1, 2}));
        SyncStore.Taken taken = home.take(alex, second);
        assertNull(taken.heldBy());
        assertArrayEquals(new byte[] {1, 2}, taken.data());
        assertEquals(Map.of(alex, second), home.held());
        assertEquals(Map.of(), hub.held());
    }

    @Test
    void everythingCanBeRepeated() throws Exception {
        hub.take(alex, first);
        assertNull(hub.take(alex, first).heldBy());
        assertTrue(hub.handOn(alex, first, new byte[] {1}));
        assertTrue(hub.handOn(alex, first, new byte[] {1}));
        home.take(alex, second);
        assertTrue(home.giveBack(alex, second));
        assertTrue(home.giveBack(alex, second));
        assertArrayEquals(new byte[] {1}, hub.take(alex, UUID.randomUUID()).data());
    }

    @Test
    void anOldStayCannotOverwriteANewOne() throws Exception {
        hub.take(alex, first);
        hub.handOn(alex, first, new byte[] {1});
        home.take(alex, second);
        assertFalse(hub.handOn(alex, first, new byte[] {9}));
        assertFalse(hub.giveBack(alex, first));
        home.giveBack(alex, second);
        assertFalse(hub.handOn(alex, first, new byte[] {9}));
        assertArrayEquals(new byte[] {1}, home.take(alex, UUID.randomUUID()).data());
        // Not even on the same server.
        assertEquals("home-1", home.take(alex, second).heldBy());
    }

    @Test
    void anUnlockedStayIsOver() throws Exception {
        assertNull(hub.unlock(alex));
        hub.take(alex, first);
        assertEquals("hub", home.unlock(alex));
        assertFalse(hub.handOn(alex, first, new byte[] {9}));
        assertNull(home.take(alex, second).heldBy());
    }

    @Test
    void twoServersAtOnce() throws Exception {
        try (var threads = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 100; i++) {
                UUID player = UUID.randomUUID();
                Callable<SyncStore.Taken> a = () -> hub.take(player, first), b = () -> home.take(player, second);
                var both = threads.invokeAll(java.util.List.of(a, b));
                int got = 0;
                for (var f : both) if (f.get().heldBy() == null) got++;
                assertEquals(1, got);
            }
        }
    }

    @Test
    void knowsWhoIsRunning() throws Exception {
        assertFalse(hub.isAlive("home-1", 30));
        home.alive();
        assertTrue(hub.isAlive("home-1", 30));
        home.stopping();
        assertFalse(hub.isAlive("home-1", 30));
    }
}
