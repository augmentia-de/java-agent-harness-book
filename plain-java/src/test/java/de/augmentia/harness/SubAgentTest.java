package de.augmentia.harness;

import de.augmentia.harness.core.DefaultSubAgent;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.tools.Tools;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubAgentTest {

    @Test
    void executesTaskWithOwnContext() {
        AtomicReference<List<Map<String, Object>>> captured = new AtomicReference<>();
        Model recording = (messages, tools) -> {
            captured.set(List.copyOf(messages));
            return new Model.Response("sub-result", List.of(), 1, 0.0);
        };
        DefaultSubAgent subAgent = new DefaultSubAgent(
                recording, new Tools(), 5, PermissionGate.of(PermissionGate.Mode.YOLO));

        String result = subAgent.execute("sub-task", List.of("read_file"));

        assertEquals("sub-result", result);
        assertTrue(captured.get().stream()
                .noneMatch(message -> "parent-task".equals(message.get("content"))));
        subAgent.close();
    }

    @Test
    void restrictsTools() {
        List<List<Map<String, Object>>> calls = new CopyOnWriteArrayList<>();
        Model model = (messages, tools) -> {
            calls.add(List.copyOf(messages));
            if (calls.size() == 1) {
                return new Model.Response("", List.of(
                        new Model.ToolCall("call-1", "bash", Map.of("cmd", "echo nope"))), 1, 0.0);
            }
            return new Model.Response("done", List.of(), 1, 0.0);
        };
        DefaultSubAgent subAgent = new DefaultSubAgent(
                model, new Tools(), 5, PermissionGate.of(PermissionGate.Mode.YOLO));

        String result = subAgent.execute("task", List.of("read_file"));

        assertEquals("done", result);
        String toolContent = (String) calls.get(1).stream()
                .filter(message -> "tool".equals(message.get("role")))
                .findFirst()
                .orElseThrow()
                .get("content");
        assertTrue(toolContent.contains("tool not allowed"));
        subAgent.close();
    }

    @Test
    void parallelExecution() {
        Model echo = (messages, tools) -> {
            String lastUser = messages.stream()
                    .filter(message -> "user".equals(message.get("role")))
                    .map(message -> String.valueOf(message.get("content")))
                    .reduce((first, second) -> second)
                    .orElse("");
            return new Model.Response(lastUser, List.of(), 1, 0.0);
        };
        DefaultSubAgent subAgent = new DefaultSubAgent(
                echo, new Tools(), 5, PermissionGate.of(PermissionGate.Mode.DEFAULT));

        List<String> results = subAgent.executeAll(List.of("task-a", "task-b"), List.of());

        assertEquals(2, results.size());
        assertTrue(results.get(0).contains("task-a"));
        assertTrue(results.get(1).contains("task-b"));
        subAgent.close();
    }
}
