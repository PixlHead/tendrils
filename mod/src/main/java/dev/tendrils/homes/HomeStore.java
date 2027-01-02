package dev.tendrils.homes;

import dev.tendrils.db.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/** Which player owns which home, and the names of known players. Database thread only. */
public final class HomeStore {
    public record Player(UUID id, String name) {}

    /**
     * Someone who was in another player's home when they logged out.
     *
     * @param friend     they came with a charm
     * @param charmWorks the portal it belongs to is still there
     * @param ended      it was a raid, and that's over
     */
    public record Visit(UUID owner, boolean friend, boolean charmWorks, boolean ended) {}

    private final Database db;

    public HomeStore(Database db) {
        this.db = db;
    }

    /** Gives a home to a player. A home has one owner, and a player has one home. */
    public void assign(String server, UUID owner) throws Exception {
        db.transaction(c -> {
            Optional<String> other = first(c, "SELECT server FROM homes WHERE owner = ?", owner.toString());
            if (other.isPresent() && !other.get().equals(server)) {
                throw new IllegalStateException("that player already owns " + other.get());
            }
            Optional<String> current = first(c, "SELECT owner FROM homes WHERE server = ?", server);
            if (current.isPresent() && !current.get().equals(owner.toString())) {
                throw new IllegalStateException(server + " already belongs to someone else. Run 'release' first");
            }
            run(c, "INSERT IGNORE INTO homes (server, owner) VALUES (?, ?)", server, owner.toString());
            return null;
        });
    }

    /** Takes a home away from its owner. The world isn't touched. */
    public void release(String server) throws Exception {
        db.transaction(c -> {
            run(c, "DELETE FROM homes WHERE server = ?", server);
            return null;
        });
    }

    public Optional<UUID> ownerOf(String server) throws Exception {
        return db.transaction(c -> first(c, "SELECT owner FROM homes WHERE server = ?", server)).map(UUID::fromString);
    }

    public Optional<String> homeOf(UUID owner) throws Exception {
        return db.transaction(c -> first(c, "SELECT server FROM homes WHERE owner = ?", owner.toString()));
    }

    public List<UUID> owners() throws Exception {
        return db.transaction(c -> {
            List<UUID> owners = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement("SELECT owner FROM homes"); ResultSet r = s.executeQuery()) {
                while (r.next()) owners.add(UUID.fromString(r.getString(1)));
            }
            return owners;
        });
    }

    /** Home names, each with its owner's name. */
    public Map<String, String> all() throws Exception {
        return db.transaction(c -> {
            Map<String, String> homes = new TreeMap<>();
            try (PreparedStatement s = c.prepareStatement("SELECT h.server, COALESCE(p.name, h.owner) FROM homes h "
                    + "LEFT JOIN players p ON p.id = h.owner"); ResultSet r = s.executeQuery()) {
                while (r.next()) homes.put(r.getString(1), r.getString(2));
            }
            return homes;
        });
    }

    /** Lets someone into an owner's home. It lasts a minute: they're already in the portal. */
    public void givePass(UUID guest, UUID owner, boolean friend, UUID rift) throws Exception {
        db.transaction(c -> {
            run(c, "REPLACE INTO portals (owner, rift) VALUES (?, ?)", owner.toString(), rift.toString());
            run(c, "DELETE FROM visits WHERE guest = ?", guest.toString());      // this is a new one
            // The database's clock, because every server has to agree on it.
            run(c, "REPLACE INTO passes (guest, owner, friend, ends_at) VALUES (?, ?, ?, UTC_TIMESTAMP() + INTERVAL 1 MINUTE)",
                    guest.toString(), owner.toString(), friend ? "1" : "0");
            return null;
        });
    }

    /** Nothing without a pass. Otherwise whether the guest comes as a friend. */
    public Optional<Boolean> pass(UUID guest, UUID owner) throws Exception {
        return db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT friend FROM passes WHERE guest = ? AND owner = ? AND ends_at > UTC_TIMESTAMP()")) {
                s.setString(1, guest.toString());
                s.setString(2, owner.toString());
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? Optional.of(r.getBoolean(1)) : Optional.empty();
                }
            }
        });
    }

    // ---- visits, and what a home has to know to let someone back in ----

    /** A portal in the hub was opened. */
    public void opened(UUID owner, UUID rift) throws Exception {
        db.transaction(c -> run(c, "REPLACE INTO portals (owner, rift) VALUES (?, ?)", owner.toString(), rift.toString()));
    }

    /** A portal in the hub was broken. */
    public void closed(UUID owner, UUID rift) throws Exception {
        db.transaction(c -> run(c, "DELETE FROM portals WHERE owner = ? AND rift = ?", owner.toString(), rift.toString()));
    }

    /** All portals in the hub. After a crash, its world may be older than the database. */
    public void portals(Map<UUID, UUID> riftsByOwner) throws Exception {
        db.transaction(c -> {
            run(c, "DELETE FROM portals");
            for (var e : riftsByOwner.entrySet()) {
                run(c, "INSERT INTO portals (owner, rift) VALUES (?, ?)", e.getKey().toString(), e.getValue().toString());
            }
            return null;
        });
    }

    /** Someone has come into an owner's home, through the portal that's there now. */
    public void visiting(UUID guest, String server, UUID owner, boolean friend) throws Exception {
        db.transaction(c -> run(c, "REPLACE INTO visits (guest, server, owner, friend, rift) "
                        + "VALUES (?, ?, ?, ?, (SELECT rift FROM portals WHERE owner = ?))",
                guest.toString(), server, owner.toString(), friend ? "1" : "0", owner.toString()));
    }

    /** They've left for good, and need the portal to come back. */
    public void visitOver(UUID guest) throws Exception {
        db.transaction(c -> {
            run(c, "DELETE FROM visits WHERE guest = ?", guest.toString());
            run(c, "DELETE FROM passes WHERE guest = ?", guest.toString());
            return null;
        });
    }

    /**
     * Ends this home's raids if its owner hasn't been online for so many seconds. That's for good: whoever logged out
     * in one can't wait inside until the owner is back.
     */
    public void endRaids(String server, int seconds) throws Exception {
        db.transaction(c -> run(c, "UPDATE visits v SET ended = TRUE WHERE server = ? AND NOT friend AND NOT ended AND NOT EXISTS "
                + "(SELECT 1 FROM players p WHERE p.id = v.owner AND p.last_seen > CURRENT_TIMESTAMP - INTERVAL ? SECOND)",
                server, String.valueOf(seconds)));
    }

    public Optional<Visit> visit(UUID guest, String server) throws Exception {
        return db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT v.owner, v.friend, p.owner IS NOT NULL, v.ended FROM visits v "
                    + "LEFT JOIN portals p ON p.owner = v.owner AND p.rift = v.rift WHERE v.guest = ? AND v.server = ?")) {
                s.setString(1, guest.toString());
                s.setString(2, server);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? Optional.of(new Visit(UUID.fromString(r.getString(1)), r.getBoolean(2), r.getBoolean(3), r.getBoolean(4)))
                            : Optional.empty();
                }
            }
        });
    }

    /** The hub says whether raids are on. */
    public void raids(boolean on) throws Exception {
        db.transaction(c -> run(c, "REPLACE INTO hub_settings (name, value) VALUES ('raids', ?)", on ? "on" : "off"));
    }

    public boolean raidsOn() throws Exception {
        return db.transaction(c -> first(c, "SELECT value FROM hub_settings WHERE name = ?", "raids")).equals(Optional.of("on"));
    }

    // ---- players ----

    /** These players are online now. Every server says this every few seconds. */
    public void online(Collection<UUID> players) throws Exception {
        db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement("UPDATE players SET last_seen = CURRENT_TIMESTAMP WHERE id = ?")) {
                for (UUID id : players) {
                    s.setString(1, id.toString());
                    s.addBatch();
                }
                s.executeBatch();
            }
            return null;
        });
    }

    /** True if the player was online on any server in the last so many seconds. */
    public boolean seenWithin(UUID id, int seconds) throws Exception {
        return db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT 1 FROM players WHERE id = ? AND last_seen > CURRENT_TIMESTAMP - INTERVAL ? SECOND")) {
                s.setString(1, id.toString());
                s.setInt(2, seconds);
                try (ResultSet r = s.executeQuery()) {
                    return r.next();
                }
            }
        });
    }

    /** The latest name of a player who has joined before. */
    public Optional<String> nameOf(UUID id) throws Exception {
        return db.transaction(c -> first(c, "SELECT name FROM players WHERE id = ?", id.toString()));
    }

    public void seen(UUID id, String name) throws Exception {
        db.transaction(c -> {
            run(c, "INSERT INTO players (id, name) VALUES (?, ?) ON DUPLICATE KEY UPDATE "
                    + "name = VALUES(name), last_seen = CURRENT_TIMESTAMP", id.toString(), name);
            return null;
        });
    }

    /** Finds someone who has joined before. Names can change hands, so the latest one wins. */
    public Optional<Player> find(String name) throws Exception {
        return db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT id, name FROM players WHERE name = ? ORDER BY last_seen DESC LIMIT 1")) {
                s.setString(1, name);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? Optional.of(new Player(UUID.fromString(r.getString(1)), r.getString(2)))
                            : Optional.empty();
                }
            }
        });
    }

    private static Optional<String> first(Connection c, String sql, String value) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, value);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? Optional.of(r.getString(1)) : Optional.empty();
            }
        }
    }

    private static int run(Connection c, String sql, String... values) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) s.setString(i + 1, values[i]);
            return s.executeUpdate();
        }
    }
}
