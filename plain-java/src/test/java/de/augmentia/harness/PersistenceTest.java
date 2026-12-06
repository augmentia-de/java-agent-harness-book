package de.augmentia.harness;

import de.augmentia.harness.core.HarnessEvent;
import de.augmentia.harness.session.Inbox;
import de.augmentia.harness.session.Session;
import de.augmentia.harness.session.SqliteSessionStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersistenceTest {

    @Test
    void saveAndLoadSession(@TempDir Path tempDir) {
        SqliteSessionStore store = new SqliteSessionStore(tempDir.resolve("sessions.db"));
        Session session = new Session("s1", "First", messages("hello"), 1L, 2L);

        store.save(session);

        Session loaded = store.load("s1").orElseThrow();
        assertEquals("First", loaded.title());
        assertEquals("hello", loaded.messages().getFirst().get("content"));
    }

    @Test
    void listAndDeleteSessions(@TempDir Path tempDir) {
        SqliteSessionStore store = new SqliteSessionStore(tempDir.resolve("sessions.db"));
        store.save(new Session("s1", "One", messages("a"), 1L, 1L));
        store.save(new Session("s2", "Two", messages("b"), 2L, 2L));

        assertEquals(2, store.list().size());
        store.delete("s1");
        assertTrue(store.load("s1").isEmpty());
        assertEquals(1, store.list().size());
    }

    @Test
    void snapshotAndRevert(@TempDir Path tempDir) {
        SqliteSessionStore store = new SqliteSessionStore(tempDir.resolve("sessions.db"));
        store.save(new Session("s1", "T", messages("v1"), 1L, 1L));
        store.snapshot("s1");
        store.save(new Session("s1", "T", messages("v2"), 1L, 2L));

        store.revert("s1");

        assertEquals("v1", store.load("s1").orElseThrow().messages().getFirst().get("content"));
    }

    @Test
    void auditEventsAreStoredAndDeletedWithSession(@TempDir Path tempDir) {
        SqliteSessionStore store = new SqliteSessionStore(tempDir.resolve("sessions.db"));
        store.save(new Session("s1", "One", messages("a"), 1L, 1L));

        store.appendEvent(new HarnessEvent(1L, "trace-1", "span-1", "s1", 1,
                "tool_call", "bash", 12, "ok", ""));
        store.appendEvent(new HarnessEvent(2L, "trace-1", "span-2", "s1", 2,
                "model_call", "", 34, "error", "RetryableException"));

        List<HarnessEvent> events = store.listEvents(10);
        assertEquals(2, events.size());
        assertEquals("model_call", events.getFirst().type());
        assertEquals("trace-1", events.getFirst().traceId());

        store.delete("s1");
        assertTrue(store.listEvents(10).isEmpty());
    }

    @Test
    void inboxSupportsQueueAndSteer() {
        Inbox inbox = new Inbox();
        inbox.submit("first");
        inbox.submit("second");
        assertEquals("first", inbox.poll().orElseThrow());

        inbox.setStrategy(Inbox.Strategy.STEER);
        inbox.submit("later");
        inbox.submit("urgent");
        assertEquals("urgent", inbox.poll().orElseThrow());
        assertEquals("later", inbox.poll().orElseThrow());
    }

    private List<Map<String, Object>> messages(String content) {
        return List.of(Map.of("role", "user", "content", content));
    }
}
