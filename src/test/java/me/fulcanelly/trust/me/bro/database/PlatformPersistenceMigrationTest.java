package me.fulcanelly.trust.me.bro.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Verifies that pre-platform databases retain their data and get the right platform on legacy rows. */
class PlatformPersistenceMigrationTest {

    private Connection connection;

    @BeforeEach
    void openDatabase() throws Exception {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        try (var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE schema_migrations (
                      version INTEGER PRIMARY KEY,
                      applied_at INTEGER NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE trust_edges (
                      owner_mc_name TEXT NOT NULL,
                      trusted_mc_name TEXT NOT NULL,
                      created_at INTEGER NOT NULL,
                      created_by_telegram_user_id INTEGER,
                      PRIMARY KEY (owner_mc_name, trusted_mc_name)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE reports (
                      id INTEGER PRIMARY KEY AUTOINCREMENT,
                      reported_by_mc_name TEXT NOT NULL,
                      reported_by_telegram_user_id INTEGER,
                      interactor_player TEXT NOT NULL,
                      owner TEXT NOT NULL,
                      created_at INTEGER NOT NULL,
                      UNIQUE (interactor_player, owner)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE sent_notifications (
                      id INTEGER PRIMARY KEY AUTOINCREMENT,
                      sent_type TEXT NOT NULL,
                      interactor_player TEXT NOT NULL,
                      telegram_chat_id INTEGER,
                      telegram_message_id INTEGER,
                      created_at INTEGER NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE telegram_callbacks (
                      token TEXT PRIMARY KEY,
                      action TEXT NOT NULL,
                      interactor_player TEXT NOT NULL,
                      created_at INTEGER NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    INSERT INTO trust_edges VALUES ('Alice', 'Bob', 10, 101)
                    """);
            statement.executeUpdate("""
                    INSERT INTO reports (reported_by_mc_name, reported_by_telegram_user_id,
                      interactor_player, owner, created_at)
                    VALUES ('Alice', 102, 'Griefer', 'Alice', 11)
                    """);
            statement.executeUpdate("""
                    INSERT INTO sent_notifications (sent_type, interactor_player, telegram_chat_id,
                      telegram_message_id, created_at)
                    VALUES ('tg', 'Griefer', 103, 104, 12)
                    """);
            // written by /ttrust and /treport of an owner without a linked Telegram account
            statement.executeUpdate("""
                    INSERT INTO trust_edges VALUES ('Carol', 'Bob', 14, NULL)
                    """);
            statement.executeUpdate("""
                    INSERT INTO reports (reported_by_mc_name, reported_by_telegram_user_id,
                      interactor_player, owner, created_at)
                    VALUES ('Carol', NULL, 'Griefer', 'Carol', 15)
                    """);
            statement.executeUpdate("""
                    INSERT INTO telegram_callbacks VALUES ('token', 'trust', 'Griefer', 13)
                    """);
            statement.executeUpdate("""
                    INSERT INTO schema_migrations(version, applied_at)
                    VALUES (0, 1), (1, 1), (2, 1), (3, 1), (4, 1)
                    """);
        }
    }

    @AfterEach
    void closeDatabase() throws Exception {
        connection.close();
    }

    /*
     * Existing rows retain their identifiers while gaining their original platform.
     *
     *   legacy schema -> migration 05 -> neutral columns
     *        row with a user id    -> platform = tg
     *        row without a user id -> platform = minecraft
     */
    @Test
    void migratesLegacyTelegramReferencesWithoutLosingData() throws Exception {
        MigrationRunner migrations = new MigrationRunner(connection);
        migrations.migrate();
        migrations.migrate();

        try (var statement = connection.createStatement()) {
            try (var rows = statement.executeQuery("""
                    SELECT created_by_platform, created_by_platform_user_id
                    FROM trust_edges WHERE owner_mc_name = 'Alice'
                    """)) {
                rows.next();
                assertEquals("tg", rows.getString("created_by_platform"));
                assertEquals(101L, rows.getLong("created_by_platform_user_id"));
            }

            try (var rows = statement.executeQuery("""
                    SELECT reported_by_platform, reported_by_platform_user_id
                    FROM reports WHERE owner = 'Alice'
                    """)) {
                rows.next();
                assertEquals("tg", rows.getString("reported_by_platform"));
                assertEquals(102L, rows.getLong("reported_by_platform_user_id"));
            }

            try (var rows = statement.executeQuery("""
                    SELECT platform, platform_chat_id, platform_message_id
                    FROM sent_notifications WHERE interactor_player = 'Griefer'
                    """)) {
                rows.next();
                assertEquals("tg", rows.getString("platform"));
                assertEquals(103L, rows.getLong("platform_chat_id"));
                assertEquals(104L, rows.getLong("platform_message_id"));
            }

            try (var rows = statement.executeQuery("""
                    SELECT platform, action FROM platform_callbacks WHERE token = 'token'
                    """)) {
                rows.next();
                assertEquals("tg", rows.getString("platform"));
                assertEquals("trust", rows.getString("action"));
            }
        }
    }

    @Test
    void rowsWithoutTelegramIdAreMarkedAsMinecraft() throws Exception {
        new MigrationRunner(connection).migrate();

        assertEquals("minecraft", queryString(
                "SELECT created_by_platform FROM trust_edges WHERE owner_mc_name = 'Carol'"));
        assertEquals("minecraft", queryString(
                "SELECT reported_by_platform FROM reports WHERE owner = 'Carol'"));
    }

    /*
     *   migration 05 fails on a late statement -> nothing applied, version 5 not recorded
     *   cause removed, next start             -> migration 05 applies
     */
    @Test
    void failedMigrationLeavesDatabaseUntouchedAndCanBeRetried() throws Exception {
        try (var statement = connection.createStatement()) {
            // takes the name the migration renames telegram_callbacks to
            statement.executeUpdate("CREATE TABLE platform_callbacks (blocker INTEGER)");
        }

        assertThrows(SQLException.class, () -> new MigrationRunner(connection).migrate());

        assertEquals("101", queryString(
                "SELECT created_by_telegram_user_id FROM trust_edges WHERE owner_mc_name = 'Alice'"));
        assertEquals("0", queryString("SELECT COUNT(*) FROM schema_migrations WHERE version = 5"));

        try (var statement = connection.createStatement()) {
            statement.executeUpdate("DROP TABLE platform_callbacks");
        }
        new MigrationRunner(connection).migrate();

        assertEquals("101", queryString(
                "SELECT created_by_platform_user_id FROM trust_edges WHERE owner_mc_name = 'Alice'"));
    }

    private String queryString(String sql) throws SQLException {
        try (var statement = connection.createStatement();
                var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        }
    }
}
