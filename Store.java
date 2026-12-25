package dev.anticheat.core;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** All database work runs on one thread. Works with SQLite and MySQL. */
public final class Store implements AutoCloseable {
    private final ExecutorService thread = Executors.newSingleThreadExecutor();
    private final String url, user, password;
    private final Consumer<String> log;
    private Connection connection;

    public Store(String url, String user, String password, Consumer<String> log) throws SQLException {
        this.url = url;
        this.user = user;
        this.password = password;
        this.log = log;
        try (Statement s = connection().createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS detections (uuid VARCHAR(36), name VARCHAR(32), platform VARCHAR(10),"
                    + " category VARCHAR(20), check_name VARCHAR(32), vl DOUBLE, confidence INT, severity VARCHAR(10),"
                    + " evidence TEXT, ping INT, tps DOUBLE, world VARCHAR(64), x DOUBLE, y DOUBLE, z DOUBLE,"
                    + " state TEXT, time BIGINT)");
            s.execute("CREATE TABLE IF NOT EXISTS actions (uuid VARCHAR(36), actor VARCHAR(32), action VARCHAR(20),"
                    + " detail TEXT, time BIGINT)");
        }
    }

    private Connection connection() throws SQLException {
        if (connection == null || !connection.isValid(2)) connection = DriverManager.getConnection(url, user, password);
        return connection;
    }

    private void write(String sql, Object... values) {
        thread.execute(() -> {
            try (PreparedStatement p = connection().prepareStatement(sql)) {
                for (int i = 0; i < values.length; i++) p.setObject(i + 1, values[i]);
                p.executeUpdate();
            } catch (SQLException e) {
                log.accept("Database write failed: " + e.getMessage());
            }
        });
    }

    public void save(Detection d) {
        write("INSERT INTO detections VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", d.uuid().toString(), d.player(),
                d.platform().name(), d.category(), d.check(), d.vl(), d.confidence(), d.severity().name(),
                d.evidence(), d.ping(), d.tps(), d.world(), d.x(), d.y(), d.z(), d.state(), d.time());
    }

    public void action(UUID target, String actor, String action, String detail) {
        write("INSERT INTO actions VALUES (?,?,?,?,?)", target.toString(), actor, action, detail,
                System.currentTimeMillis());
    }

    public CompletableFuture<List<Detection>> history(UUID id, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            try (PreparedStatement p = connection().prepareStatement(
                    "SELECT * FROM detections WHERE uuid=? ORDER BY time DESC LIMIT ?")) {
                p.setString(1, id.toString());
                p.setInt(2, limit);
                List<Detection> out = new ArrayList<>();
                try (ResultSet r = p.executeQuery()) {
                    while (r.next()) out.add(new Detection(id, r.getString("name"),
                            Platform.valueOf(r.getString("platform")), r.getString("category"),
                            r.getString("check_name"), r.getDouble("vl"), r.getInt("confidence"),
                            Severity.valueOf(r.getString("severity")), r.getString("evidence"), r.getInt("ping"),
                            r.getDouble("tps"), r.getString("world"), r.getDouble("x"), r.getDouble("y"),
                            r.getDouble("z"), r.getString("state"), r.getLong("time")));
                }
                return out;
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, thread);
    }

    @Override public void close() {
        thread.shutdown();
        try {
            thread.awaitTermination(10, TimeUnit.SECONDS);
            if (connection != null) connection.close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (SQLException e) {
            log.accept("Database close failed: " + e.getMessage());
        }
    }
}
