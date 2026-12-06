package de.augmentia.harness.session;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SQLite-backed session store. Messages are stored as JSON.
 *
 * <p>The schema is intentionally tiny: one row per session and one append-only
 * snapshot table. Every call opens a short-lived connection, which is enough
 * for a local learning harness and avoids connection-pool complexity.</p>
 */
public class SqliteSessionStore implements SessionStore {

    private static final TypeReference<List<Map<String, Object>>> MESSAGES_TYPE =
            new TypeReference<>() {
            };

    private final String url;
    private final ObjectMapper mapper = new ObjectMapper();

    public SqliteSessionStore(String jdbcUrl) {
        // Accept both a plain path and a complete JDBC URL.
        this.url = jdbcUrl.startsWith("jdbc:")
                ? jdbcUrl
                : "jdbc:sqlite:" + jdbcUrl;
        init();
    }

    public SqliteSessionStore(Path dbPath) {
        this("jdbc:sqlite:" + dbPath.toAbsolutePath());
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url);
    }

    /** Creates the two tables on first use; safe to call repeatedly. */
    private void init() {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS sessions (
                        id TEXT PRIMARY KEY,
                        title TEXT NOT NULL,
                        messages TEXT NOT NULL,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS snapshots (
                        snapshot_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        session_id TEXT NOT NULL,
                        messages TEXT NOT NULL,
                        created_at INTEGER NOT NULL
                    )
                    """);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not initialize session store", e);
        }
    }

    /** Upsert keeps the original created_at while refreshing messages/title. */
    @Override
    public synchronized void save(Session session) {
        String json = toJson(session.messages());
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO sessions (id, title, messages, created_at, updated_at)
                     VALUES (?, ?, ?, ?, ?)
                     ON CONFLICT(id) DO UPDATE SET
                         title = excluded.title,
                         messages = excluded.messages,
                         updated_at = excluded.updated_at
                     """)) {
            statement.setString(1, session.id());
            statement.setString(2, session.title());
            statement.setString(3, json);
            statement.setLong(4, session.createdAt());
            statement.setLong(5, session.updatedAt());
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Could not save session " + session.id(), e);
        }
    }

    /** Loads one session and deserializes its JSON message array. */
    @Override
    public synchronized Optional<Session> load(String id) {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT id, title, messages, created_at, updated_at FROM sessions WHERE id = ?")) {
            statement.setString(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return Optional.empty();
                }
                return Optional.of(read(resultSet));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load session " + id, e);
        }
    }

    /** Lists sessions newest-first for the UI. */
    @Override
    public synchronized List<Session> list() {
        List<Session> sessions = new ArrayList<>();
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT id, title, messages, created_at, updated_at FROM sessions ORDER BY updated_at DESC")) {
            while (resultSet.next()) {
                sessions.add(read(resultSet));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not list sessions", e);
        }
        return sessions;
    }

    @Override
    public synchronized void delete(String id) {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement("DELETE FROM sessions WHERE id = ?")) {
            statement.setString(1, id);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Could not delete session " + id, e);
        }
    }

    /** Appends an immutable copy of the current messages to the snapshot table. */
    @Override
    public synchronized void snapshot(String id) {
        Session session = load(id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown session: " + id));
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO snapshots (session_id, messages, created_at) VALUES (?, ?, ?)")) {
            statement.setString(1, id);
            statement.setString(2, toJson(session.messages()));
            statement.setLong(3, System.currentTimeMillis());
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Could not snapshot session " + id, e);
        }
    }

    /** Restores the latest snapshot; fails if no snapshot exists. */
    @Override
    public synchronized void revert(String id) {
        String messages;
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT messages FROM snapshots WHERE session_id = ? ORDER BY snapshot_id DESC LIMIT 1")) {
            statement.setString(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new IllegalStateException("No snapshot for session " + id);
                }
                messages = resultSet.getString(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not revert session " + id, e);
        }

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE sessions SET messages = ?, updated_at = ? WHERE id = ?")) {
            statement.setString(1, messages);
            statement.setLong(2, System.currentTimeMillis());
            statement.setString(3, id);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Could not revert session " + id, e);
        }
    }

    private Session read(ResultSet resultSet) throws SQLException {
        return new Session(
                resultSet.getString("id"),
                resultSet.getString("title"),
                fromJson(resultSet.getString("messages")),
                resultSet.getLong("created_at"),
                resultSet.getLong("updated_at"));
    }

    private String toJson(List<Map<String, Object>> messages) {
        try {
            return mapper.writeValueAsString(messages);
        } catch (Exception e) {
            throw new IllegalStateException("Could not serialize messages", e);
        }
    }

    private List<Map<String, Object>> fromJson(String json) {
        try {
            return mapper.readValue(json, MESSAGES_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Could not deserialize messages", e);
        }
    }
}
