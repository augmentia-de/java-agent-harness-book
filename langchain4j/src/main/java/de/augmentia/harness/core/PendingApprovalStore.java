package de.augmentia.harness.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Holds pending approval requests until the UI decides or the timeout expires.
 *
 * <p>The agent thread blocks in {@link #await(PermissionGate.ApprovalRequest)}
 * while the HTTP layer can call {@link #decide(String, boolean, String)} from
 * another request. Every failure path is fail-closed.</p>
 */
public final class PendingApprovalStore {
    private static final Logger log = LoggerFactory.getLogger(PendingApprovalStore.class);

    /** One pending request plus the future the agent thread is waiting on. */
    private record Entry(PermissionGate.ApprovalRequest request,
                         CompletableFuture<Boolean> decision) {
    }

    private final Map<String, Entry> pending = new ConcurrentHashMap<>();
    private final Duration timeout;

    public PendingApprovalStore(Duration timeout) {
        this.timeout = timeout;
    }

    /** Makes a request visible to the UI without blocking. */
    public void register(PermissionGate.ApprovalRequest request) {
        pending.putIfAbsent(request.id(), new Entry(request, new CompletableFuture<>()));
        log.debug("approval registered id={} tool={} argsHash={}",
                request.id(), request.toolName(), request.argsHash());
    }

    /**
     * Waits for a decision. A timeout or interruption fails closed.
     */
    public boolean await(PermissionGate.ApprovalRequest request) {
        register(request);
        Entry entry = pending.get(request.id());
        long started = System.currentTimeMillis();
        log.info("approval wait id={} tool={} timeout={}ms",
                request.id(), request.toolName(), timeout.toMillis());
        try {
            boolean approved = entry.decision().get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            log.info("approval result id={} tool={} approved={} waited={}ms",
                    request.id(), request.toolName(), approved,
                    System.currentTimeMillis() - started);
            return approved;
        } catch (TimeoutException e) {
            log.warn("approval timeout id={} tool={} after={}ms - failing closed",
                    request.id(), request.toolName(), System.currentTimeMillis() - started);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("approval interrupted id={} tool={} - failing closed",
                    request.id(), request.toolName());
            return false;
        } catch (ExecutionException e) {
            log.warn("approval failed id={} tool={} - failing closed: {}",
                    request.id(), request.toolName(), e.getMessage());
            return false;
        } finally {
            // Remove after completion/timeout so the UI list does not grow forever.
            pending.remove(request.id());
        }
    }

    /**
     * Decides a pending request. The hash must match the displayed arguments.
     */
    public boolean decide(String id, boolean approved, String argsHash) {
        Entry entry = pending.get(id);
        if (entry == null) {
            log.warn("approval decision for unknown id={} approved={}", id, approved);
            return false;
        }
        if (!entry.request().argsHash().equals(argsHash)) {
            log.warn("approval decision hash mismatch id={} tool={}",
                    id, entry.request().toolName());
            return false;
        }
        log.info("approval decision id={} tool={} approved={}",
                id, entry.request().toolName(), approved);
        return entry.decision().complete(approved);
    }

    /** Snapshot for the UI poll endpoint. */
    public List<PermissionGate.ApprovalRequest> list() {
        return pending.values().stream().map(Entry::request).toList();
    }

    public int size() {
        return pending.size();
    }
}
