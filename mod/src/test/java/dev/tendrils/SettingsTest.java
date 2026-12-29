package dev.tendrils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SettingsTest {
    private final Map<String, String> env = new HashMap<>(Map.of("TENDRILS_SERVER", "hub", "TENDRILS_PACK_VERSION", "8.8",
            "TENDRILS_DB_URL", "jdbc:mariadb://db/tendrils", "TENDRILS_DB_USER", "u", "TENDRILS_DB_PASSWORD", "hunter2"));

    @Test
    void theNameDecidesTheRole() {
        assertEquals(Settings.Role.HUB, Settings.read(env).role());
        env.put("TENDRILS_SERVER", "home-1");
        assertEquals(Settings.Role.HOME, Settings.read(env).role());
    }

    @Test
    void anythingMissingStopsTheServer() {
        for (String key : env.keySet().toArray(String[]::new)) {
            Map<String, String> without = new HashMap<>(env);
            without.remove(key);
            assertThrows(Settings.Invalid.class, () -> Settings.read(without), key);
        }
    }

    @Test
    void thePasswordStaysOutOfLogs() {
        assertFalse(Settings.read(env).toString().contains("hunter2"));
    }
}
