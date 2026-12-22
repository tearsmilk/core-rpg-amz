package dev.tearsmilk.prisonyfy.core;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class Database {

    @FunctionalInterface
    public interface Mapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    private final Logger log;
    private final Connection conn;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Prisonyfy-DB");
        t.setDaemon(true);
        return t;
    });

    public Database(File file, Logger log) throws Exception {
        this.log = log;
        file.getParentFile().mkdirs();
        Class.forName("org.sqlite.JDBC");
        conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try (Statement s = conn.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA synchronous=NORMAL");
            s.execute("PRAGMA foreign_keys=ON");
        }
    }

    public synchronized void schema(String... statements) throws SQLException {
        try (Statement s = conn.createStatement()) {
            for (String sql : statements) {
                s.execute(sql);
            }
        }
    }

    public synchronized int update(String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = prepare(sql, args)) {
            return ps.executeUpdate();
        }
    }

    public synchronized <T> List<T> query(String sql, Mapper<T> mapper, Object... args) throws SQLException {
        try (PreparedStatement ps = prepare(sql, args); ResultSet rs = ps.executeQuery()) {
            List<T> out = new ArrayList<>();
            while (rs.next()) {
                out.add(mapper.map(rs));
            }
            return out;
        }
    }

    public <T> T first(String sql, Mapper<T> mapper, Object... args) throws SQLException {
        List<T> l = query(sql, mapper, args);
        return l.isEmpty() ? null : l.get(0);
    }

    public void updateAsync(String sql, Object... args) {
        writer.execute(() -> {
            try {
                update(sql, args);
            } catch (SQLException e) {
                log.log(Level.SEVERE, "Ошибка базы данных: " + e.getMessage() + " (" + sql + ")");
            }
        });
    }

    public synchronized int replaceEverywhere(String from, String to) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'")) {
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
        }
        int total = 0;
        boolean auto = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            for (String t : tables) {
                List<String> cols = new ArrayList<>();
                try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("PRAGMA table_info(\"" + t + "\")")) {
                    while (rs.next()) {
                        String type = rs.getString("type");
                        if (type != null && type.toUpperCase(java.util.Locale.ROOT).contains("TEXT")) {
                            cols.add(rs.getString("name"));
                        }
                    }
                }
                for (String c : cols) {
                    total += update("UPDATE OR REPLACE \"" + t + "\" SET \"" + c + "\" = ? WHERE \"" + c + "\" = ?", to, from);
                }
            }
            conn.commit();
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(auto);
        }
        return total;
    }

    public void async(Runnable task) {
        writer.execute(task);
    }

    private PreparedStatement prepare(String sql, Object... args) throws SQLException {
        PreparedStatement ps = conn.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
        return ps;
    }

    public void close() {
        writer.shutdown();
        try {
            writer.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (this) {
            try {
                conn.close();
            } catch (SQLException ignored) {
            }
        }
    }
}
