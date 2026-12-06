package de.augmentia.harness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.augmentia.harness.mcp.McpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpClientTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private HttpServer server;
    private String endpoint;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void initializeListAndCallTool() {
        McpClient client = new McpClient(endpoint, McpClient.TrustTier.LOCAL);
        client.initialize();
        assertTrue(client.isInitialized());

        List<McpClient.McpTool> tools = client.listTools();
        assertEquals(2, tools.size());
        assertEquals("echo", tools.getFirst().name());
        assertEquals("hello", client.callTool("echo", Map.of("text", "hello")));
    }

    @Test
    void toolSchemasAreOpenAiCompatible() {
        McpClient client = new McpClient(endpoint, McpClient.TrustTier.LOCAL);
        List<Map<String, Object>> schemas = client.toolSchemas();
        assertEquals(2, schemas.size());
        assertEquals("function", schemas.getFirst().get("type"));
    }

    @Test
    void untrustedBlocksWrite() {
        McpClient client = new McpClient(endpoint, McpClient.TrustTier.UNTRUSTED);
        client.initialize();
        client.listTools();
        assertThrows(SecurityException.class,
                () -> client.callTool("write_file", Map.of("path", "x")));
    }

    @Test
    void verifiedAllowsWrite() {
        McpClient client = new McpClient(endpoint, McpClient.TrustTier.VERIFIED);
        assertEquals("ok", client.callTool("write_file", Map.of("path", "x")));
    }

    @Test
    void exposesToolLookupAndMetadata() {
        McpClient client = new McpClient(endpoint, McpClient.TrustTier.VERIFIED);
        assertTrue(client.hasTool("echo"));
        assertTrue(!client.hasTool("missing"));
        assertEquals(endpoint, client.getEndpoint());
        assertEquals(McpClient.TrustTier.VERIFIED, client.getTrustTier());
        assertEquals(2, client.getTools().size());
        assertEquals("object",
                new McpClient.McpTool("x", "d", null).inputSchema().get("type"));
    }

    @Test
    void protocolErrorBecomesMcpException() {
        McpClient client = new McpClient(endpoint, McpClient.TrustTier.LOCAL);
        assertThrows(McpClient.McpException.class,
                () -> client.callTool("fail", Map.of()));
    }

    private void handle(HttpExchange exchange) throws IOException {
        JsonNode request = MAPPER.readTree(exchange.getRequestBody());
        String method = request.path("method").asText();
        JsonNode id = request.path("id");

        if ("tools/call".equals(method)
                && "fail".equals(request.path("params").path("name").asText())) {
            String response = "{\"jsonrpc\":\"2.0\",\"id\":" + id
                    + ",\"error\":{\"code\":-1,\"message\":\"boom\"}}";
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
            return;
        }

        String result;
        switch (method) {
            case "initialize" -> result = """
                    {"protocolVersion":"2024-11-05","capabilities":{},"serverInfo":{"name":"stub"}}
                    """;
            case "tools/list" -> result = """
                    {"tools":[
                      {"name":"echo","description":"Echo text","inputSchema":{"type":"object","properties":{"text":{"type":"string"}}}},
                      {"name":"write_file","description":"Write a file","inputSchema":{"type":"object"}}
                    ]}
                    """;
            case "tools/call" -> {
                String name = request.path("params").path("name").asText();
                String text = "echo".equals(name) ? "hello" : "ok";
                result = "{\"content\":[{\"type\":\"text\",\"text\":\"" + text + "\"}]}";
            }
            default -> result = "{}";
        }

        String response;
        if (id.isMissingNode() || id.isNull()) {
            response = "{}";
        } else {
            response = "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":" + result + "}";
        }
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
