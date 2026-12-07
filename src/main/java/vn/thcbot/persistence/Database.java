package vn.thcbot.persistence;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

/**
 * Manages the SQLite connection pool (HikariCP) and schema migrations.
 */
public final class Database implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Database.class);
    private static final List<String> MIGRATIONS = List.of("V1__init.sql", "V2__ban_notify_channel.sql");

    private final HikariDataSource dataSource;

    public Database(String databasePath) {
        if (!":memory:".equals(databasePath) && !databasePath.startsWith("file::memory:")) {
            Path path = Path.of(databasePath).toAbsolutePath();
            Path parent = path.getParent();
            if (parent != null) {
                try {
                    Files.createDirectories(parent);
                } catch (IOException e) {
                    throw new IllegalStateException("Không thể tạo thư mục database: " + parent, e);
                }
            }
        }

        HikariConfig config = new HikariConfig();
        config.setPoolName("thcbot-sqlite");
        config.setJdbcUrl("jdbc:sqlite:" + databasePath);
        // SQLite supports a single concurrent writer; keep pool at 1 to avoid SQLITE_BUSY contention
        config.setMaximumPoolSize(1);
        config.setConnectionInitSql("PRAGMA journal_mode=WAL; PRAGMA busy_timeout=5000; PRAGMA foreign_keys=ON;");
        this.dataSource = new HikariDataSource(config);

        migrate();
    }

    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    private void migrate() {
        try (Connection conn = getConnection(); Statement st = conn.createStatement()) {
            st.execute("""
                    CREATE TABLE IF NOT EXISTS schema_migrations (
                        version TEXT PRIMARY KEY,
                        applied_at TEXT NOT NULL
                    )
                    """);
            for (String migration : MIGRATIONS) {
                if (isApplied(conn, migration)) {
                    continue;
                }
                String sql = loadSql("/db/migration/" + migration);
                conn.setAutoCommit(false);
                try (Statement migSt = conn.createStatement()) {
                    for (String stmt : sql.split(";")) {
                        String trimmed = stmt.trim();
                        if (!trimmed.isEmpty()) {
                            migSt.execute(trimmed);
                        }
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO schema_migrations (version, applied_at) VALUES (?, ?)")) {
                        ps.setString(1, migration);
                        ps.setString(2, Instant.now().toString());
                        ps.executeUpdate();
                    }
                    conn.commit();
                    log.info("Đã chạy migration {}", migration);
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(true);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Lỗi khởi tạo/migration database SQLite", e);
        }
    }

    private boolean isApplied(Connection conn, String version) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM schema_migrations WHERE version = ?")) {
            ps.setString(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private String loadSql(String resourcePath) {
        try (InputStream is = Database.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                throw new IllegalStateException("Không tìm thấy file migration: " + resourcePath);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Không đọc được migration: " + resourcePath, e);
        }
    }

    @Override
    public void close() {
        dataSource.close();
    }
}
