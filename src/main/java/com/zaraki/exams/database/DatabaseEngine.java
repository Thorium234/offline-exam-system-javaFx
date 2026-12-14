package com.zaraki.exams.database;

import com.zaraki.exams.auth.PasswordUtils;
import com.zaraki.exams.util.LoggerUtil;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

public class DatabaseEngine {

    private static String dbUrl = "jdbc:sqlite:" + resolveDbPath();
    private static volatile DatabaseEngine instance;

    private static String resolveDbPath() {
        String path = System.getProperty("exam.db.path");
        if (path != null && !path.isEmpty()) return path;
        if (Files.exists(Paths.get("exam_system.properties"))) {
            Properties props = new Properties();
            try (FileInputStream fis = new FileInputStream("exam_system.properties")) {
                props.load(fis);
                String cfgPath = props.getProperty("exam.db.path");
                if (cfgPath != null && !cfgPath.isEmpty()) return cfgPath;
            } catch (IOException e) {
                // fall through to default
            }
        }
        return "exam_analysis.db";
    }

    public static void setDbPath(String path) {
        synchronized (DatabaseEngine.class) {
            if (instance != null) {
                throw new IllegalStateException("Cannot change DB path after DatabaseEngine is initialized");
            }
            dbUrl = "jdbc:sqlite:" + path;
        }
    }

    public static String getDbUrl() {
        return dbUrl;
    }

    private DatabaseEngine() {
        try {
            Class.forName("org.sqlite.JDBC");
            // Run DDL once on the initial (FX thread) connection
            try (Connection conn = DriverManager.getConnection(dbUrl)) {
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("PRAGMA foreign_keys = ON;");
                    stmt.execute("PRAGMA journal_mode = WAL;");
                }
                executeDDL(conn);
            }
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                releaseConnection();
            }));
        } catch (ClassNotFoundException e) {
            throw new RuntimeException("SQLite JDBC driver not found", e);
        } catch (SQLException e) {
            throw new RuntimeException("Failed to initialize database", e);
        }
    }

    public static DatabaseEngine getInstance() {
        if (instance == null) {
            synchronized (DatabaseEngine.class) {
                if (instance == null) {
                    instance = new DatabaseEngine();
                }
            }
        }
        return instance;
    }

    private static final ThreadLocal<Connection> connectionHolder = ThreadLocal.withInitial(() -> {
        try {
            Connection conn = DriverManager.getConnection(dbUrl);
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("PRAGMA foreign_keys = ON;");
                stmt.execute("PRAGMA journal_mode = WAL;");
            }
            return conn;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to create database connection", e);
        }
    });

    public Connection getConnection() {
        Connection conn = connectionHolder.get();
        try {
            if (conn.isClosed()) {
                Connection newConn = DriverManager.getConnection(dbUrl);
                try (Statement stmt = newConn.createStatement()) {
                    stmt.execute("PRAGMA foreign_keys = ON;");
                    stmt.execute("PRAGMA journal_mode = WAL;");
                }
                connectionHolder.set(newConn);
                return newConn;
            }
            return conn;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to obtain database connection", e);
        }
    }

    public void releaseConnection() {
        try {
            Connection c = connectionHolder.get();
            if (c != null && !c.isClosed()) {
                c.close();
            }
        } catch (SQLException e) {
            LoggerUtil.warn("Error closing connection: " + e.getMessage());
        }
        connectionHolder.remove();
    }

    public void releaseConnection(Connection conn) {
        if (conn == null) return;
        try {
            Connection held = connectionHolder.get();
            if (conn == held) {
                releaseConnection();
            } else {
                if (!conn.isClosed()) conn.close();
            }
        } catch (SQLException e) {
            LoggerUtil.warn("Error closing connection: " + e.getMessage());
        }
    }

    private void executeDDL(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS students (
                    id              INTEGER PRIMARY KEY AUTOINCREMENT,
                    admission_number TEXT    NOT NULL UNIQUE,
                    full_name       TEXT    NOT NULL,
                    form            INTEGER NOT NULL CHECK(form BETWEEN 1 AND 4),
                    stream          TEXT    NOT NULL,
                    status          TEXT    NOT NULL DEFAULT 'Active'
                );
                CREATE INDEX IF NOT EXISTS idx_students_admission ON students(admission_number);
                CREATE INDEX IF NOT EXISTS idx_students_form_stream ON students(form, stream);
            """);
            try { stmt.execute("ALTER TABLE students ADD COLUMN deallocated INTEGER NOT NULL DEFAULT 0"); } catch (SQLException ignored) {}
            try { stmt.execute("ALTER TABLE students ADD COLUMN photo BLOB"); } catch (SQLException ignored) {}
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS student_subjects (
                    student_id INTEGER NOT NULL,
                    subject_id INTEGER NOT NULL,
                    PRIMARY KEY (student_id, subject_id),
                    FOREIGN KEY (student_id) REFERENCES students(id),
                    FOREIGN KEY (subject_id) REFERENCES subjects(id)
                );
            """);
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS stream_subjects (
                    id         INTEGER PRIMARY KEY AUTOINCREMENT,
                    form       INTEGER NOT NULL,
                    stream     TEXT    NOT NULL,
                    subject_id INTEGER NOT NULL,
                    FOREIGN KEY (subject_id) REFERENCES subjects(id),
                    UNIQUE(form, stream, subject_id)
                );
                CREATE INDEX IF NOT EXISTS idx_stream_subjects_form_stream ON stream_subjects(form, stream);
            """);
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS subjects (
                    id            INTEGER PRIMARY KEY AUTOINCREMENT,
                    subject_code  TEXT    NOT NULL UNIQUE,
                    subject_name  TEXT    NOT NULL,
                    department    TEXT    NOT NULL,
                    grouping      TEXT    NOT NULL CHECK(grouping IN ('Compulsory', 'Elective'))
                );
                CREATE INDEX IF NOT EXISTS idx_subjects_code ON subjects(subject_code);
            """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS streams (
                    id     INTEGER PRIMARY KEY AUTOINCREMENT,
                    form   INTEGER NOT NULL CHECK(form BETWEEN 1 AND 4),
                    stream TEXT    NOT NULL,
                    UNIQUE(form, stream)
                );
            """);
            try { stmt.executeUpdate(
                    "INSERT OR IGNORE INTO streams (form, stream) SELECT DISTINCT form, stream FROM students");
            } catch (SQLException ignored) {}

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS grading_scales (
                    id          INTEGER PRIMARY KEY AUTOINCREMENT,
                    subject_id  INTEGER,
                    minimum_mark REAL   NOT NULL,
                    maximum_mark REAL   NOT NULL,
                    grade       TEXT    NOT NULL,
                    points      INTEGER NOT NULL,
                    remarks     TEXT    NOT NULL,
                    FOREIGN KEY (subject_id) REFERENCES subjects(id)
                );
                CREATE INDEX IF NOT EXISTS idx_grading_subject ON grading_scales(subject_id);
                CREATE INDEX IF NOT EXISTS idx_grading_range ON grading_scales(minimum_mark, maximum_mark);
            """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS exams (
                    id            INTEGER PRIMARY KEY AUTOINCREMENT,
                    academic_year TEXT    NOT NULL,
                    term          TEXT    NOT NULL CHECK(term IN ('Term 1', 'Term 2', 'Term 3')),
                    exam_series   TEXT    NOT NULL,
                    released      INTEGER NOT NULL DEFAULT 0,
                    released_by   TEXT,
                    released_at   TEXT
                );
                CREATE INDEX IF NOT EXISTS idx_exams_year_term ON exams(academic_year, term);
            """);
            try { stmt.execute("ALTER TABLE exams ADD COLUMN released INTEGER NOT NULL DEFAULT 0"); } catch (SQLException ignored) {}
            try { stmt.execute("ALTER TABLE exams ADD COLUMN released_by TEXT"); } catch (SQLException ignored) {}
            try { stmt.execute("ALTER TABLE exams ADD COLUMN released_at TEXT"); } catch (SQLException ignored) {}

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS exam_subjects (
                    id           INTEGER PRIMARY KEY AUTOINCREMENT,
                    exam_id      INTEGER NOT NULL,
                    subject_id   INTEGER NOT NULL,
                    out_of       INTEGER NOT NULL DEFAULT 100,
                    uploaded_by  TEXT,
                    uploaded_at  TEXT,
                    published    INTEGER NOT NULL DEFAULT 0,
                    published_by TEXT,
                    published_at TEXT,
                    FOREIGN KEY (exam_id)    REFERENCES exams(id),
                    FOREIGN KEY (subject_id) REFERENCES subjects(id),
                    UNIQUE(exam_id, subject_id)
                );
                CREATE INDEX IF NOT EXISTS idx_exam_subjects_exam ON exam_subjects(exam_id);
            """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS users (
                    id            INTEGER PRIMARY KEY AUTOINCREMENT,
                    username      TEXT    NOT NULL UNIQUE,
                    password_hash TEXT    NOT NULL,
                    salt          TEXT    NOT NULL,
                    full_name     TEXT    NOT NULL,
                    role          TEXT    NOT NULL DEFAULT 'teacher'
                );
            """);

            try { stmt.execute("ALTER TABLE users ADD COLUMN must_change_password INTEGER NOT NULL DEFAULT 0"); } catch (SQLException ignored) {}

            boolean adminExists;
            try (var rs = stmt.executeQuery("SELECT COUNT(*) FROM users WHERE username='admin'")) {
                adminExists = rs.next() && rs.getInt(1) > 0;
            }
            LoggerUtil.info("Admin user exists in DB: " + adminExists);

            if (!adminExists) {
                String salt = PasswordUtils.generateSalt();
                String hash = PasswordUtils.hashPassword("admin", salt);
                try (var ups = conn.prepareStatement(
                        "INSERT OR IGNORE INTO users (username, password_hash, salt, full_name, role, must_change_password) "
                            + "VALUES (?,?,?,?,?,1)")) {
                    ups.setString(1, "admin");
                    ups.setString(2, hash);
                    ups.setString(3, salt);
                    ups.setString(4, "Administrator");
                    ups.setString(5, "admin");
                    int rows = ups.executeUpdate();
                    LoggerUtil.info("Admin user seeded (rows affected: " + rows + ")");
                }
            }

            // Existing installs still on the default credential must also be forced to change it.
            forceAdminPasswordChangeIfDefault(conn);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS marks (
                    exam_id         INTEGER NOT NULL,
                    student_id      INTEGER NOT NULL,
                    subject_id      INTEGER NOT NULL,
                    score           REAL    NOT NULL,
                    grade_achieved  TEXT,
                    points_achieved INTEGER,
                    PRIMARY KEY (exam_id, student_id, subject_id),
                    FOREIGN KEY (exam_id)    REFERENCES exams(id),
                    FOREIGN KEY (student_id) REFERENCES students(id),
                    FOREIGN KEY (subject_id) REFERENCES subjects(id)
                );
                CREATE INDEX IF NOT EXISTS idx_marks_exam   ON marks(exam_id);
                CREATE INDEX IF NOT EXISTS idx_marks_student ON marks(student_id);
                CREATE INDEX IF NOT EXISTS idx_marks_exam_student ON marks(exam_id, student_id);
            """);
            try { stmt.execute("ALTER TABLE marks ADD COLUMN status TEXT NOT NULL DEFAULT 'P'"); } catch (SQLException ignored) {}
            try { stmt.execute("ALTER TABLE marks ADD COLUMN teacher_comment TEXT"); } catch (SQLException ignored) {}
            try { stmt.execute("ALTER TABLE marks ADD COLUMN teacher_name TEXT"); } catch (SQLException ignored) {}
            try { stmt.execute("ALTER TABLE marks ADD COLUMN deviation REAL"); } catch (SQLException ignored) {}

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS teacher_subjects (
                    id         INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id    INTEGER NOT NULL,
                    subject_id INTEGER NOT NULL,
                    form       INTEGER NOT NULL,
                    stream     TEXT    NOT NULL,
                    FOREIGN KEY (user_id)    REFERENCES users(id),
                    FOREIGN KEY (subject_id) REFERENCES subjects(id),
                    UNIQUE(user_id, subject_id, form, stream)
                );
                CREATE INDEX IF NOT EXISTS idx_teacher_subjects_user ON teacher_subjects(user_id);
            """);
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS app_settings (
                    key   TEXT PRIMARY KEY,
                    value TEXT
                );
            """);

            // ── Dynamic Grading Systems ────────────────────────────
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS grading_systems (
                    id          INTEGER PRIMARY KEY AUTOINCREMENT,
                    system_name TEXT    NOT NULL UNIQUE,
                    description TEXT,
                    is_active   INTEGER NOT NULL DEFAULT 0,
                    created_at  TEXT,
                    updated_at  TEXT
                );
            """);
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS grading_system_entries (
                    id           INTEGER PRIMARY KEY AUTOINCREMENT,
                    system_id    INTEGER NOT NULL,
                    subject_id   INTEGER,
                    minimum_mark REAL    NOT NULL,
                    maximum_mark REAL    NOT NULL,
                    grade        TEXT    NOT NULL,
                    points       INTEGER NOT NULL,
                    remarks      TEXT,
                    FOREIGN KEY (system_id)  REFERENCES grading_systems(id) ON DELETE CASCADE,
                    FOREIGN KEY (subject_id) REFERENCES subjects(id)
                );
                CREATE INDEX IF NOT EXISTS idx_gse_system ON grading_system_entries(system_id);
            """);

            // ── Dynamic Ranking Profiles ────────────────────────────
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS ranking_profiles (
                    id             INTEGER PRIMARY KEY AUTOINCREMENT,
                    profile_name   TEXT NOT NULL UNIQUE,
                    description    TEXT,
                    ranking_method TEXT NOT NULL DEFAULT 'TOTAL_POINTS',
                    best_of_n      INTEGER NOT NULL DEFAULT 0,
                    is_active      INTEGER NOT NULL DEFAULT 0,
                    created_at     TEXT,
                    updated_at     TEXT
                );
            """);
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS ranking_profile_weights (
                    id         INTEGER PRIMARY KEY AUTOINCREMENT,
                    profile_id INTEGER NOT NULL,
                    subject_id INTEGER NOT NULL,
                    weight     REAL    NOT NULL DEFAULT 1.0,
                    FOREIGN KEY (profile_id) REFERENCES ranking_profiles(id) ON DELETE CASCADE,
                    FOREIGN KEY (subject_id) REFERENCES subjects(id),
                    UNIQUE(profile_id, subject_id)
                );
                CREATE INDEX IF NOT EXISTS idx_rpw_profile ON ranking_profile_weights(profile_id);
            """);
        }
    }

    /**
     * Sets {@code must_change_password} on the admin row when its stored password still
     * verifies against the seeded default "admin".
     */
    private void forceAdminPasswordChangeIfDefault(Connection conn) {
        long adminId = -1;
        String hash = null;
        String salt = null;
        try (var ps = conn.prepareStatement(
                "SELECT id, password_hash, salt FROM users WHERE username = 'admin' AND must_change_password = 0")) {
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                adminId = rs.getLong("id");
                hash = rs.getString("password_hash");
                salt = rs.getString("salt");
            }
            rs.close();
        } catch (SQLException e) {
            LoggerUtil.warn("Could not inspect admin password state: " + e.getMessage());
            return;
        }
        if (adminId < 0 || hash == null || salt == null) return;
        if (!PasswordUtils.verify("admin", salt, hash)) return;
        try (var ps = conn.prepareStatement("UPDATE users SET must_change_password = 1 WHERE id = ?")) {
            ps.setLong(1, adminId);
            ps.executeUpdate();
            LoggerUtil.warn("Admin account still uses the default password - change will be forced at next login");
        } catch (SQLException e) {
            LoggerUtil.warn("Could not flag admin password change: " + e.getMessage());
        }
    }

    private static final java.util.Set<String> ALLOWED_FILTER_COLUMNS = java.util.Set.of(
        "form", "stream", "status", "department", "grouping", "term", "exam_series", "");

    public static String validateFilterColumn(String col) {
        if (col == null || !ALLOWED_FILTER_COLUMNS.contains(col))
            throw new IllegalArgumentException("Invalid filter column: " + col);
        return col;
    }
}
