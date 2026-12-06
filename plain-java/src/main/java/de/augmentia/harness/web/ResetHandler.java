package de.augmentia.harness.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.MinimalHarness;

import java.io.IOException;
import java.util.Map;

/**
 * Clears the current conversation and usage counters.
 */
public class ResetHandler implements HttpHandler {
    private final MinimalHarness harness;

    public ResetHandler(MinimalHarness harness) {
        this.harness = harness;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }
        harness.reset();
        HttpJson.writeJson(exchange, 200, Map.of("ok", true, "state", harness.getState()));
    }
}
