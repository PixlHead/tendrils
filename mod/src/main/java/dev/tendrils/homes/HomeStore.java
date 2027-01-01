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
    public void givePass(UUID guest, UUID owner, boolean friend) throws Exception {
        db.transaction(c -> {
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

    private static void run(Connection c, String sql, String... values) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) s.setString(i + 1, values[i]);
            s.executeUpdate();
        }
    }
}
