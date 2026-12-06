package de.augmentia.harness;

import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.exceptions.NonRetryableException;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.tools.Tools;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetryTest {

    @Test
    void nonRetryableExceptionPropagates() {
        FakeModel fake = new FakeModel(List.of()) {
            @Override
            public Response complete(List<Map<String, Object>> messages,
                                     List<Map<String, Object>> tools) {
                throw new NonRetryableException("auth failed");
            }
        };
        MinimalHarness harness = new MinimalHarness(fake);
        assertThrows(NonRetryableException.class, () -> harness.run("test"));
    }

    @Test
    void toolErrorReturnedAsObservation() {
        var call = new Model.ToolCall("t1", "nonexistent_tool", Map.of());
        FakeModel fake = new FakeModel(
                List.of("Let me try.", "OK."),
                List.of(List.of(call), List.of()));
        MinimalHarness harness = new MinimalHarness(
                fake, new Tools(), 25, 1.0,
                PermissionGate.of(PermissionGate.Mode.YOLO));

        assertEquals("OK.", harness.run("Do something"));
        assertTrue(harness.getMessages().stream()
                .anyMatch(message -> "tool".equals(message.get("role"))
                        && message.get("content").toString().startsWith("ERROR:")));
    }
}
