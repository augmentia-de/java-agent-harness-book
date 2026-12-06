package de.augmentia.harness;

import de.augmentia.harness.core.PermissionGate;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionGateTest {

    @Test
    void planModeAllowsRead() {
        PermissionGate gate = PermissionGate.of(PermissionGate.Mode.PLAN);
        assertTrue(gate.allow("read_file", Map.of("path", "x.txt")));
        assertTrue(gate.allow("list_files", Map.of("directory", ".")));
    }

    @Test
    void planModeDeniesWrite() {
        PermissionGate gate = PermissionGate.of(PermissionGate.Mode.PLAN);
        assertFalse(gate.allow("write_file", Map.of("path", "x.txt", "content", "hi")));
        assertFalse(gate.allow("bash", Map.of("cmd", "rm -rf /")));
        assertFalse(gate.allow("search_replace", Map.of("path", "x", "search", "a", "replace", "b")));
    }

    @Test
    void defaultModeAsksOnWrite() {
        PermissionGate gate = PermissionGate.of(PermissionGate.Mode.DEFAULT);
        assertTrue(gate.allow("read_file", Map.of("path", "x.txt")));
        assertEquals(PermissionGate.Decision.ASK,
                gate.check("write_file", Map.of("path", "x.txt", "content", "hi")));
    }

    @Test
    void yoloModeAllowsAll() {
        PermissionGate gate = PermissionGate.of(PermissionGate.Mode.YOLO);
        assertTrue(gate.allow("write_file", Map.of("path", "x.txt", "content", "hi")));
        assertTrue(gate.allow("bash", Map.of("cmd", "echo hi")));
    }

    @Test
    void askDecisionBlocksExecution() {
        PermissionGate gate = PermissionGate.of(PermissionGate.Mode.DEFAULT);
        assertFalse(gate.allow("write_file", Map.of("path", "x.txt", "content", "hi")));
    }
}
