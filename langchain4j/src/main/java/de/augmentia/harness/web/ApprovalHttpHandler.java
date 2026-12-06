package de.augmentia.harness.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.PendingApprovalStore;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * GET /api/approvals lists pending requests.
 * POST /api/approvals/{id}/decide decides one with {"approved":true,"argsHash":"..."}.
 */
/**
 * Approval endpoints used by the permission dialog.
 *
 * <p>GET lists pending requests; POST decides one with the argument hash that
 * was displayed to the user.</p>
 */
public class ApprovalHttpHandler implements HttpHandler {
    private final PendingApprovalStore store;

    public ApprovalHttpHandler(PendingApprovalStore store) {
        this.store = store;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String[] parts = exchange.getRequestURI().getPath().split("/");

        if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeJson(exchange, 200, Map.of("pending", store.list()));
            return;
        }

        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }

        // ["", "api", "approvals", "{id}", "decide"]
        if (parts.length != 5 || !"decide".equals(parts[4])) {
            HttpJson.writeError(exchange, 404, "Not found");
            return;
        }
        String id = URLDecoder.decode(parts[3], StandardCharsets.UTF_8);

        JsonNode body = HttpJson.MAPPER.readTree(HttpJson.readBody(exchange));
        boolean approved = body.path("approved").asBoolean(false);
        String argsHash = body.path("argsHash").asText("");

        boolean ok = store.decide(id, approved, argsHash);
        HttpJson.writeJson(exchange, ok ? 200 : 409, Map.of("ok", ok));
    }
}
