package de.augmentia.harness;

import de.augmentia.harness.core.ApprovalHash;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PendingApprovalStore;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.tools.Tools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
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

    @Test
    void statusReadsStayResponsiveWhileApprovalIsPending(@TempDir Path tempDir) throws Exception {
        Path target = tempDir.resolve("approved.txt");
        var write = new Model.ToolCall("t1", "write_file",
                Map.of("path", target.toString(), "content", "allowed"));
        FakeModel model = new FakeModel(
                List.of("", "done"),
                List.of(List.of(write), List.of()));
        MinimalHarness harness = new MinimalHarness(
                model, new Tools(tempDir), 25, 1.0, 50_000, 0, 3, 1,
                PermissionGate.of(PermissionGate.Mode.DEFAULT));
        harness.setCwd(tempDir);

        CountDownLatch waiting = new CountDownLatch(1);
        CompletableFuture<Boolean> decision = new CompletableFuture<>();
        harness.setApprovalHandler(request -> {
            waiting.countDown();
            return decision.join();
        });

        CompletableFuture<String> run = CompletableFuture.supplyAsync(
                () -> harness.chat("write"));
        try {
            assertTrue(waiting.await(2, TimeUnit.SECONDS));
            // The old synchronized getters blocked until approval and could
            // starve the HTTP executor that must deliver the decision.
            assertTimeoutPreemptively(Duration.ofMillis(500), () -> {
                assertEquals("running", harness.getState());
                assertFalse(harness.getMessages().isEmpty());
            });
        } finally {
            decision.complete(true);
        }

        assertEquals("done", run.get(2, TimeUnit.SECONDS));
        assertTrue(Files.exists(target));
    }

    private void waitForPending(PendingApprovalStore store) throws InterruptedException {
        for (int i = 0; i < 100 && store.size() == 0; i++) {
            Thread.sleep(10);
        }
    }
}
