package de.augmentia.harness;

import de.augmentia.harness.core.HarnessEvent;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.exceptions.RetryableException;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.tools.Tools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinimalHarnessTest {
    private final PermissionGate yolo = PermissionGate.of(PermissionGate.Mode.YOLO);

    @Test
    void runNoToolCallsReturnsContent() {
        FakeModel fake = new FakeModel(List.of("Hello!"));
        MinimalHarness harness = new MinimalHarness(fake);
        assertEquals("Hello!", harness.run("Say hello"));
        assertEquals(1, harness.getNTurns());
    }

    @Test
    void runWithToolCallExecutesTool() {
        var tc = new Model.ToolCall("t1", "bash", Map.of("cmd", "echo hi"));
        FakeModel fake = new FakeModel(
                List.of("Let me check.", "Done."),
                List.of(List.of(tc), List.of()));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 25, 1.0, yolo);

        assertEquals("Done.", harness.run("Run echo"));
        assertEquals(2, harness.getNTurns());
        assertTrue(harness.getMessages().stream()
                .anyMatch(message -> "tool".equals(message.get("role"))
                        && message.get("content").toString().contains("hi")));
    }

    @Test
    void chatPreservesHistory() {
        FakeModel fake = new FakeModel(List.of("First", "Second"));
        MinimalHarness harness = new MinimalHarness(fake);
        harness.chat("Hello");
        harness.chat("Again");
        assertEquals(2, harness.getNTurns());
        assertTrue(harness.getMessages().size() >= 4);
    }

    @Test
    void resetClearsState() {
        FakeModel fake = new FakeModel(List.of("Hi"));
        MinimalHarness harness = new MinimalHarness(fake);
        harness.run("test");
        harness.reset();
        assertEquals(0, harness.getNTurns());
        assertTrue(harness.getMessages().isEmpty());
    }

    @Test
    void maxTurnsAborts() {
        var a = new Model.ToolCall("t1", "bash", Map.of("cmd", "echo a"));
        var b = new Model.ToolCall("t2", "bash", Map.of("cmd", "echo b"));
        var c = new Model.ToolCall("t3", "bash", Map.of("cmd", "echo c"));
        var d = new Model.ToolCall("t4", "bash", Map.of("cmd", "echo d"));
        FakeModel fake = new FakeModel(
                List.of("a", "b", "c", "d"),
                List.of(List.of(a), List.of(b), List.of(c), List.of(d)));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 3, 1.0, yolo);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> harness.run("Loop"));
        assertTrue(ex.getMessage().contains("max_turns"));
    }

    @Test
    void maxCostAborts() {
        Model expensive = (messages, tools) -> new Model.Response(
                "", List.of(new Model.ToolCall("t1", "bash", Map.of("cmd", "echo hi"))), 1, 0.6);
        MinimalHarness harness = new MinimalHarness(
                expensive, new Tools(), 100, 1.0, yolo);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> harness.run("Spend money"));
        assertTrue(ex.getMessage().contains("max_cost"));
    }

    @Test
    void retryableErrorsAreRetriedWithBackoff() {
        class FlakyModel extends FakeModel {
            private int attempts;

            @Override
            public Response complete(List<Map<String, Object>> messages,
                                     List<Map<String, Object>> tools) {
                attempts++;
                if (attempts < 3) {
                    throw new RetryableException("temporary");
                }
                return new Response("ok", List.of(), 1, 0.0);
            }
        }
        FlakyModel fake = new FlakyModel();
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 10, 1.0, 50_000, 0, 3, 1, yolo);
        assertEquals("ok", harness.run("retry"));
        assertEquals(2, harness.getLastRetries());
    }

    @Test
    void compactionPreservesSystemPrompt() {
        FakeModel fake = new FakeModel().enqueue("summary");
        MinimalHarness harness = new MinimalHarness(fake);

        List<Map<String, Object>> history = new ArrayList<>();
        history.add(Map.of("role", "system", "content", "SYSTEM RULES"));
        for (int i = 0; i < 20; i++) {
            history.add(Map.of("role", "user", "content", "long message " + i + " ".repeat(100)));
            history.add(Map.of("role", "assistant", "content", "answer " + i));
        }
        harness.setMessages(history);
        harness.compactNow();

        assertEquals("system", harness.getMessages().getFirst().get("role"));
        assertEquals("SYSTEM RULES", harness.getMessages().getFirst().get("content"));
        assertTrue(harness.getMessages().size() < history.size());
        assertTrue(harness.getMessages().stream()
                .anyMatch(message -> "summary".equals(message.get("content"))));
    }

    @Test
    void stuckDetectionStopsRepeatedIdenticalCalls() {
        var echo = new Model.ToolCall("t1", "bash", Map.of("cmd", "echo hi"));
        FakeModel fake = new FakeModel(
                List.of("a", "b", "c", "done"),
                List.of(List.of(echo), List.of(echo), List.of(echo), List.of()));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 25, 1.0, yolo);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> harness.run("Loop"));
        assertTrue(ex.getMessage().contains("stuck"));
    }

    @Test
    void differentArgumentsDoNotTriggerStuck() {
        var a = new Model.ToolCall("a", "bash", Map.of("cmd", "echo a"));
        var b = new Model.ToolCall("b", "bash", Map.of("cmd", "echo b"));
        var c = new Model.ToolCall("c", "bash", Map.of("cmd", "echo c"));
        FakeModel fake = new FakeModel(
                List.of("a", "b", "c", "done"),
                List.of(List.of(a), List.of(b), List.of(c), List.of()));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 25, 1.0, yolo);

        assertEquals("done", harness.run("Loop"));
    }

    @Test
    void malformedLimitAborts() {
        var unknown = new Model.ToolCall("t1", "nonexistent", Map.of());
        FakeModel fake = new FakeModel(
                List.of("a", "b", "c", "done"),
                List.of(List.of(unknown), List.of(unknown), List.of(unknown), List.of()));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 25, 1.0, yolo);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> harness.run("Fail"));
        assertEquals("malformed_limit_reached", ex.getMessage());
    }

    @Test
    void validTurnResetsMalformedCounter() {
        var unknown = new Model.ToolCall("t1", "nonexistent", Map.of());
        FakeModel fake = new FakeModel(
                List.of("m1", "m2", "ok", "m3", "m4", "ok2"),
                List.of(List.of(unknown), List.of(unknown), List.of(),
                        List.of(unknown), List.of(unknown), List.of()));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 25, 1.0, yolo);

        assertEquals("ok", harness.chat("first"));
        assertEquals("ok2", harness.chat("second"));
    }

    @Test
    void permissionDenialIsReturnedAsObservation(@TempDir Path tempDir) {
        Path target = tempDir.resolve("x.txt");
        var write = new Model.ToolCall("t1", "write_file",
                Map.of("path", target.toString(), "content", "secret"));
        FakeModel fake = new FakeModel(
                List.of("", "done"),
                List.of(List.of(write), List.of()));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 25, 1.0, PermissionGate.of(PermissionGate.Mode.DEFAULT));

        assertEquals("done", harness.run("write"));
        assertFalse(Files.exists(target));
        assertTrue(harness.getMessages().stream()
                .anyMatch(message -> "tool".equals(message.get("role"))
                        && message.get("content").toString().contains("permission denied")));
    }

    @Test
    void approvalHandlerAllowsWrite(@TempDir Path tempDir) {
        Path target = tempDir.resolve("x.txt");
        var write = new Model.ToolCall("t1", "write_file",
                Map.of("path", target.toString(), "content", "allowed"));
        FakeModel fake = new FakeModel(
                List.of("", "done"),
                List.of(List.of(write), List.of()));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 25, 1.0, PermissionGate.of(PermissionGate.Mode.DEFAULT));
        harness.setApprovalHandler(request -> true);

        assertEquals("done", harness.run("write"));
        assertTrue(Files.exists(target));
    }

    @Test
    void clarificationResponsesCountAsMalformed() {
        FakeModel fake = new FakeModel(List.of("", "", "", "done"));
        MinimalHarness harness = new MinimalHarness(fake);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> harness.run("empty"));
        assertEquals("malformed_limit_reached", ex.getMessage());
    }

    @Test
    void wallClockLimitAborts() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        Model slow = (messages, tools) -> {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (calls.incrementAndGet() == 1) {
                return new Model.Response("", List.of(
                        new Model.ToolCall("t1", "bash", Map.of("cmd", "echo a"))), 1, 0.0);
            }
            return new Model.Response("done", List.of(), 1, 0.0);
        };
        MinimalHarness harness = new MinimalHarness(
                slow, new Tools(), 25, 1.0, 50_000, 1, 0, 1, yolo);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> harness.run("slow"));
        assertTrue(ex.getMessage().contains("wall_clock_cap"));
    }

    @Test
    void emitsMetadataOnlyAuditEvents() {
        FakeModel fake = new FakeModel(List.of("done"));
        MinimalHarness harness = new MinimalHarness(fake);
        List<HarnessEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        harness.setEventSink(events::add);

        assertEquals("done", harness.run("secret prompt"));

        assertTrue(events.stream().anyMatch(event -> "run_start".equals(event.type())));
        assertTrue(events.stream().anyMatch(event -> "model_call".equals(event.type())));
        assertTrue(events.stream().anyMatch(event -> "run_end".equals(event.type())));
        assertTrue(events.stream().allMatch(event -> !event.traceId().isBlank()));
        assertTrue(events.stream().allMatch(event -> !event.sessionId().isBlank()));
        assertEquals(events.getFirst().traceId(), events.getLast().traceId());
    }

    @Test
    void exposesMutableState() {
        FakeModel fake = new FakeModel(List.of("done"));
        MinimalHarness harness = new MinimalHarness(fake);
        harness.setCwd(Path.of("."));
        harness.setPermissionGate(PermissionGate.of(PermissionGate.Mode.PLAN));
        assertEquals("PLAN", harness.getPermissionMode());
        assertEquals(Path.of("."), harness.getCwd());
        harness.run("x");
        assertEquals("idle", harness.getState());
        assertTrue(harness.getTokenEstimate() >= 0);
        assertEquals(0, harness.getConsecutiveMalformed());
    }
}
