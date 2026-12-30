package dev.tendrils.homes;

import dev.tendrils.db.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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

    /** Safe to repeat. */
    public void openedPortal(UUID owner) throws Exception {
        db.transaction(c -> {
            run(c, "INSERT IGNORE INTO portals (owner) VALUES (?)", owner.toString());
            return null;
        });
    }

    public boolean hasPortal(UUID owner) throws Exception {
        return db.transaction(c -> first(c, "SELECT owner FROM portals WHERE owner = ?", owner.toString())).isPresent();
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

    /** Lets someone in for good. */
    public void trust(UUID owner, UUID guest) throws Exception {
        db.transaction(c -> {
            run(c, "INSERT INTO guests (owner, guest, ends_at) VALUES (?, ?, NULL) ON DUPLICATE KEY UPDATE ends_at = NULL",
                    owner.toString(), guest.toString());
            return null;
        });
    }

    /** Lets someone in for a while. Doesn't shorten what they already have. */
    public void invite(UUID owner, UUID guest, int minutes) throws Exception {
        db.transaction(c -> {
            // The database's clock, because every server has to agree on it.
            run(c, "INSERT INTO guests (owner, guest, ends_at) VALUES (?, ?, UTC_TIMESTAMP() + INTERVAL ? MINUTE) "
                    + "ON DUPLICATE KEY UPDATE ends_at = IF(ends_at IS NULL, NULL, GREATEST(ends_at, VALUES(ends_at)))",
                    owner.toString(), guest.toString(), Integer.toString(minutes));
            return null;
        });
    }

    /** Takes back trust or an invitation. False if there was none. */
    public boolean untrust(UUID owner, UUID guest) throws Exception {
        return db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement("DELETE FROM guests WHERE owner = ? AND guest = ?")) {
                s.setString(1, owner.toString());
                s.setString(2, guest.toString());
                return s.executeUpdate() > 0;
            }
        });
    }

    /** Everyone who may enter now, with the minutes they have left, or -1 for trusted players. */
    public Map<Player, Long> guests(UUID owner) throws Exception {
        return db.transaction(c -> {
            run(c, "DELETE FROM guests WHERE owner = ? AND ends_at <= UTC_TIMESTAMP()", owner.toString());
            Map<Player, Long> guests = new LinkedHashMap<>();
            try (PreparedStatement s = c.prepareStatement("SELECT g.guest, COALESCE(p.name, g.guest), "
                    + "IF(g.ends_at IS NULL, -1, CEIL(TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(), g.ends_at) / 60)) "
                    + "FROM guests g LEFT JOIN players p ON p.id = g.guest WHERE g.owner = ? ORDER BY 2")) {
                s.setString(1, owner.toString());
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) guests.put(new Player(UUID.fromString(r.getString(1)), r.getString(2)), r.getLong(3));
                }
            }
            return guests;
        });
    }

    public boolean mayVisit(UUID owner, UUID guest) throws Exception {
        return owner.equals(guest) || db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM guests WHERE owner = ? AND guest = ? "
                    + "AND (ends_at IS NULL OR ends_at > UTC_TIMESTAMP())")) {
                s.setString(1, owner.toString());
                s.setString(2, guest.toString());
                try (ResultSet r = s.executeQuery()) {
                    return r.next();
                }
            }
        });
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
