package de.augmentia.harness.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.session.EventStore;

import java.io.IOException;
import java.util.Map;

/**
 * Read-only audit endpoint: GET /api/events?limit=50.
 *
 * <p>Events contain metadata only (trace, session, turn, tool, duration,
 * status), never prompts or tool outputs.</p>
 */
public class EventsHandler implements HttpHandler {
    private final EventStore eventStore;

    public EventsHandler(EventStore eventStore) {
        this.eventStore = eventStore;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }
        int limit = 50;
        String rawLimit = HttpJson.queryParam(exchange, "limit");
        if (rawLimit != null && !rawLimit.isBlank()) {
            try {
                limit = Integer.parseInt(rawLimit.trim());
            } catch (NumberFormatException ignored) {
                // Use the default limit.
            }
        }
        HttpJson.writeJson(exchange, 200, Map.of("events", eventStore.listEvents(limit)));
    }
}
