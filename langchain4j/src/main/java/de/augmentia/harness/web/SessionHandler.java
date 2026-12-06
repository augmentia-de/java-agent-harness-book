package de.augmentia.harness.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.session.Session;
import de.augmentia.harness.session.SessionStore;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Session persistence endpoints.
 */
/**
 * Session persistence endpoints: list, create, load, snapshot, revert, delete.
 *
 * <p>Loading a session copies its messages into the shared harness. The HTTP
 * server is multi-threaded, so all harness mutations are synchronized.</p>
 */
public class SessionHandler implements HttpHandler {
    private final MinimalHarness harness;
    private final SessionStore store;

    public SessionHandler(MinimalHarness harness, SessionStore store) {
        this.harness = harness;
        this.store = store;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String[] parts = exchange.getRequestURI().getPath().split("/");
        // ["", "api", "sessions"] or ["", "api", "sessions", "{id}"] or [..., "{action}"]

        try {
            if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                if (parts.length == 3) {
                    List<Map<String, Object>> sessions = new ArrayList<>();
                    for (Session session : store.list()) {
                        sessions.add(summary(session));
                    }
                    HttpJson.writeJson(exchange, 200, Map.of("sessions", sessions));
                    return;
                }
                if (parts.length == 4) {
                    String id = id(parts[3]);
                    Session session = store.load(id).orElse(null);
                    if (session == null) {
                        HttpJson.writeError(exchange, 404, "Unknown session: " + id);
                        return;
                    }
                    HttpJson.writeJson(exchange, 200, session);
                    return;
                }
                HttpJson.writeError(exchange, 404, "Not found");
                return;
            }

            if ("DELETE".equalsIgnoreCase(exchange.getRequestMethod()) && parts.length == 4) {
                store.delete(id(parts[3]));
                HttpJson.writeJson(exchange, 200, Map.of("ok", true));
                return;
            }

            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                HttpJson.writeError(exchange, 405, "Method not allowed");
                return;
            }

            if (parts.length == 3) {
                JsonNode body = readJson(exchange);
                String title = body.path("title").asText("");
                if (title.isBlank()) {
                    title = "Session " + System.currentTimeMillis();
                }
                long now = System.currentTimeMillis();
                Session session;
                synchronized (harness) {
                    session = new Session(
                            java.util.UUID.randomUUID().toString(),
                            title,
                            harness.getMessages(),
                            now,
                            now);
                }
                store.save(session);
                synchronized (harness) {
                    harness.setSessionId(session.id());
                }
                HttpJson.writeJson(exchange, 200, session);
                return;
            }

            if (parts.length == 5 && "load".equals(parts[4])) {
                Session session = store.load(id(parts[3])).orElse(null);
                if (session == null) {
                    HttpJson.writeError(exchange, 404, "Unknown session");
                    return;
                }
                synchronized (harness) {
                    harness.setMessages(session.messages());
                    harness.setSessionId(session.id());
                }
                HttpJson.writeJson(exchange, 200, session);
                return;
            }

            if (parts.length == 5 && "snapshot".equals(parts[4])) {
                Session existing = store.load(id(parts[3])).orElse(null);
                if (existing == null) {
                    HttpJson.writeError(exchange, 404, "Unknown session");
                    return;
                }
                synchronized (harness) {
                    store.save(new Session(
                            existing.id(),
                            existing.title(),
                            harness.getMessages(),
                            existing.createdAt(),
                            System.currentTimeMillis()));
                }
                store.snapshot(existing.id());
                HttpJson.writeJson(exchange, 200, Map.of("ok", true));
                return;
            }

            if (parts.length == 5 && "revert".equals(parts[4])) {
                String id = id(parts[3]);
                store.revert(id);
                Session session = store.load(id).orElse(null);
                if (session == null) {
                    HttpJson.writeError(exchange, 404, "Unknown session");
                    return;
                }
                synchronized (harness) {
                    harness.setMessages(session.messages());
                    harness.setSessionId(session.id());
                }
                HttpJson.writeJson(exchange, 200, session);
                return;
            }

            HttpJson.writeError(exchange, 404, "Not found");
        } catch (IllegalArgumentException e) {
            HttpJson.writeError(exchange, 404, e.getMessage());
        } catch (Exception e) {
            HttpJson.writeError(exchange, 500, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private JsonNode readJson(HttpExchange exchange) throws IOException {
        String body = HttpJson.readBody(exchange);
        return body.isBlank() ? HttpJson.MAPPER.createObjectNode() : HttpJson.MAPPER.readTree(body);
    }

    private String id(String raw) {
        return URLDecoder.decode(raw, StandardCharsets.UTF_8);
    }

    private Map<String, Object> summary(Session session) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", session.id());
        result.put("title", session.title());
        result.put("createdAt", session.createdAt());
        result.put("updatedAt", session.updatedAt());
        result.put("messageCount", session.messages().size());
        return result;
    }
}
