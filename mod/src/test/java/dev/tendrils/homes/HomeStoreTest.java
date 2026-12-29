package dev.tendrils.homes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
}
