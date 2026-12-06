package de.augmentia.harness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import de.augmentia.harness.config.AppConfig;
import de.augmentia.harness.core.DefaultSubAgent;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PendingApprovalStore;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.session.SqliteSessionStore;
import de.augmentia.harness.tools.Tools;
import de.augmentia.harness.web.ApprovalHttpHandler;
import de.augmentia.harness.web.ChatHandler;
import de.augmentia.harness.web.ChatStreamHandler;
import de.augmentia.harness.web.ContextHandler;
import de.augmentia.harness.web.EventsHandler;
import de.augmentia.harness.web.HealthHandler;
import de.augmentia.harness.web.McpHandler;
import de.augmentia.harness.web.PropertiesHandler;
import de.augmentia.harness.web.SessionHandler;
import de.augmentia.harness.web.StaticFileHandler;
import de.augmentia.harness.web.SubAgentHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Starts the real HttpServer on an ephemeral port and uses the JDK HttpClient.
 */
class IntegrationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    private HttpServer server;
    private DefaultSubAgent subAgent;
    private HttpClient client;
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        Files.writeString(tempDir.resolve("AGENTS.md"), "integration rules");

        Model model = new FakeModel();
        Tools tools = new Tools(tempDir);
        PermissionGate gate = PermissionGate.of(PermissionGate.Mode.DEFAULT);
        MinimalHarness harness = new MinimalHarness(
                model, tools, 25, 1.0, 50_000, 0, 3, 1, gate);
        harness.setCwd(tempDir);

        Path db = tempDir.resolve("sessions.db");
        SqliteSessionStore sessionStore = new SqliteSessionStore(db);
        harness.setEventSink(sessionStore::appendEvent);
        subAgent = new DefaultSubAgent(model, tools, 10, gate);
        PendingApprovalStore approvals = new PendingApprovalStore(Duration.ofSeconds(2));

        AppConfig config = new AppConfig(
                0, tempDir.toString(), "fake", "", "gpt-4o-mini", "https://api.openai.com/v1",
                25, 1.0, 50_000, 0, 3, 1,
                "DEFAULT", 60_000L, db.toString(), "", "LOCAL");

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/health", new HealthHandler());
        server.createContext("/api/properties", new PropertiesHandler(model, config, harness, tools));
        server.createContext("/api/chat/stream", new ChatStreamHandler(model));
        server.createContext("/api/chat", new ChatHandler(harness));
        server.createContext("/api/context", new ContextHandler(harness));
        server.createContext("/api/events", new EventsHandler(sessionStore));
        server.createContext("/api/approvals", new ApprovalHttpHandler(approvals));
        server.createContext("/api/sessions", new SessionHandler(harness, sessionStore));
        server.createContext("/api/mcp", new McpHandler(tools));
        server.createContext("/api/subagents", new SubAgentHandler(subAgent, tools));
        server.createContext("/", new StaticFileHandler());
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();

        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
        if (subAgent != null) {
            subAgent.close();
        }
    }

    @Test
    void healthEndpoint() throws Exception {
        HttpResponse<String> response = get("/api/health");
        assertEquals(200, response.statusCode());
        assertEquals("ok", MAPPER.readTree(response.body()).path("status").asText());
    }

    @Test
    void propertiesEndpoint() throws Exception {
        HttpResponse<String> response = get("/api/properties");
        assertEquals(200, response.statusCode());
        JsonNode json = MAPPER.readTree(response.body());
        assertEquals("FakeModel", json.path("provider").asText());
        assertEquals("DEFAULT", json.path("permissionMode").asText());
    }

    @Test
    void chatEndpoint() throws Exception {
        HttpResponse<String> response = post("/api/chat", "{\"message\":\"Hallo\"}");
        assertEquals(200, response.statusCode());
        assertEquals("Fake response",
                MAPPER.readTree(response.body()).path("result").asText());
    }

    @Test
    void streamingEndpointEmitsSse() throws Exception {
        HttpResponse<String> response = get("/api/chat/stream?message=Hallo");
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("data:"));
        assertTrue(response.body().contains("[DONE]"));
    }

    @Test
    void contextEndpoint() throws Exception {
        String cwd = URLEncoder.encode(tempDir.toString(), StandardCharsets.UTF_8);
        HttpResponse<String> response = get("/api/context?cwd=" + cwd);
        assertEquals(200, response.statusCode());
        JsonNode json = MAPPER.readTree(response.body());
        assertTrue(json.path("files").toString().contains("AGENTS.md"));
    }

    @Test
    void sessionEndpoints() throws Exception {
        post("/api/chat", "{\"message\":\"Hallo\"}");

        HttpResponse<String> created = post("/api/sessions", "{\"title\":\"Test session\"}");
        assertEquals(200, created.statusCode());
        String id = MAPPER.readTree(created.body()).path("id").asText();

        HttpResponse<String> list = get("/api/sessions");
        assertTrue(list.body().contains("Test session"));

        HttpResponse<String> loaded = post("/api/sessions/" + id + "/load", "{}");
        assertEquals(200, loaded.statusCode());
        assertTrue(loaded.body().contains("Test session"));

        HttpResponse<String> snapshot = post("/api/sessions/" + id + "/snapshot", "{}");
        assertEquals(200, snapshot.statusCode());

        HttpResponse<String> reverted = post("/api/sessions/" + id + "/revert", "{}");
        assertEquals(200, reverted.statusCode());
    }

    @Test
    void eventsEndpointExposesAuditMetadata() throws Exception {
        post("/api/chat", "{\"message\":\"Hallo\"}");
        HttpResponse<String> response = get("/api/events?limit=20");
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("run_start"));
        assertTrue(response.body().contains("model_call"));
    }

    @Test
    void mcpStatusEndpoint() throws Exception {
        HttpResponse<String> response = get("/api/mcp/status");
        assertEquals(200, response.statusCode());
        JsonNode json = MAPPER.readTree(response.body());
        assertEquals(false, json.path("configured").asBoolean());
        assertEquals("disabled", json.path("status").asText());
    }

    @Test
    void subAgentEndpointListsTools() throws Exception {
        HttpResponse<String> response = get("/api/subagents");
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("read_file"));
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Accept", "application/json")
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
