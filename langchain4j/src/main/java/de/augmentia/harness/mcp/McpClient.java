package de.augmentia.harness.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Minimal MCP client over HTTP using JSON-RPC 2.0.
 *
 * <p>Only the three calls needed by the harness are implemented:
 * {@code initialize}, {@code tools/list} and {@code tools/call}. Trust tiers
 * are enforced client-side before a write-like tool is sent to the server.</p>
 */
public class McpClient {

    /**
     * LOCAL: trusted local server.
     * VERIFIED: remote server with verified identity.
     * UNTRUSTED: read-only usage; write-like tool names are blocked.
     */
    public enum TrustTier {
        LOCAL,
        VERIFIED,
        UNTRUSTED
    }

    public record McpTool(String name, String description, Map<String, Object> inputSchema) {
        public McpTool {
            inputSchema = inputSchema == null ? Map.of("type", "object") : inputSchema;
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String endpoint;
    private final TrustTier trustTier;
    private final HttpClient http;
    private final AtomicLong ids = new AtomicLong();

    private volatile boolean initialized;
    private volatile List<McpTool> tools = List.of();

    public McpClient(String endpoint, TrustTier trustTier) {
        this.endpoint = endpoint;
        this.trustTier = trustTier == null ? TrustTier.LOCAL : trustTier;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    /** Performs the MCP handshake once per client instance. */
    public synchronized void initialize() {
        if (initialized) {
            return;
        }

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", "2024-11-05");
        params.put("capabilities", Map.of());
        params.put("clientInfo", Map.of("name", "mein-coding-agent", "version", "0.1"));

        sendRequest("initialize", params);
        // The initialized notification is part of the MCP lifecycle.
        sendNotification("notifications/initialized", Map.of());
        initialized = true;
    }

    /** Discovers and caches the server's tool definitions. */
    public synchronized List<McpTool> listTools() {
        initialize();
        JsonNode result = sendRequest("tools/list", Map.of());

        List<McpTool> discovered = new ArrayList<>();
        for (JsonNode tool : result.path("tools")) {
            String name = tool.path("name").asText();
            String description = tool.path("description").asText("");
            Map<String, Object> schema = MAPPER.convertValue(
                    tool.path("inputSchema"),
                    new TypeReference<Map<String, Object>>() {
                    });
            discovered.add(new McpTool(name, description, schema));
        }
        this.tools = List.copyOf(discovered);
        return this.tools;
    }

    /**
     * Calls a tool and flattens text content into a single string.
     * UNTRUSTED servers are blocked before the network call for write actions.
     */
    public synchronized String callTool(String name, Map<String, Object> args) {
        initialize();
        if (trustTier == TrustTier.UNTRUSTED && isWriteAction(name)) {
            throw new SecurityException(
                    "UNTRUSTED MCP server may not perform write action: " + name);
        }

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", name);
        params.put("arguments", args == null ? Map.of() : args);

        JsonNode result = sendRequest("tools/call", params);
        StringBuilder text = new StringBuilder();
        for (JsonNode content : result.path("content")) {
            if ("text".equals(content.path("type").asText())) {
                text.append(content.path("text").asText());
            }
        }
        return text.isEmpty() ? result.toString() : text.toString();
    }

    /** Returns OpenAI-compatible function schemas for all cached MCP tools. */
    public List<Map<String, Object>> toolSchemas() {
        if (tools.isEmpty()) {
            listTools();
        }

        List<Map<String, Object>> schemas = new ArrayList<>();
        for (McpTool tool : tools) {
            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", tool.name());
            function.put("description", tool.description());
            function.put("parameters", tool.inputSchema());

            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "function");
            schema.put("function", function);
            schemas.add(schema);
        }
        return schemas;
    }

    /** Lazily discovers tools and checks whether a name is exposed. */
    public boolean hasTool(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        if (tools.isEmpty()) {
            try {
                listTools();
            } catch (RuntimeException e) {
                return false;
            }
        }
        return tools.stream().anyMatch(tool -> tool.name().equals(name));
    }

    public TrustTier getTrustTier() {
        return trustTier;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public List<McpTool> getTools() {
        return tools;
    }

    /** Sends a JSON-RPC request and unwraps the result or protocol error. */
    private JsonNode sendRequest(String method, Object params) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("id", ids.incrementAndGet());
        request.put("method", method);
        request.put("params", params);

        JsonNode response = post(request);
        if (response.has("error")) {
            throw new McpException("MCP error for " + method + ": " + response.path("error"));
        }
        return response.path("result");
    }

    /** Sends a fire-and-forget JSON-RPC notification. */
    private void sendNotification(String method, Object params) {
        Map<String, Object> notification = new LinkedHashMap<>();
        notification.put("jsonrpc", "2.0");
        notification.put("method", method);
        notification.put("params", params);
        post(notification);
    }

    /** Low-level HTTP POST; empty bodies are valid for notifications. */
    private JsonNode post(Map<String, Object> payload) {
        try {
            String body = MAPPER.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new McpException("MCP HTTP " + response.statusCode() + ": " + response.body());
            }
            if (response.body() == null || response.body().isBlank()) {
                return MAPPER.createObjectNode();
            }
            return MAPPER.readTree(response.body());
        } catch (McpException e) {
            throw e;
        } catch (Exception e) {
            throw new McpException("MCP request failed: " + e.getMessage(), e);
        }
    }

    /** Conservative name heuristic; false negatives are safer than false positives. */
    private boolean isWriteAction(String toolName) {
        String name = toolName == null ? "" : toolName.toLowerCase();
        return name.contains("write")
                || name.contains("delete")
                || name.contains("create")
                || name.contains("edit")
                || name.contains("update")
                || name.contains("remove")
                || name.contains("execute")
                || name.contains("run")
                || name.contains("move")
                || name.contains("mkdir")
                || name.contains("rename");
    }

    public static class McpException extends RuntimeException {
        public McpException(String message) {
            super(message);
        }

        public McpException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
