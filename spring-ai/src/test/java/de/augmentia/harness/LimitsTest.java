package de.augmentia.harness;

import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.tools.Tools;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LimitsTest {
    private final PermissionGate yolo = PermissionGate.of(PermissionGate.Mode.YOLO);

    @Test
    void maxTurnsAborts() {
        var a = new Model.ToolCall("a", "bash", Map.of("cmd", "echo a"));
        var b = new Model.ToolCall("b", "bash", Map.of("cmd", "echo b"));
        var c = new Model.ToolCall("c", "bash", Map.of("cmd", "echo c"));
        var d = new Model.ToolCall("d", "bash", Map.of("cmd", "echo d"));
        FakeModel fake = new FakeModel(
                List.of("a", "b", "c", "d"),
                List.of(List.of(a), List.of(b), List.of(c), List.of(d)));
        MinimalHarness harness = new MinimalHarness(fake, new Tools(), 3, 1.0, yolo);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> harness.run("Loop"));
        assertTrue(ex.getMessage().contains("max_turns"));
    }

    @Test
    void maxCostAborts() {
        Model expensive = (messages, tools) -> new Model.Response(
                "", List.of(new Model.ToolCall("t", "bash", Map.of("cmd", "echo hi"))), 1, 0.6);
        MinimalHarness harness = new MinimalHarness(expensive, new Tools(), 100, 1.0, yolo);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> harness.run("test"));
        assertTrue(ex.getMessage().contains("max_cost"));
    }

    @Test
    void compactionTriggered() {
        FakeModel fake = new FakeModel().enqueue("summary");
        MinimalHarness harness = new MinimalHarness(fake);

        List<Map<String, Object>> history = new ArrayList<>();
        history.add(Map.of("role", "system", "content", "SYSTEM RULES"));
        for (int i = 0; i < 20; i++) {
            history.add(Map.of("role", "user", "content", "word ".repeat(100)));
            history.add(Map.of("role", "assistant", "content", "answer " + i));
        }
        harness.setMessages(history);
        harness.compactNow();

        assertTrue(harness.getMessages().size() < history.size());
    }
}
