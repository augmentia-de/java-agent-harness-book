package de.augmentia.harness.session;

import java.util.List;
import java.util.Map;

/**
 * Immutable persisted conversation.
 *
 * @param id        stable session identifier
 * @param title     human-readable title
 * @param messages  full message history in OpenAI wire format
 * @param createdAt epoch millis of creation
 * @param updatedAt epoch millis of the last save
 */
public record Session(
        String id,
        String title,
        List<Map<String, Object>> messages,
        long createdAt,
        long updatedAt
) {
    public Session {
        messages = messages == null ? List.of() : List.copyOf(messages);
    }
}
