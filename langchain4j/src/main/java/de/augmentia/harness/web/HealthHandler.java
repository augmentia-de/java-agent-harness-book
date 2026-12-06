package de.augmentia.harness.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.util.Map;

/**
 * Simple liveness probe used by scripts and integration tests.
 */
public class HealthHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }
        HttpJson.writeJson(exchange, 200, Map.of("status", "ok"));
    }
}
