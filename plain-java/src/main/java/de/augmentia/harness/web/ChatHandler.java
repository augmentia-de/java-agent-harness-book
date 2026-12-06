package de.augmentia.harness.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.MinimalHarness;

import java.io.IOException;
import java.util.Map;

/**
 * Blocking chat endpoint. Requests are serialized on the harness because it
 * owns one shared conversation history.
 */
public class ChatHandler implements HttpHandler {
    private final MinimalHarness harness;

    public ChatHandler(MinimalHarness harness) {
        this.harness = harness;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }
        String body = HttpJson.readBody(exchange);
        String message = "";
        if (!body.isBlank()) {
            try {
                JsonNode node = HttpJson.MAPPER.readTree(body);
                if (node.has("message")) {
                    message = node.get("message").asText("");
                }
            } catch (Exception ignored) {
                // Invalid JSON is handled as an empty message.
            }
        }
        if (message.isBlank()) {
            HttpJson.writeJson(exchange, 200, Map.of("result", "Bitte eine Nachricht eingeben."));
            return;
        }

        try {
            String result;
            synchronized (harness) {
                result = harness.chat(message);
            }
            HttpJson.writeJson(exchange, 200, Map.of("result", result));
        } catch (IllegalStateException e) {
            HttpJson.writeError(exchange, 409, e.getMessage());
        } catch (Exception e) {
            HttpJson.writeError(exchange, 500, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
