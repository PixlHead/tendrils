package dev.tendrils.sync;

import dev.tendrils.db.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * What every player carries, and which server has it now. Only one server can have it.
 * Every time on a server is a stay with its own ID, and only that stay can hand the items on.
 * Each call can be repeated after an error, when nobody knows whether it worked. Database thread only.
 */
public final class SyncStore {
    /**
     * @param heldBy the server that still has the player's things, or null if we have them now
     * @param data   null if nothing was ever saved for this player
     */
    public record Taken(String heldBy, byte[] data) {}

    private final Database db;
    private final String server;

    public SyncStore(Database db, String server) {
        this.db = db;
        this.server = server;
    }

    public Taken take(UUID player, UUID stay) throws Exception {
        return db.transaction(c -> {
            run(c, "INSERT IGNORE INTO player_data (id) VALUES (?)", player.toString());
            try (PreparedStatement s = c.prepareStatement("SELECT holder, stay, data FROM player_data WHERE id = ? FOR UPDATE")) {
                s.setString(1, player.toString());
                try (ResultSet r = s.executeQuery()) {
                    if (!r.next()) throw new SQLException("the row of " + player + " is gone");
                    String holder = r.getString(1);
                    if (holder != null && !stay.toString().equals(r.getString(2))) return new Taken(holder, null);
                    Taken taken = new Taken(null, r.getBytes(3));
                    run(c, "UPDATE player_data SET holder = ?, stay = ? WHERE id = ?", server, stay.toString(), player.toString());
                    return taken;
                }
            }
        });
    }

    /** Saves what the player carries and lets the next server have it, in one step. False if this stay had lost it. */
    public boolean handOn(UUID player, UUID stay, byte[] data) throws Exception {
        return db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE player_data SET holder = NULL, data = ?, saved_at = CURRENT_TIMESTAMP WHERE id = ? AND stay = ? AND holder = ?")) {
                s.setBytes(1, data);
                s.setString(2, player.toString());
                s.setString(3, stay.toString());
                s.setString(4, server);
                return s.executeUpdate() == 1 || alreadyFree(c, player, stay);
            }
        });
    }

    /** Ends a stay without changing what was saved before it. */
    public boolean giveBack(UUID player, UUID stay) throws Exception {
        return db.transaction(c -> run(c, "UPDATE player_data SET holder = NULL WHERE id = ? AND stay = ? AND holder = ?",
                player.toString(), stay.toString(), server) == 1 || alreadyFree(c, player, stay));
    }

    /** True if an earlier try worked, and only its answer got lost. */
    private static boolean alreadyFree(Connection c, UUID player, UUID stay) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM player_data WHERE id = ? AND stay = ? AND holder IS NULL")) {
            s.setString(1, player.toString());
            s.setString(2, stay.toString());
            try (ResultSet r = s.executeQuery()) {
                return r.next();
            }
        }
    }

    /** The players whose things this server has, each with the stay. */
    public Map<UUID, UUID> held() throws Exception {
        return db.transaction(c -> {
            Map<UUID, UUID> held = new LinkedHashMap<>();
            try (PreparedStatement s = c.prepareStatement("SELECT id, stay FROM player_data WHERE holder = ?")) {
                s.setString(1, server);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) held.put(UUID.fromString(r.getString(1)), UUID.fromString(r.getString(2)));
                }
            }
            return held;
        });
    }

    /** Takes a player's things away from a server that won't come back. Returns its name, or null if nobody had them. */
    public String unlock(UUID player) throws Exception {
        return db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT holder FROM player_data WHERE id = ? FOR UPDATE")) {
                s.setString(1, player.toString());
                try (ResultSet r = s.executeQuery()) {
                    if (!r.next() || r.getString(1) == null) return null;
                    // A new stay, so that the old server can't overwrite anything if it does come back.
                    run(c, "UPDATE player_data SET holder = NULL, stay = ? WHERE id = ?", UUID.randomUUID().toString(), player.toString());
                    return r.getString(1);
                }
            }
        });
    }

    /** This server is running. */
    public void alive() throws Exception {
        db.transaction(c -> run(c, "REPLACE INTO heartbeats (server, seen_at) VALUES (?, UTC_TIMESTAMP())", server));
    }

    public void stopping() throws Exception {
        db.transaction(c -> run(c, "DELETE FROM heartbeats WHERE server = ?", server));
    }

    public boolean isAlive(String other, int seconds) throws Exception {
        return db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT 1 FROM heartbeats WHERE server = ? AND seen_at > UTC_TIMESTAMP() - INTERVAL ? SECOND")) {
                s.setString(1, other);
                s.setInt(2, seconds);
                try (ResultSet r = s.executeQuery()) {
                    return r.next();
                }
            }
        });
    }

    private static int run(Connection c, String sql, String... values) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) s.setString(i + 1, values[i]);
            return s.executeUpdate();
        }
    }
}
