package com.example.dbstream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Random;

public class App {
    private static final Logger log = LoggerFactory.getLogger(App.class);
    private static final String DB_PATH = "data/sample.db";
    private static final int SEED_ROWS = 1000; // change to a larger number to simulate heavier loads

    public static void main(String[] args) {
        try {
            Path dbFile = Path.of(DB_PATH);
            Files.createDirectories(dbFile.getParent());

            try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + DB_PATH)) {
                conn.setAutoCommit(false);
                createSchemaIfNeeded(conn);
                seedIfEmpty(conn);
                conn.commit();

                streamAllRows(conn);
            }
        } catch (Exception e) {
            log.error("Unexpected error", e);
        }
    }

    private static void createSchemaIfNeeded(Connection conn) throws SQLException {
        String ddl = "CREATE TABLE IF NOT EXISTS users (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL," +
                "email TEXT NOT NULL," +
                "created_at INTEGER NOT NULL" +
                ")";
        try (Statement stmt = conn.createStatement()) {
            stmt.execute(ddl);
        }
    }

    private static void seedIfEmpty(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM users")) {
            if (rs.next() && rs.getInt(1) > 0) {
                log.info("DB already has data; skip seeding");
                return;
            }
        }

        log.info("Seeding {} rows (adjust SEED_ROWS if you want more)", SEED_ROWS);
        String insertSql = "INSERT INTO users(name, email, created_at) VALUES (?,?,?)";
        Random random = new Random(42);
        try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
            for (int i = 0; i < SEED_ROWS; i++) {
                ps.setString(1, "User " + i);
                ps.setString(2, "user" + i + "@example.com");
                long epochSeconds = LocalDateTime.now().minusDays(random.nextInt(365))
                        .toEpochSecond(ZoneOffset.UTC);
                ps.setLong(3, epochSeconds);
                ps.addBatch();

                if (i % 200 == 0) { // commit in small batches to keep memory low
                    ps.executeBatch();
                    conn.commit();
                }
            }
            ps.executeBatch();
        }
    }

    private static void streamAllRows(Connection conn) throws SQLException {
        String sql = "SELECT id, name, email, created_at FROM users ORDER BY id";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            // fetch size is a hint; SQLite will still deliver rows lazily through the ResultSet
            ps.setFetchSize(500);
            try (ResultSet rs = ps.executeQuery()) {
                long count = 0;
                while (rs.next()) {
                    // Process each row as it comes off the wire; don't collect into a list
                    int id = rs.getInt("id");
                    String name = rs.getString("name");
                    String email = rs.getString("email");
                    long createdAt = rs.getLong("created_at");

                    if (count < 5) { // only log the first few to avoid noisy output
                        log.info("Row {} -> {} / {} / {}", id, name, email,
                                LocalDateTime.ofInstant(Instant.ofEpochSecond(createdAt), ZoneOffset.UTC));
                    }
                    count++;
                }
                log.info("Total rows streamed: {}", count);
            }
        }
    }
}
