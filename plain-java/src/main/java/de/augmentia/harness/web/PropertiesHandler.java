package de.augmentia.harness.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.config.AppConfig;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.tools.Tools;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Exposes model, limit and runtime status for the property panel.
 */
public class PropertiesHandler implements HttpHandler {
    private final Model model;
    private final AppConfig config;
    private final MinimalHarness harness;
    private final Tools tools;

    public PropertiesHandler(Model model, AppConfig config, MinimalHarness harness, Tools tools) {
        this.model = model;
        this.config = config;
        this.harness = harness;
        this.tools = tools;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("provider", model.getClass().getSimpleName());
        result.put("model", config.modelName());
        result.put("baseUrl", config.baseUrl());
        result.put("maxTurns", config.maxTurns());
        result.put("maxCost", config.maxCost());
        result.put("compactAt", config.compactAtTokens());
        result.put("permissionMode", harness.getPermissionMode());
        result.put("tools", tools == null ? 0 : tools.schemas().size());
        result.put("state", harness.getState());
        result.put("sessionId", harness.getSessionId());
        result.put("traceId", harness.getTraceId());
        result.put("turns", harness.getNTurns());
        result.put("cost", harness.getCost());
        result.put("tokens", harness.getTokens());
        result.put("tokenEstimate", harness.getTokenEstimate());
        result.put("lastRetries", harness.getLastRetries());
        result.put("lastError", harness.getLastError());
        result.put("stuck", harness.getConsecutiveMalformed());
        result.put("messages", harness.getMessages().size());
        result.put("cwd", harness.getCwd().toString());
        HttpJson.writeJson(exchange, 200, result);
    }
}
