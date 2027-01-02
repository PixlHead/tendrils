package dev.tendrils.db;

import org.junit.jupiter.api.Assumptions;

/** The real MariaDB that ci/unit.py starts. Without it, these tests are skipped. */
public final class TestDatabase {
    private TestDatabase() {}

    public static Database open() throws Exception {
        String url = System.getenv("TENDRILS_TEST_DB");
        Assumptions.assumeTrue(url != null, "needs MariaDB: run ci/unit.py");
        return new Database(url, "tendrils", System.getenv("TENDRILS_TEST_DB_PASSWORD"));
    }

    public static void clear(Database db) throws Exception {
        db.transaction(c -> {
            try (var s = c.createStatement()) {
                for (String table : new String[] {"transfers", "servers", "frozen_links", "homes", "passes", "portals", "visits", "hub_settings", "players", "player_data", "heartbeats"}) {
                    s.execute("DELETE FROM " + table);
                }
            }
            return null;
        });
    }

    static long count(Database db, String table) throws Exception {
        return db.transaction(c -> {
            try (var s = c.createStatement(); var r = s.executeQuery("SELECT COUNT(*) FROM " + table)) {
                r.next();
                return r.getLong(1);
            }
        });
    }
}
