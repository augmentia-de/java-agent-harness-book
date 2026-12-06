package de.augmentia.harness;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Full Spring Boot context with the real MVC stack and the FakeModel.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IntegrationTest {
    private static final Path DB = Path.of("target",
            "spring-ai-test-" + UUID.randomUUID() + ".db").toAbsolutePath();

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("agent.db-path", DB::toString);
        registry.add("llm.provider", () -> "fake");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @TempDir
    Path tempDir;

    @AfterEach
    void resetPermissionMode() {
        restTemplate.exchange("/api/permissions", HttpMethod.POST,
                json(Map.of("mode", "DEFAULT")), Map.class);
    }

    @Test
    void healthEndpoint() {
        ResponseEntity<Map> response = restTemplate.getForEntity("/api/health", Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("ok", response.getBody().get("status"));
    }

    @Test
    void propertiesEndpoint() {
        ResponseEntity<Map> response = restTemplate.getForEntity("/api/properties", Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("FakeModel", response.getBody().get("provider"));
        assertEquals("DEFAULT", response.getBody().get("permissionMode"));
    }

    @Test
    void chatEndpoint() {
        ResponseEntity<Map> response = restTemplate.postForEntity(
                "/api/chat", json(Map.of("message", "Hallo")), Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("Fake response", response.getBody().get("result"));
    }

    @Test
    void streamingEndpoint() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "/api/chat/stream?message=Hallo", String.class);
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("[DONE]"));
    }

    @Test
    void contextEndpoint() throws Exception {
        Files.writeString(tempDir.resolve("AGENTS.md"), "integration rules");
        String cwd = tempDir.toString();
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/context?cwd=" + cwd, Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().get("files").toString().contains("AGENTS.md"));
    }

    @Test
    void sessionEndpoints() {
        restTemplate.postForEntity("/api/chat", json(Map.of("message", "Hallo")), Map.class);

        ResponseEntity<Map> created = restTemplate.postForEntity(
                "/api/sessions", json(Map.of("title", "Test session")), Map.class);
        assertEquals(200, created.getStatusCode().value());
        String id = String.valueOf(created.getBody().get("id"));

        ResponseEntity<Map> list = restTemplate.getForEntity("/api/sessions", Map.class);
        assertTrue(list.getBody().get("sessions").toString().contains("Test session"));

        ResponseEntity<Map> loaded = restTemplate.postForEntity(
                "/api/sessions/" + id + "/load", json(Map.of()), Map.class);
        assertEquals(200, loaded.getStatusCode().value());

        ResponseEntity<Map> snapshot = restTemplate.postForEntity(
                "/api/sessions/" + id + "/snapshot", json(Map.of()), Map.class);
        assertEquals(200, snapshot.getStatusCode().value());

        ResponseEntity<Map> reverted = restTemplate.postForEntity(
                "/api/sessions/" + id + "/revert", json(Map.of()), Map.class);
        assertEquals(200, reverted.getStatusCode().value());
    }

    @Test
    void eventsEndpointExposesAuditMetadata() {
        restTemplate.postForEntity("/api/chat", json(Map.of("message", "Hallo")), Map.class);
        ResponseEntity<Map> response = restTemplate.getForEntity("/api/events?limit=20", Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().get("events").toString().contains("run_start"));
    }

    @Test
    void mcpStatusEndpoint() {
        ResponseEntity<Map> response = restTemplate.getForEntity("/api/mcp/status", Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertEquals(false, response.getBody().get("configured"));
        assertEquals("disabled", response.getBody().get("status"));
    }

    @Test
    void subAgentEndpointListsTools() {
        ResponseEntity<Map> response = restTemplate.getForEntity("/api/subagents", Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().get("availableTools").toString().contains("read_file"));
    }

    @Test
    void permissionEndpointUpdatesMode() {
        ResponseEntity<Map> response = restTemplate.exchange(
                "/api/permissions",
                HttpMethod.POST,
                json(Map.of("mode", "PLAN")),
                Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("PLAN", response.getBody().get("mode"));
    }

    private HttpEntity<Map<String, Object>> json(Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }
}
