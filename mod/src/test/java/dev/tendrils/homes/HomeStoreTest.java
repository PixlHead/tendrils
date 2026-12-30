package dev.tendrils.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tendrils.db.Database;
import dev.tendrils.db.TestDatabase;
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
    void guests() throws Exception {
        homes.seen(STEVE, "Steve");
        assertFalse(homes.mayVisit(ALEX, STEVE));
        assertTrue(homes.mayVisit(ALEX, ALEX));

        homes.invite(ALEX, STEVE, 30);
        assertTrue(homes.mayVisit(ALEX, STEVE));
        assertFalse(homes.mayVisit(STEVE, ALEX), "an invitation only works one way");
        assertEquals(30, homes.guests(ALEX).values().iterator().next());
        homes.invite(ALEX, STEVE, 5);
        assertEquals(30, homes.guests(ALEX).values().iterator().next(), "a new invitation must not shorten the old one");

        homes.trust(ALEX, STEVE);
        homes.invite(ALEX, STEVE, 5);
        assertEquals(Map.of(new HomeStore.Player(STEVE, "Steve"), -1L), homes.guests(ALEX), "trust stays trust");

        assertTrue(homes.untrust(ALEX, STEVE));
        assertFalse(homes.untrust(ALEX, STEVE));
        assertFalse(homes.mayVisit(ALEX, STEVE));
    }

    @Test
    void invitationsEnd() throws Exception {
        homes.invite(ALEX, STEVE, 30);
        db.transaction(c -> {
            try (var s = c.createStatement()) {
                return s.executeUpdate("UPDATE guests SET ends_at = UTC_TIMESTAMP() - INTERVAL 1 SECOND");
            }
        });
        assertFalse(homes.mayVisit(ALEX, STEVE));
        assertTrue(homes.guests(ALEX).isEmpty());
    }
}
