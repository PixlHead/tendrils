package dev.tendrils.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tendrils.db.Database;
import dev.tendrils.db.TestDatabase;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HomeStoreTest {
    private static final UUID ALEX = new UUID(1, 1), STEVE = new UUID(2, 2);
    private Database db;
    private HomeStore homes;

    @BeforeEach
    void open() throws Exception {
        db = TestDatabase.open();
        TestDatabase.clear(db);
        homes = new HomeStore(db);
    }

    @AfterEach
    void close() {
        if (db != null) db.close();
    }

    @Test
    void oneHomePerPlayerAndOneOwnerPerHome() throws Exception {
        homes.seen(ALEX, "Alex");
        homes.assign("home-1", ALEX);
        homes.assign("home-1", ALEX);
        assertThrows(IllegalStateException.class, () -> homes.assign("home-1", STEVE));
        assertThrows(IllegalStateException.class, () -> homes.assign("home-2", ALEX));
        assertEquals(Optional.of(ALEX), homes.ownerOf("home-1"));
        assertEquals(Optional.of("home-1"), homes.homeOf(ALEX));
        assertEquals(Map.of("home-1", "Alex"), homes.all());
        homes.release("home-1");
        assertEquals(Optional.empty(), homes.ownerOf("home-1"));
        homes.assign("home-1", STEVE);
    }

    @Test
    void findsPlayersByName() throws Exception {
        homes.seen(ALEX, "Alex");
        assertEquals("Alex", homes.find("aLEX").orElseThrow().name());
        homes.seen(ALEX, "Alexa");
        assertEquals(Optional.empty(), homes.find("Alex"));
        assertEquals(ALEX, homes.find("Alexa").orElseThrow().id());
    }

    @Test
    void passes() throws Exception {
        assertEquals(Optional.empty(), homes.pass(STEVE, ALEX));
        homes.givePass(STEVE, ALEX, false);
        assertEquals(Optional.of(false), homes.pass(STEVE, ALEX));
        assertEquals(Optional.empty(), homes.pass(ALEX, STEVE), "a pass only works one way");
        homes.givePass(STEVE, ALEX, true);
        assertEquals(Optional.of(true), homes.pass(STEVE, ALEX), "the newest pass counts");
        homes.givePass(STEVE, STEVE, false);
        assertEquals(Optional.empty(), homes.pass(STEVE, ALEX), "only the last portal counts");

        update("UPDATE passes SET ends_at = UTC_TIMESTAMP() - INTERVAL 1 SECOND");
        assertEquals(Optional.empty(), homes.pass(STEVE, STEVE), "passes end");
    }

    @Test
    void knowsWhoIsOnline() throws Exception {
        assertFalse(homes.seenWithin(ALEX, 60), "never been here");
        homes.seen(ALEX, "Alex");
        homes.seen(STEVE, "Steve");
        assertTrue(homes.seenWithin(ALEX, 60));
        update("UPDATE players SET last_seen = CURRENT_TIMESTAMP - INTERVAL 90 SECOND");
        assertFalse(homes.seenWithin(ALEX, 60));
        assertTrue(homes.seenWithin(ALEX, 120));
        homes.online(List.of(ALEX));
        assertTrue(homes.seenWithin(ALEX, 60));
        assertFalse(homes.seenWithin(STEVE, 60));
        assertEquals(Optional.of("Alex"), homes.nameOf(ALEX));
    }

    private void update(String sql) throws Exception {
        db.transaction(c -> {
            try (var s = c.createStatement()) {
                return s.executeUpdate(sql);
            }
        });
    }
}
