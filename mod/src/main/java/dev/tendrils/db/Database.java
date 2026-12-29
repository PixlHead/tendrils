package dev.tendrils.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransactionRollbackException;
import java.util.Properties;
import org.mariadb.jdbc.Driver;

/**
 * One connection to MariaDB, opened when it's needed and thrown away after any error.
 * Not thread safe: use it from the database thread only.
 */
public final class Database implements AutoCloseable {
    public interface Work<T> {
        T run(Connection c) throws Exception;
    }

    private final String url;
    private final Properties login = new Properties();
    private Connection connection;

    public Database(String url, String user, String password) {
        this.url = url;
        login.setProperty("user", user);
        login.setProperty("password", password);
        login.setProperty("connectTimeout", "5000");
        login.setProperty("socketTimeout", "15000");
        login.setProperty("tcpKeepAlive", "true");
    }

    /** Runs the work in one transaction. It may run more than once if the database reports a deadlock. */
    public <T> T transaction(Work<T> work) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                Connection c = connection();
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLTransactionRollbackException e) {
                rollback();
                if (attempt == 5) throw e;
            } catch (SQLException e) {
                close();
                throw e;
            } catch (Exception e) {
                rollback();
                throw e;
            }
        }
    }

    private Connection connection() throws SQLException {
        if (connection == null) {
            // Not DriverManager: it can't see drivers that are packed inside a mod.
            Connection c = new Driver().connect(url, login);
            if (c == null) throw new SQLException("not a MariaDB address: " + url);
            c.setAutoCommit(false);
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            try {
                Schema.create(c);
            } catch (SQLException e) {
                c.close();
                throw e;
            }
            connection = c;
        }
        return connection;
    }

    private void rollback() {
        try {
            if (connection != null) connection.rollback();
        } catch (SQLException e) {
            close();
        }
    }

    @Override
    public void close() {
        Connection c = connection;
        connection = null;
        try {
            if (c != null) c.close();
        } catch (SQLException ignored) {
            // It's being thrown away.
        }
    }
}
