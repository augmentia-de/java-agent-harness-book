package de.augmentia.harness.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.mcp.McpClient;
import de.augmentia.harness.tools.Tools;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reports MCP configuration, connection status and discovered tools.
 */
public class McpHandler implements HttpHandler {
    private final Tools tools;

    public McpHandler(Tools tools) {
        this.tools = tools;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }

        McpClient client = tools.getMcpClient();
        Map<String, Object> result = new LinkedHashMap<>();
        if (client == null) {
            result.put("configured", false);
            result.put("status", "disabled");
            result.put("tools", List.of());
            HttpJson.writeJson(exchange, 200, result);
            return;
        }

        result.put("configured", true);
        result.put("endpoint", client.getEndpoint());
        result.put("trustTier", client.getTrustTier().name());
        try {
            client.initialize();
            List<McpClient.McpTool> discovered = client.listTools();
            List<Map<String, Object>> toolInfo = new ArrayList<>();
            for (McpClient.McpTool tool : discovered) {
                toolInfo.add(Map.of("name", tool.name(), "description", tool.description()));
            }
            result.put("status", "ready");
            result.put("initialized", client.isInitialized());
            result.put("tools", toolInfo);
            result.put("toolCount", toolInfo.size());
        } catch (Exception e) {
            result.put("status", "error");
            result.put("initialized", client.isInitialized());
            result.put("error", e.getMessage());
            result.put("tools", List.of());
        }
        HttpJson.writeJson(exchange, 200, result);
    }
}
