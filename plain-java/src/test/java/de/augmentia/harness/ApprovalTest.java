package de.augmentia.harness;

import de.augmentia.harness.core.ApprovalHash;
import de.augmentia.harness.core.PendingApprovalStore;
import de.augmentia.harness.core.PermissionGate;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApprovalTest {

    @Test
    void approvalHashIsStableAndArgumentBound() {
        Map<String, Object> args = Map.of("path", "x.txt", "content", "hello");
        assertEquals(ApprovalHash.of("write_file", args), ApprovalHash.of("write_file", args));
        assertNotEquals(ApprovalHash.of("write_file", args),
                ApprovalHash.of("write_file", Map.of("path", "y.txt", "content", "hello")));
        assertNotEquals(ApprovalHash.of("write_file", args),
                ApprovalHash.of("bash", args));
    }

    @Test
    void pendingApprovalCanBeApproved() throws Exception {
        PendingApprovalStore store = new PendingApprovalStore(Duration.ofSeconds(2));
        PermissionGate.ApprovalRequest request =
                PermissionGate.ApprovalRequest.of("write_file", Map.of("path", "x.txt"));

        CompletableFuture<Boolean> result = CompletableFuture.supplyAsync(() -> store.await(request));
        waitForPending(store);
        assertTrue(store.decide(request.id(), true, request.argsHash()));
        assertTrue(result.get(2, TimeUnit.SECONDS));
    }

    @Test
    void wrongHashDoesNotApprove() throws Exception {
        PendingApprovalStore store = new PendingApprovalStore(Duration.ofMillis(150));
        PermissionGate.ApprovalRequest request =
                PermissionGate.ApprovalRequest.of("write_file", Map.of("path", "x.txt"));

        CompletableFuture<Boolean> result = CompletableFuture.supplyAsync(() -> store.await(request));
        waitForPending(store);
        assertFalse(store.decide(request.id(), true, "wrong"));
        assertFalse(result.get(2, TimeUnit.SECONDS));
    }

    private void waitForPending(PendingApprovalStore store) throws InterruptedException {
        for (int i = 0; i < 100 && store.size() == 0; i++) {
            Thread.sleep(10);
        }
    }
}
