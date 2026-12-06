package de.augmentia.harness.web;

import de.augmentia.harness.config.AppConfig;
import de.augmentia.harness.core.ContextDiscovery;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PendingApprovalStore;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.core.SubAgent;
import de.augmentia.harness.mcp.McpClient;
import de.augmentia.harness.session.Session;
import de.augmentia.harness.session.SqliteSessionStore;
import de.augmentia.harness.tools.Tools;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spring MVC host for the same harness capabilities as the plain Java variant.
 *
 * <p>The controller is a thin HTTP adapter. All agent behavior stays in
 * {@link MinimalHarness}; this class only translates JSON, SSE and session
 * operations to host calls.</p>
 */
@RestController
public class HarnessController {
    private static final Pattern CTX_PATTERN = Pattern.compile("<ctx path='([^']+)'>");

    private final Model model;
    private final AppConfig config;
    private final MinimalHarness harness;
    private final Tools tools;
    private final PendingApprovalStore approvals;
    private final SqliteSessionStore sessions;
    private final SubAgent subAgent;
    private final List<Map<String, Object>> subAgentRuns = new CopyOnWriteArrayList<>();

    public HarnessController(Model model, AppConfig config, MinimalHarness harness,
                             Tools tools, PendingApprovalStore approvals,
                             SqliteSessionStore sessions, SubAgent subAgent) {
        this.model = model;
        this.config = config;
        this.harness = harness;
        this.tools = tools;
        this.approvals = approvals;
        this.sessions = sessions;
        this.subAgent = subAgent;
    }

    @GetMapping("/api/health")
    public Map<String, Object> health() {
        return Map.of("status", "ok");
    }

    /** Model, limit and runtime status for the property panel. */
    @GetMapping("/api/properties")
    public Map<String, Object> properties() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("provider", model.getClass().getSimpleName());
        result.put("model", config.modelName());
        result.put("baseUrl", config.baseUrl());
        result.put("maxTurns", config.maxTurns());
        result.put("maxCost", config.maxCost());
        result.put("compactAt", config.compactAtTokens());
        result.put("permissionMode", harness.getPermissionMode());
        result.put("tools", tools.schemas().size());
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
        return result;
    }

    /** Blocking chat endpoint; the harness serializes shared conversation state. */
    @PostMapping("/api/chat")
    public Map<String, Object> chat(@RequestBody Map<String, Object> body) {
        String message = String.valueOf(body.getOrDefault("message", ""));
        if (message.isBlank()) {
            return Map.of("result", "Bitte eine Nachricht eingeben.");
        }
        try {
            String result;
            synchronized (harness) {
                result = harness.chat(message);
            }
            return Map.of("result", result);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        }
    }

    /**
     * SSE streaming via SseEmitter. The model call runs asynchronously and
     * forwards tokens as they arrive.
     */
    @PostMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStreamPost(@RequestBody Map<String, Object> body) {
        return stream(String.valueOf(body.getOrDefault("message", "")));
    }

    @GetMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStreamGet(@RequestParam(defaultValue = "") String message) {
        return stream(message);
    }

    private SseEmitter stream(String message) {
        if (message == null || message.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "message is required");
        }
        SseEmitter emitter = new SseEmitter(120_000L);
        emitter.onTimeout(emitter::complete);
        CompletableFuture.runAsync(() -> model.stream(
                List.of(Map.of("role", "user", "content", message)),
                List.of(),
                new Model.StreamingCallback() {
                    @Override
                    public void onToken(String token) {
                        send(emitter, token);
                    }

                    @Override
                    public void onComplete(Model.Response response) {
                        send(emitter, "[DONE]");
                        emitter.complete();
                    }

                    @Override
                    public void onError(Throwable error) {
                        send(emitter, "ERROR: " + error.getMessage());
                        send(emitter, "[DONE]");
                        emitter.complete();
                    }
                }));
        return emitter;
    }

    private void send(SseEmitter emitter, String data) {
        try {
            emitter.send(SseEmitter.event().data(data));
        } catch (Exception e) {
            emitter.completeWithError(e);
        }
    }

    @GetMapping("/api/context")
    public Map<String, Object> context(@RequestParam(required = false) String cwd) {
        Path path = (cwd == null || cwd.isBlank() || ".".equals(cwd))
                ? harness.getCwd()
                : Path.of(cwd);
        String discovered = ContextDiscovery.discover(path);
        List<String> files = new ArrayList<>();
        Matcher matcher = CTX_PATTERN.matcher(discovered);
        while (matcher.find()) {
            files.add(matcher.group(1));
        }
        return Map.of(
                "cwd", path.toAbsolutePath().normalize().toString(),
                "files", files,
                "content", discovered);
    }

    /** Approval poll endpoint used by the permission dialog. */
    /** Read-only audit events; metadata only, no prompts or tool outputs. */
    @GetMapping("/api/events")
    public Map<String, Object> events(@RequestParam(defaultValue = "50") int limit) {
        return Map.of("events", sessions.listEvents(limit));
    }

    @GetMapping("/api/approvals")
    public Map<String, Object> pendingApprovals() {        return Map.of("pending", approvals.list());
    }

    @PostMapping("/api/approvals/{id}/decide")
    public Map<String, Object> decideApproval(@PathVariable String id,
                                              @RequestBody Map<String, Object> body) {
        boolean approved = Boolean.TRUE.equals(body.get("approved"));
        String argsHash = String.valueOf(body.getOrDefault("argsHash", ""));
        boolean ok = approvals.decide(id, approved, argsHash);
        if (!ok) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Approval not found or hash mismatch");
        }
        return Map.of("ok", true);
    }

    @GetMapping("/api/sessions")
    public Map<String, Object> listSessions() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Session session : sessions.list()) {
            result.add(summary(session));
        }
        return Map.of("sessions", result);
    }

    @GetMapping("/api/sessions/{id}")
    public Session getSession(@PathVariable String id) {
        return sessions.load(id).orElseThrow(() -> notFound("Unknown session: " + id));
    }

    /** Persists the current harness messages as a new session. */
    @PostMapping("/api/sessions")
    public Session createSession(@RequestBody(required = false) Map<String, Object> body) {
        String title = body == null ? "" : String.valueOf(body.getOrDefault("title", ""));
        if (title.isBlank()) {
            title = "Session " + System.currentTimeMillis();
        }
        long now = System.currentTimeMillis();
        Session session;
        synchronized (harness) {
            session = new Session(
                    UUID.randomUUID().toString(),
                    title,
                    harness.getMessages(),
                    now,
                    now);
        }
        sessions.save(session);
        synchronized (harness) {
            harness.setSessionId(session.id());
        }
        return session;
    }

    /** Loads a session into the shared harness. */
    @PostMapping("/api/sessions/{id}/load")
    public Session loadSession(@PathVariable String id) {
        Session session = getSession(id);
        synchronized (harness) {
            harness.setMessages(session.messages());
            harness.setSessionId(session.id());
        }
        return session;
    }

    @PostMapping("/api/sessions/{id}/snapshot")
    public Map<String, Object> snapshotSession(@PathVariable String id) {
        Session existing = getSession(id);
        synchronized (harness) {
            sessions.save(new Session(
                    existing.id(),
                    existing.title(),
                    harness.getMessages(),
                    existing.createdAt(),
                    System.currentTimeMillis()));
        }
        sessions.snapshot(id);
        return Map.of("ok", true);
    }

    @PostMapping("/api/sessions/{id}/revert")
    public Session revertSession(@PathVariable String id) {
        sessions.revert(id);
        Session session = getSession(id);
        synchronized (harness) {
            harness.setMessages(session.messages());
            harness.setSessionId(session.id());
        }
        return session;
    }

    @DeleteMapping("/api/sessions/{id}")
    public Map<String, Object> deleteSession(@PathVariable String id) {
        sessions.delete(id);
        return Map.of("ok", true);
    }

    /** MCP configuration, connection status and discovered tools. */
    @GetMapping("/api/mcp/status")
    public Map<String, Object> mcpStatus() {
        McpClient client = tools.getMcpClient();
        Map<String, Object> result = new LinkedHashMap<>();
        if (client == null) {
            result.put("configured", false);
            result.put("status", "disabled");
            result.put("tools", List.of());
            return result;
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
        return result;
    }

    @GetMapping("/api/subagents")
    public Map<String, Object> subAgents() {
        return Map.of(
                "availableTools", toolNames(),
                "runs", subAgentRuns);
    }

    /** Runs a sub-agent with an allowlist and records the result for the UI. */
    @PostMapping("/api/subagents/run")
    public Map<String, Object> runSubAgent(@RequestBody Map<String, Object> body) {
        String task = String.valueOf(body.getOrDefault("task", ""));
        if (task.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "task is required");
        }
        List<String> allowed = new ArrayList<>();
        if (body.get("allowedTools") instanceof List<?> toolsList) {
            for (Object tool : toolsList) {
                allowed.add(String.valueOf(tool));
            }
        }
        if (allowed.isEmpty()) {
            allowed.add("read_file");
        }

        long started = System.currentTimeMillis();
        try {
            String result = subAgent.execute(task, allowed);
            Map<String, Object> run = Map.of(
                    "task", task,
                    "allowedTools", allowed,
                    "result", result,
                    "durationMs", System.currentTimeMillis() - started,
                    "ok", true);
            subAgentRuns.add(run);
            return run;
        } catch (Exception e) {
            Map<String, Object> run = Map.of(
                    "task", task,
                    "allowedTools", allowed,
                    "error", String.valueOf(e.getMessage()),
                    "durationMs", System.currentTimeMillis() - started,
                    "ok", false);
            subAgentRuns.add(run);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    e.getMessage(), e);
        }
    }

    @GetMapping("/api/permissions")
    public Map<String, Object> permissionMode() {
        return Map.of("mode", harness.getPermissionMode());
    }

    /** Switches the permission mode at runtime. */
    @PostMapping("/api/permissions")
    public Map<String, Object> setPermissionMode(@RequestBody Map<String, Object> body) {
        String mode = String.valueOf(body.getOrDefault("mode", ""));
        try {
            PermissionGate.Mode parsed = PermissionGate.Mode.valueOf(mode.trim().toUpperCase());
            harness.setPermissionGate(PermissionGate.of(parsed));
            return Map.of("mode", parsed.name());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown mode: " + mode);
        }
    }

    @PostMapping("/api/reset")
    public Map<String, Object> reset() {
        harness.reset();
        return Map.of("ok", true, "state", harness.getState());
    }

    @PostMapping("/api/compact")
    public Map<String, Object> compact() {
        harness.compactNow();
        return Map.of(
                "ok", true,
                "messages", harness.getMessages().size(),
                "tokenEstimate", harness.getTokenEstimate());
    }

    private List<String> toolNames() {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> schema : tools.schemas()) {
            if (schema.get("function") instanceof Map<?, ?> function) {
                Object name = function.get("name");
                if (name != null) {
                    names.add(name.toString());
                }
            }
        }
        return names;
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

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
