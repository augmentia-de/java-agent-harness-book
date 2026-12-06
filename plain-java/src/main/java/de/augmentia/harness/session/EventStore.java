package de.augmentia.harness.session;

import de.augmentia.harness.core.HarnessEvent;

import java.util.List;

/**
 * Append-only audit event store. Implementations must not persist raw prompts
 * or tool outputs unless a separate, explicit policy allows it.
 */
public interface EventStore {
    void appendEvent(HarnessEvent event);

    List<HarnessEvent> listEvents(int limit);
}
