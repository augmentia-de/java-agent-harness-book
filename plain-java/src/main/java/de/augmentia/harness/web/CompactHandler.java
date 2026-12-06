package de.augmentia.harness.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.MinimalHarness;

import java.io.IOException;
import java.util.Map;

/**
 * Forces context compaction on demand (useful for demos and tests).
 */
public class CompactHandler implements HttpHandler {
    private final MinimalHarness harness;

    public CompactHandler(MinimalHarness harness) {
        this.harness = harness;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }
        try {
            harness.compactNow();
            HttpJson.writeJson(exchange, 200, Map.of(
                    "ok", true,
                    "messages", harness.getMessages().size(),
                    "tokenEstimate", harness.getTokenEstimate()));
        } catch (Exception e) {
            HttpJson.writeError(exchange, 500, e.getMessage());
        }
    }
}
