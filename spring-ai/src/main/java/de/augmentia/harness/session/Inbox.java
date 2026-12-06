package de.augmentia.harness.session;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/**
 * Inbox for user messages while the agent is running.
 * STEER inserts at the front; QUEUE appends at the end.
 *
 * <p>This is the host-side hook for interactive steering. The current loop
 * consumes it in later extensions; the data structure is kept thread-safe so
 * an HTTP request can submit while the agent thread polls.</p>
 */
public class Inbox {

    public enum Strategy {
        STEER,
        QUEUE
    }

    private final Deque<String> pending = new ArrayDeque<>();
    private Strategy strategy = Strategy.QUEUE;

    public synchronized void submit(String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        if (strategy == Strategy.STEER) {
            pending.addFirst(message);
        } else {
            pending.addLast(message);
        }
    }

    public synchronized Optional<String> poll() {
        return Optional.ofNullable(pending.pollFirst());
    }

    public synchronized int size() {
        return pending.size();
    }

    public synchronized void setStrategy(Strategy next) {
        this.strategy = next == null ? Strategy.QUEUE : next;
    }

    public synchronized Strategy getStrategy() {
        return strategy;
    }
}
