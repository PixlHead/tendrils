package dev.tendrils.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** The tables. Safe to run every time, from every server at once. */
final class Schema {
    private static final String[] TABLES = {
        """
        CREATE TABLE IF NOT EXISTS servers (
            name VARCHAR(64) PRIMARY KEY,
            instance CHAR(36) NOT NULL,
            saved_epoch BIGINT NOT NULL DEFAULT 0
        )""",
        """
        CREATE TABLE IF NOT EXISTS homes (
            server VARCHAR(64) PRIMARY KEY,
            owner CHAR(36) NOT NULL UNIQUE
        )""",
        // Who may enter an owner's home. Without an end it's trust, with one it's an invitation.
        """
        CREATE TABLE IF NOT EXISTS guests (
            owner CHAR(36) NOT NULL,
            guest CHAR(36) NOT NULL,
            ends_at DATETIME NULL,
            PRIMARY KEY (owner, guest)
        )""",
        // Who has opened a portal to their home. Before that, nobody can visit it either.
        """
        CREATE TABLE IF NOT EXISTS portals (
            owner CHAR(36) PRIMARY KEY,
            opened_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
        )""",
        """
        CREATE TABLE IF NOT EXISTS players (
            id CHAR(36) PRIMARY KEY,
            name VARCHAR(16) NOT NULL,
            last_seen TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
            KEY by_name (name)
        )""",
        """
        CREATE TABLE IF NOT EXISTS frozen_links (
            link VARCHAR(128) PRIMARY KEY,
            reason TEXT NOT NULL,
            frozen_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
        )""",
        // state: 0 PREPARED, 1 TAKEN, 2 DELIVERED, 3 DONE
        """
        CREATE TABLE IF NOT EXISTS transfers (
            id CHAR(36) PRIMARY KEY,
            link VARCHAR(128) NOT NULL,
            source VARCHAR(64) NOT NULL,
            dest VARCHAR(64) NOT NULL,
            resource VARCHAR(255) NOT NULL,
            amount BIGINT NOT NULL,
            state TINYINT NOT NULL DEFAULT 0,
            source_saved BOOLEAN NOT NULL DEFAULT FALSE,
            dest_saved BOOLEAN NOT NULL DEFAULT FALSE,
            source_forgot BOOLEAN NOT NULL DEFAULT FALSE,
            dest_forgot BOOLEAN NOT NULL DEFAULT FALSE,
            created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
            KEY by_source (source, state),
            KEY by_dest (dest, state),
            KEY by_link (link)
        )""",
    };

    private Schema() {}

    static void create(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            for (String table : TABLES) {
                s.execute(table + " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
            }
        }
        c.commit();
    }
}
