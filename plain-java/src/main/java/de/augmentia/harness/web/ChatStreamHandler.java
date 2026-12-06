package de.augmentia.harness.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.Model;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Plain-Java SSE endpoint: GET/POST /api/chat/stream.
 *
 * <p>This endpoint streams the model output directly; the full agent loop with
 * tools is served by {@link ChatHandler}.</p>
 */
public class ChatStreamHandler implements HttpHandler {
    private final Model model;

    public ChatStreamHandler(Model model) {
        this.model = model;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String message;
        if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            String query = exchange.getRequestURI().getQuery();
            message = "";
            if (query != null) {
                for (String part : query.split("&")) {
                    if (part.startsWith("message=")) {
                        message = URLDecoder.decode(part.substring(8), StandardCharsets.UTF_8);
                    }
                }
            }
        } else if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            message = HttpJson.MAPPER.readTree(HttpJson.readBody(exchange))
                    .path("message").asText("");
        } else {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }

        if (message.isBlank()) {
            HttpJson.writeError(exchange, 400, "message is required");
            return;
        }

        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.sendResponseHeaders(200, 0);

        try (OutputStream out = exchange.getResponseBody()) {
            AtomicBoolean finished = new AtomicBoolean(false);
            model.stream(List.of(Map.of("role", "user", "content", message)), List.of(),
                    new Model.StreamingCallback() {
                        @Override
                        public void onToken(String token) {
                            if (finished.get()) {
                                return;
                            }
                            writeSse(out, token);
                        }

                        @Override
                        public void onComplete(Model.Response response) {
                            if (finished.compareAndSet(false, true)) {
                                writeSse(out, "[DONE]");
                            }
                        }

                        @Override
                        public void onError(Throwable error) {
                            if (finished.compareAndSet(false, true)) {
                                writeSse(out, "ERROR: " + error.getMessage());
                                writeSse(out, "[DONE]");
                            }
                        }
                    });
        }
    }

    private void writeSse(OutputStream out, String data) {
        try {
            String safe = data.replace("\r", "").replace("\n", "\\n");
            out.write(("data: " + safe + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException e) {
            throw new RuntimeException("SSE write failed", e);
        }
    }
}
