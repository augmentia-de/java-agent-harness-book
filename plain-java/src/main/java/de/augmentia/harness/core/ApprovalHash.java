package de.augmentia.harness.core;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * Binds an approval to the exact arguments that were shown to the user.
 * This prevents TOCTOU changes between dialog and execution.
 *
 * <p>The map is sorted before hashing so logically identical arguments produce
 * the same hash regardless of insertion order.</p>
 */
public final class ApprovalHash {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ApprovalHash() {
    }

    /** Returns a stable SHA-256 hash over tool name and canonicalized args. */
    public static String of(String toolName, Map<String, Object> args) {
        try {
            String canonical = JSON.writeValueAsString(
                    new TreeMap<>(args == null ? Map.of() : args));
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    (toolName + "|" + canonical).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot hash approval request", e);
        }
    }
}
