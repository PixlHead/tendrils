package dev.tendrils.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VersionsTest {
    private final Versions server = new Versions("8.8", "0.1.0");

    @Test
    void sameVersionsMayJoin() {
        assertEquals(Optional.empty(), server.refuse(new Versions("8.8", "0.1.0")));
        assertEquals(Optional.empty(), server.refuse(new Versions("v8.8 ", "0.1.0")));
        assertEquals(Optional.empty(), server.refuse(Versions.decode(server.encode())));
    }

    @Test
    void messagesShowBothVersionsAndTheFix() {
        String pack = server.refuse(new Versions("8.7", "0.1.0")).orElseThrow();
        assertTrue(pack.contains("you have 8.7, the server has 8.8"), pack);
        assertTrue(pack.contains("Install ATM10 8.8"), pack);
        String mod = server.refuse(new Versions("8.8", "0.0.9")).orElseThrow();
        assertTrue(mod.contains("you have 0.0.9, the server has 0.1.0"), mod);
        assertTrue(mod.contains("tendrils.jar 0.1.0"), mod);
        String none = server.refuse(null).orElseThrow();
        assertTrue(none.contains("Tendrils:  you have none"), none);
        String unknown = server.refuse(new Versions("", "0.1.0")).orElseThrow();
        assertTrue(unknown.contains("Better Compatibility Checker"), unknown);
    }

    @Test
    void readsWhatTheCheckerReads(@TempDir Path config) throws Exception {
        assertEquals("", Versions.readPack(config));
        String toml = "#General settings\n[general]\n\t#The version of the modpack\n\tmodpackVersion = \"%s\"\n\tuseMetadata = %s\n";
        Files.writeString(config.resolve("bcc-common.toml"), toml.formatted("8.8", false));
        assertEquals("8.8", Versions.readPack(config));
        Files.writeString(config.resolve("bcc-common.toml"), toml.formatted("CHANGE_ME", false));
        assertEquals("", Versions.readPack(config));

        Files.writeString(config.resolve("metadata.json"), "{\"name\": \"ATM10\", \"version\": {\"id\": 1, \"name\": \"8.7\"}}");
        assertEquals("", Versions.readPack(config), "metadata.json only counts if it's switched on");
        Files.writeString(config.resolve("bcc-common.toml"), toml.formatted("8.8", true));
        assertEquals("8.7", Versions.readPack(config));
        Files.writeString(config.resolve("metadata.json"), "broken");
        assertEquals("", Versions.readPack(config));
    }
}
