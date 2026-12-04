package library.management.system.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.URISyntaxException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/**
 * Singleton database connection manager.
 *
 * The connection settings are loaded from db.properties
 * instead of being hard-coded in Java.
 */
public final class DBConnection {

    private static DBConnection instance;

    private final String url;
    private final String user;
    private final String password;

    private DBConnection() {
        Properties properties = new Properties();

        try (InputStream input = openConfiguration()) {

            if (input == null) {
                throw new IllegalStateException(
                        "db.properties file was not found.");
            }

            properties.load(input);

            url = properties.getProperty("db.url");
            user = properties.getProperty("db.user");
            password = properties.getProperty("db.password");

            if (url == null || url.isBlank()
                    || user == null || user.isBlank()
                    || password == null || password.isBlank()
                    || "REPLACE_WITH_UNIQUE_PASSWORD".equals(password)) {
                throw new IllegalStateException(
                        "Database properties are incomplete.");
            }

        } catch (IOException e) {
            throw new IllegalStateException(
                    "Unable to load database configuration.", e);
        }
    }

    /** Loads secrets from an external file; never from the distributable JAR. */
    private InputStream openConfiguration() throws IOException {
        String configuredPath = System.getProperty("library.db.config");
        if (configuredPath != null && !configuredPath.isBlank()) {
            Path path = Path.of(configuredPath).toAbsolutePath().normalize();
            if (Files.isRegularFile(path)) {
                return Files.newInputStream(path);
            }
            throw new IOException("Configured database properties file was not found.");
        }

        Path workingDirectoryConfig = Path.of("db.properties").toAbsolutePath().normalize();
        if (Files.isRegularFile(workingDirectoryConfig)) {
            return Files.newInputStream(workingDirectoryConfig);
        }

        try {
            Path applicationLocation = Path.of(DBConnection.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            Path applicationDirectory = Files.isDirectory(applicationLocation)
                    ? applicationLocation : applicationLocation.getParent();
            if (applicationDirectory != null) {
                Path adjacentConfig = applicationDirectory.resolve("db.properties");
                if (Files.isRegularFile(adjacentConfig)) {
                    return Files.newInputStream(adjacentConfig);
                }
            }
        } catch (URISyntaxException | SecurityException ex) {
            throw new IOException("Unable to locate external database configuration.");
        }

        // Backward-compatible local development location; this file is excluded from artifacts.
        Path sourceConfig = Path.of("src", "db.properties").toAbsolutePath().normalize();
        if (Files.isRegularFile(sourceConfig)) {
            return Files.newInputStream(sourceConfig);
        }
        throw new IOException("External db.properties was not found.");
    }

    /**
     * Synchronized Singleton accessor.
     *
     * Synchronization prevents two threads from creating
     * separate DBConnection instances at the same time.
     */
    public static synchronized DBConnection getInstance() {
        if (instance == null) {
            instance = new DBConnection();
        }

        return instance;
    }

    /**
     * Creates a new JDBC connection.
     */
    public Connection getConnection() throws SQLException {
        // Explicit registration also works in servlet containers where the webapp
        // class loader is not discovered by DriverManager's service loader.
        try {
            Class.forName("com.mysql.cj.jdbc.Driver", true, DBConnection.class.getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new SQLException("MySQL Connector/J is unavailable.", "08001", exception);
        }
        return DriverManager.getConnection(
                url,
                user,
                password);
    }
}
