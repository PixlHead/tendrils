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
        // Who has just stepped into a portal to someone else's home. The home lets nobody else in.
        """
        CREATE TABLE IF NOT EXISTS passes (
            guest CHAR(36) PRIMARY KEY,
            owner CHAR(36) NOT NULL,
            friend BOOLEAN NOT NULL,
            ends_at DATETIME NOT NULL
        )""",
        // The portal to each home that stands in the hub now. Charms for an older one are useless.
        """
        CREATE TABLE IF NOT EXISTS portals (
            owner CHAR(36) PRIMARY KEY,
            rift CHAR(36) NOT NULL
        )""",
        // Who is in someone else's home, or was when they logged out, and the portal they came through.
        """
        CREATE TABLE IF NOT EXISTS visits (
            guest CHAR(36) PRIMARY KEY,
            server VARCHAR(64) NOT NULL,
            owner CHAR(36) NOT NULL,
            friend BOOLEAN NOT NULL,
            rift CHAR(36) NULL,
            ended BOOLEAN NOT NULL DEFAULT FALSE
        )""",
        // What the hub's config says, for the homes.
        """
        CREATE TABLE IF NOT EXISTS hub_settings (
            name VARCHAR(64) PRIMARY KEY,
            value VARCHAR(255) NOT NULL
        )""",
        """
        CREATE TABLE IF NOT EXISTS players (
            id CHAR(36) PRIMARY KEY,
            name VARCHAR(16) NOT NULL,
            last_seen TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
            KEY by_name (name)
        )""",
        // What a player carries, and the server that has it now. See sync/SyncStore.
        """
        CREATE TABLE IF NOT EXISTS player_data (
            id CHAR(36) PRIMARY KEY,
            holder VARCHAR(64) NULL,
            stay CHAR(36) NULL,
            data LONGBLOB NULL,
            saved_at TIMESTAMP NULL,
            KEY by_holder (holder)
        )""",
        """
        CREATE TABLE IF NOT EXISTS heartbeats (
            server VARCHAR(64) PRIMARY KEY,
            seen_at DATETIME NOT NULL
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
