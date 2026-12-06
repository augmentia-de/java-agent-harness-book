package de.augmentia.harness.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.PermissionGate;

import java.io.IOException;
import java.util.Map;

/**
 * Switches the permission mode at runtime (PLAN, DEFAULT, YOLO).
 */
public class PermissionModeHandler implements HttpHandler {
    private final MinimalHarness harness;

    public PermissionModeHandler(MinimalHarness harness) {
        this.harness = harness;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeJson(exchange, 200, Map.of("mode", harness.getPermissionMode()));
            return;
        }
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }

        JsonNode body = HttpJson.MAPPER.readTree(HttpJson.readBody(exchange));
        String mode = body.path("mode").asText("");
        try {
            PermissionGate.Mode parsed = PermissionGate.Mode.valueOf(mode.trim().toUpperCase());
            harness.setPermissionGate(PermissionGate.of(parsed));
            HttpJson.writeJson(exchange, 200, Map.of("mode", parsed.name()));
        } catch (Exception e) {
            HttpJson.writeError(exchange, 400, "Unknown mode: " + mode);
        }
    }
}
