package de.augmentia.harness;

import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.tools.Tools;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StuckTest {
    private final PermissionGate yolo = PermissionGate.of(PermissionGate.Mode.YOLO);

    @Test
    void repeatedIdenticalToolCallsDetectedAsStuck() {
        var echo = new Model.ToolCall("t1", "bash", Map.of("cmd", "echo hi"));
        FakeModel fake = new FakeModel(
                List.of("try", "try", "try", "done"),
                List.of(List.of(echo), List.of(echo), List.of(echo), List.of()));
        MinimalHarness harness = new MinimalHarness(fake, new Tools(), 25, 1.0, yolo);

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
        MinimalHarness harness = new MinimalHarness(fake, new Tools(), 25, 1.0, yolo);

        assertEquals("done", harness.run("Loop"));
    }

    @Test
    void consecutiveMalformedAbortsAfterLimit() {
        var unknown = new Model.ToolCall("t1", "nonexistent", Map.of());
        FakeModel fake = new FakeModel(
                List.of("try", "try", "try", "done"),
                List.of(List.of(unknown), List.of(unknown), List.of(unknown), List.of()));
        MinimalHarness harness = new MinimalHarness(fake, new Tools(), 25, 1.0, yolo);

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
        MinimalHarness harness = new MinimalHarness(fake, new Tools(), 25, 1.0, yolo);

        assertEquals("ok", harness.chat("first"));
        assertEquals("ok2", harness.chat("second"));
    }
}
