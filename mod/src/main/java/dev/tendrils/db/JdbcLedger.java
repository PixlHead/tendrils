package dev.tendrils.db;

import dev.tendrils.transfer.Ledger;
import dev.tendrils.transfer.Row;
import dev.tendrils.transfer.Transfer;
import dev.tendrils.transfer.TransferState;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The transfer ledger in MariaDB. */
public final class JdbcLedger implements Ledger {
    private static final String COLUMNS = "id, link, source, dest, resource, amount, state, source_saved, dest_saved";

    private final Database db;
    private final String server;
    private final String instance;

    /** @param instance unique for every start of the server */
    public JdbcLedger(Database db, String server, String instance) {
        this.db = db;
        this.server = server;
        this.instance = instance;
    }

    private interface Work<T> {
        T run(Connection c) throws Exception;
    }

    private interface Action {
        void run(Connection c) throws Exception;
    }

    private <T> T query(Work<T> work) throws Exception {
        return db.transaction(c -> {
            check(c);
            return work.run(c);
        });
    }

    private void change(Action action) throws Exception {
        query(c -> {
            action.run(c);
            return null;
        });
    }

    /** Also locks the row, so a new process can't take the name halfway through a transaction. */
    private long check(Connection c) throws Exception {
        try (PreparedStatement s = c.prepareStatement("SELECT instance, saved_epoch FROM servers WHERE name = ? FOR UPDATE")) {
            s.setString(1, server);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next() || !r.getString(1).equals(instance)) {
                    throw new FencedException("another process is running as '" + server + "'");
                }
                return r.getLong(2);
            }
        }
    }

    @Override
    public Opening open(boolean claim) throws Exception {
        return db.transaction(c -> {
            if (claim) {
                update(c, "INSERT INTO servers (name, instance) VALUES (?, ?) "
                        + "ON DUPLICATE KEY UPDATE instance = VALUES(instance)", server, instance);
            }
            long epoch = check(c);
            return new Opening(epoch,
                    rows(c, "SELECT " + COLUMNS + " FROM transfers WHERE source = ? OR dest = ?", server, server),
                    frozen(c));
        });
    }

    @Override
    public Poll poll() throws Exception {
        return query(c -> {
            List<Transfer> incoming = new ArrayList<>();
            for (Row row : rows(c, "SELECT " + COLUMNS + " FROM transfers WHERE dest = ? AND state = 1 "
                    + "ORDER BY created_at", server)) {
                incoming.add(row.transfer());
            }
            List<Row> finished = rows(c, "SELECT " + COLUMNS + " FROM transfers WHERE source = ? AND state = 3 "
                    + "AND NOT source_forgot UNION ALL SELECT " + COLUMNS
                    + " FROM transfers WHERE dest = ? AND state = 3 AND NOT dest_forgot", server, server);
            Map<String, Long> inTransit = new HashMap<>();
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT link, SUM(amount) FROM transfers WHERE source = ? AND state < 2 GROUP BY link")) {
                s.setString(1, server);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) inTransit.put(r.getString(1), r.getLong(2));
                }
            }
            return new Poll(incoming, finished, inTransit, frozen(c));
        });
    }

    @Override
    public void prepare(Transfer t) throws Exception {
        change(c -> update(c, "INSERT IGNORE INTO transfers (id, link, source, dest, resource, amount) "
                + "VALUES (?, ?, ?, ?, ?, ?)", t.id(), t.link(), t.source(), t.dest(), t.resource(), t.amount()));
    }

    @Override
    public void cancel(Collection<UUID> ids) throws Exception {
        change(c -> each(c, "DELETE FROM transfers WHERE id = ? AND state = 0", ids));
    }

    @Override
    public void taken(Collection<UUID> ids) throws Exception {
        change(c -> each(c, "UPDATE transfers SET state = 1 WHERE id = ? AND state = 0", ids));
    }

    @Override
    public void delivered(Collection<UUID> ids) throws Exception {
        change(c -> each(c, "UPDATE transfers SET state = IF(source_saved AND dest_saved, 3, 2) "
                + "WHERE id = ? AND state = 1", ids));
    }

    @Override
    public void saved(long epoch, Collection<UUID> ids) throws Exception {
        change(c -> {
            update(c, "UPDATE servers SET saved_epoch = ? WHERE name = ?", epoch, server);
            // MariaDB sets columns from left to right, so state sees the new values.
            String name = server;               // checked in Settings: letters, digits and dashes
            each(c, "UPDATE transfers SET source_saved = source_saved OR source = '" + name + "', "
                    + "dest_saved = dest_saved OR dest = '" + name + "', "
                    + "state = IF(state = 2 AND source_saved AND dest_saved, 3, state) WHERE id = ?", ids);
        });
    }

    @Override
    public void forgot(Collection<UUID> ids) throws Exception {
        change(c -> {
            each(c, "UPDATE transfers SET source_forgot = source_forgot OR source = '" + server + "', "
                    + "dest_forgot = dest_forgot OR dest = '" + server + "' WHERE id = ? AND state = 3", ids);
            each(c, "DELETE FROM transfers WHERE id = ? AND state = 3 AND source_forgot AND dest_forgot", ids);
        });
    }

    @Override
    public void freeze(String link, String reason) throws Exception {
        change(c -> update(c, "INSERT IGNORE INTO frozen_links (link, reason) VALUES (?, ?)", link, reason));
    }

    @Override
    public void reset(String link) throws Exception {
        change(c -> {
            update(c, "UPDATE transfers SET state = 3 WHERE link = ?", link);
            update(c, "DELETE FROM frozen_links WHERE link = ?", link);
        });
    }

    @Override
    public void acceptWorld(long epoch) throws Exception {
        change(c -> update(c, "UPDATE servers SET saved_epoch = ? WHERE name = ?", epoch, server));
    }

    // ---- helpers ----

    private static void update(Connection c, String sql, Object... values) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) s.setObject(i + 1, plain(values[i]));
            s.executeUpdate();
        }
    }

    private static void each(Connection c, String sql, Collection<UUID> ids) throws SQLException {
        if (ids.isEmpty()) return;
        try (PreparedStatement s = c.prepareStatement(sql)) {
            // Always in the same order, so that two servers can't deadlock.
            for (String id : ids.stream().map(UUID::toString).sorted().toList()) {
                s.setString(1, id);
                s.addBatch();
            }
            s.executeBatch();
        }
    }

    private static Object plain(Object value) {
        return value instanceof UUID ? value.toString() : value;
    }

    private static List<Row> rows(Connection c, String sql, String... values) throws SQLException {
        List<Row> rows = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) s.setString(i + 1, values[i]);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    rows.add(new Row(new Transfer(UUID.fromString(r.getString(1)), r.getString(2), r.getString(3),
                            r.getString(4), r.getString(5), r.getLong(6)),
                            TransferState.values()[r.getInt(7)], r.getBoolean(8), r.getBoolean(9)));
                }
            }
        }
        return rows;
    }

    private static Map<String, String> frozen(Connection c) throws SQLException {
        Map<String, String> frozen = new HashMap<>();
        try (PreparedStatement s = c.prepareStatement("SELECT link, reason FROM frozen_links");
                ResultSet r = s.executeQuery()) {
            while (r.next()) frozen.put(r.getString(1), r.getString(2));
        }
        return frozen;
    }
}
