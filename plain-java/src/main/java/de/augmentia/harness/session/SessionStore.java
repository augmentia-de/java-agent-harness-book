package de.augmentia.harness.session;

import java.util.List;
import java.util.Optional;

/**
 * Persistence port for conversations and snapshots.
 */
public interface SessionStore {
    void save(Session session);

    Optional<Session> load(String id);

    List<Session> list();

    void delete(String id);

    /** Stores the current messages of a session as a revert point. */
    void snapshot(String id);

    /** Restores the most recent snapshot of a session. */
    void revert(String id);
}
