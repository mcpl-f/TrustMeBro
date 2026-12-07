package me.fulcanelly.trust.me.bro.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jdbi.v3.core.HandleCallback;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.JdbiException;
import org.jdbi.v3.core.statement.SqlLogger;
import org.jdbi.v3.core.statement.StatementContext;

public final class SqliteJdbi {

    private static final Logger LOGGER = Logger.getLogger("TrustMeBro");

    private final Connection connection;
    private final Jdbi jdbi;

    public SqliteJdbi(Connection connection) {
        this.connection = connection;
        this.jdbi = Jdbi.create(connection);
        this.jdbi.setSqlLogger(new SqlLogger() {
            @Override
            public void logException(StatementContext statement, SQLException exception) {
                LOGGER.log(Level.SEVERE, "SQL execution failed:\n" + statement.getRawSql(), exception);
            }
        });
    }

    /**
     * Runs a callback while holding the monitor for this shared connection.
     * This serializes access through this wrapper but does not start a SQL
     * transaction; read-modify-write sequences must stay in one callback, and
     * cross-connection atomicity requires an explicit transaction.
     */
    public <T> T withHandle(HandleCallback<T, SQLException> callback) throws SQLException {
        synchronized (connection) {
            try {
                return jdbi.withHandle(callback);
            } catch (JdbiException exception) {
                if (exception.getCause() instanceof SQLException sqlException) {
                    throw sqlException;
                }
                throw exception;
            }
        }
    }
}
