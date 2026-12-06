package de.augmentia.harness.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.SubAgent;
import de.augmentia.harness.tools.Tools;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Lists available tools and runs sub-agent tasks with an allowlist.
 */
public class SubAgentHandler implements HttpHandler {
    private final SubAgent subAgent;
    private final Tools tools;
    private final List<Map<String, Object>> runs = new CopyOnWriteArrayList<>();

    public SubAgentHandler(SubAgent subAgent, Tools tools) {
        this.subAgent = subAgent;
        this.tools = tools;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeJson(exchange, 200, Map.of(
                    "availableTools", toolNames(),
                    "runs", runs));
            return;
        }

        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())
                || !path.endsWith("/run")) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }

        JsonNode body = HttpJson.MAPPER.readTree(HttpJson.readBody(exchange));
        String task = body.path("task").asText("");
        if (task.isBlank()) {
            HttpJson.writeError(exchange, 400, "task is required");
            return;
        }

        List<String> allowed = new ArrayList<>();
        for (JsonNode node : body.path("allowedTools")) {
            allowed.add(node.asText());
        }
        if (allowed.isEmpty()) {
            allowed.add("read_file");
        }

        long started = System.currentTimeMillis();
        try {
            String result = subAgent.execute(task, allowed);
            long duration = System.currentTimeMillis() - started;
            Map<String, Object> run = Map.of(
                    "task", task,
                    "allowedTools", allowed,
                    "result", result,
                    "durationMs", duration,
                    "ok", true);
            runs.add(run);
            HttpJson.writeJson(exchange, 200, run);
        } catch (Exception e) {
            Map<String, Object> run = Map.of(
                    "task", task,
                    "allowedTools", allowed,
                    "error", e.getMessage(),
                    "durationMs", System.currentTimeMillis() - started,
                    "ok", false);
            runs.add(run);
            HttpJson.writeError(exchange, 500, e.getMessage());
        }
    }

    private List<String> toolNames() {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> schema : tools.schemas()) {
            Object function = schema.get("function");
            if (function instanceof Map<?, ?> map) {
                Object name = map.get("name");
                if (name != null) {
                    names.add(name.toString());
                }
            }
        }
        return names;
    }
}
