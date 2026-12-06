package de.augmentia.harness.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Host-side authorization gate. The model proposes tool calls; the host decides.
 *
 * <p>Authorization is deliberately not delegated to the model. The gate only
 * classifies tool names conservatively; a dedicated approval flow handles
 * {@link Decision#ASK}.</p>
 */
public interface PermissionGate {

    /**
     * PLAN: read-only tools only.
     * DEFAULT: read-only tools run, write tools require approval.
     * YOLO: everything runs without approval (development only).
     */
    enum Mode { PLAN, DEFAULT, YOLO }

    enum Decision { ALLOW, ASK, DENY }

    /** Returns the host decision for one proposed tool call. */
    Decision check(String toolName, Map<String, Object> args);

    /**
     * Compatibility helper: ASK is treated as "not allowed".
     * The agent loop must call {@link #check(String, Map)} to handle approvals.
     */
    default boolean allow(String toolName, Map<String, Object> args) {
        return check(toolName, args) == Decision.ALLOW;
    }

    /** Returns the configured mode, or {@code null} for custom gates. */
    default Mode mode() {
        return null;
    }

    /** Factory for the default name-based gate. */
    static PermissionGate of(Mode mode) {
        return new DefaultPermissionGate(mode == null ? Mode.DEFAULT : mode);
    }

    /** Called by the harness when a decision is {@link Decision#ASK}. */
    @FunctionalInterface
    interface ApprovalHandler {
        boolean approve(ApprovalRequest request);
    }

    /**
     * Immutable approval request. The hash binds the user's decision to the
     * exact arguments that were displayed.
     */
    record ApprovalRequest(String id, String toolName, Map<String, Object> args, String argsHash) {
        public ApprovalRequest {
            args = args == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(args));
        }

        public static ApprovalRequest of(String toolName, Map<String, Object> args) {
            Map<String, Object> snapshot = args == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(args));
            return new ApprovalRequest(
                    UUID.randomUUID().toString(),
                    toolName,
                    snapshot,
                    ApprovalHash.of(toolName, snapshot));
        }
    }
}

/**
 * Default gate. Read-only detection is intentionally conservative and based on
 * tool names because the host cannot inspect arbitrary MCP implementations.
 */
class DefaultPermissionGate implements PermissionGate {
    private final Mode mode;

    DefaultPermissionGate(Mode mode) {
        this.mode = mode;
    }

    @Override
    public Decision check(String toolName, Map<String, Object> args) {
        if (mode == Mode.YOLO) {
            return Decision.ALLOW;
        }
        if (mode == Mode.PLAN) {
            return isReadOnly(toolName) ? Decision.ALLOW : Decision.DENY;
        }
        // DEFAULT: reads are safe, writes need an explicit human decision.
        return isReadOnly(toolName) ? Decision.ALLOW : Decision.ASK;
    }

    @Override
    public Mode mode() {
        return mode;
    }

    /** Only explicit read-style tools are considered safe in PLAN mode. */
    private boolean isReadOnly(String toolName) {
        if (toolName == null) {
            return false;
        }
        return toolName.startsWith("read_")
                || toolName.equals("list_files")
                || toolName.equals("search_documents")
                || toolName.equals("describe_table");
    }
}
