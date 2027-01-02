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
    private static final UUID ALEX = new UUID(1, 1), STEVE = new UUID(2, 2), RIFT = new UUID(3, 3), OTHER = new UUID(4, 4);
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
        homes.givePass(STEVE, ALEX, false, RIFT);
        assertEquals(Optional.of(false), homes.pass(STEVE, ALEX));
        assertEquals(Optional.empty(), homes.pass(ALEX, STEVE), "a pass only works one way");
        homes.givePass(STEVE, ALEX, true, RIFT);
        assertEquals(Optional.of(true), homes.pass(STEVE, ALEX), "the newest pass counts");
        homes.givePass(STEVE, STEVE, false, RIFT);
        assertEquals(Optional.empty(), homes.pass(STEVE, ALEX), "only the last portal counts");

        update("UPDATE passes SET ends_at = UTC_TIMESTAMP() - INTERVAL 1 SECOND");
        assertEquals(Optional.empty(), homes.pass(STEVE, STEVE), "passes end");
    }

    private boolean charmWorks() throws Exception {
        HomeStore.Visit visit = homes.visit(STEVE, "home-1").orElseThrow();
        assertTrue(visit.friend());
        return visit.charmWorks();
    }

    @Test
    void remembersVisits() throws Exception {
        assertEquals(Optional.empty(), homes.visit(STEVE, "home-1"));
        homes.givePass(STEVE, ALEX, false, RIFT);
        assertEquals(Optional.empty(), homes.visit(STEVE, "home-1"), "a pass alone is no visit");
        homes.visiting(STEVE, "home-1", ALEX, false);
        assertFalse(homes.visit(STEVE, "home-1").orElseThrow().friend());
        assertEquals(ALEX, homes.visit(STEVE, "home-1").orElseThrow().owner());
        assertEquals(Optional.empty(), homes.visit(STEVE, "home-2"), "only where they were");
        assertEquals(Optional.empty(), homes.visit(ALEX, "home-1"), "only for them");

        homes.givePass(STEVE, ALEX, true, RIFT);
        assertEquals(Optional.empty(), homes.visit(STEVE, "home-1"), "whoever steps into a portal again starts there");
        homes.visiting(STEVE, "home-1", ALEX, true);
        assertTrue(charmWorks());
        homes.visitOver(STEVE);
        assertEquals(Optional.empty(), homes.visit(STEVE, "home-1"));
        assertEquals(Optional.empty(), homes.pass(STEVE, ALEX), "the pass can't bring them back either");
    }

    @Test
    void charmsOnlyWorkForThePortalThatIsThere() throws Exception {
        homes.givePass(STEVE, ALEX, true, RIFT);
        homes.visiting(STEVE, "home-1", ALEX, true);
        homes.closed(ALEX, OTHER);
        assertTrue(charmWorks(), "another portal was broken");
        homes.closed(ALEX, RIFT);
        assertFalse(charmWorks(), "the portal is gone");
        homes.opened(ALEX, OTHER);
        assertFalse(charmWorks(), "there's a new one");
        homes.portals(Map.of(ALEX, RIFT, STEVE, OTHER));
        assertTrue(charmWorks(), "the hub's world went back to before that");
        homes.portals(Map.of());
        assertFalse(charmWorks());
        homes.visiting(STEVE, "home-1", ALEX, true);
        assertFalse(charmWorks(), "it was broken while they were on their way");
    }

    private boolean ended(UUID guest) throws Exception {
        return homes.visit(guest, "home-1").orElseThrow().ended();
    }

    @Test
    void aRaidEndsForGoodWhenTheOwnerIsGone() throws Exception {
        homes.seen(ALEX, "Alex");
        homes.visiting(STEVE, "home-1", ALEX, false);
        homes.visiting(OTHER, "home-1", ALEX, true);
        homes.endRaids("home-1", 300);
        assertFalse(ended(STEVE), "the owner is online");
        update("UPDATE players SET last_seen = CURRENT_TIMESTAMP - INTERVAL 301 SECOND");
        homes.endRaids("home-2", 300);
        assertFalse(ended(STEVE), "that's another home");
        homes.endRaids("home-1", 300);
        assertTrue(ended(STEVE));
        assertFalse(ended(OTHER), "a friend can stay");
        homes.online(List.of(ALEX));
        homes.endRaids("home-1", 300);
        assertTrue(ended(STEVE), "also when the owner is back");
        homes.visiting(STEVE, "home-1", ALEX, false);
        assertFalse(ended(STEVE), "a new raid");
    }

    @Test
    void homesKnowWhetherRaidsAreOn() throws Exception {
        assertFalse(homes.raidsOn(), "the hub hasn't said anything yet");
        homes.raids(true);
        assertTrue(homes.raidsOn());
        homes.raids(false);
        assertFalse(homes.raidsOn());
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
