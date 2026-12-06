package de.augmentia.harness;

import com.sun.net.httpserver.HttpServer;
import de.augmentia.harness.config.AppConfig;
import de.augmentia.harness.core.DefaultSubAgent;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PendingApprovalStore;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.mcp.McpClient;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.model.OpenAiModel;
import de.augmentia.harness.session.SqliteSessionStore;
import de.augmentia.harness.tools.Tools;
import de.augmentia.harness.web.ApprovalHttpHandler;
import de.augmentia.harness.web.ChatHandler;
import de.augmentia.harness.web.ChatStreamHandler;
import de.augmentia.harness.web.CompactHandler;
import de.augmentia.harness.web.ContextHandler;
import de.augmentia.harness.web.EventsHandler;
import de.augmentia.harness.web.HealthHandler;
import de.augmentia.harness.web.McpHandler;
import de.augmentia.harness.web.PermissionModeHandler;
import de.augmentia.harness.web.PropertiesHandler;
import de.augmentia.harness.web.ResetHandler;
import de.augmentia.harness.web.SessionHandler;
import de.augmentia.harness.web.StaticFileHandler;
import de.augmentia.harness.web.SubAgentHandler;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Executors;

/**
 * Plain-Java entry point. All dependencies are wired manually.
 *
 * <p>Startup order matters: configuration, optional MCP client, tool surface,
 * model adapter, harness, persistence, sub-agent, then HTTP contexts.</p>
 */
public class HarnessApplication {

    public static void main(String[] args) throws IOException {
        // Environment variables override application.properties (see AppConfig).
        AppConfig config = AppConfig.load();
        Path workspace = Path.of(config.workspace()).toAbsolutePath().normalize();
        Files.createDirectories(workspace);

        // MCP is optional. An empty endpoint keeps the client disabled.
        McpClient mcpClient = null;
        if (config.mcpEndpoint() != null && !config.mcpEndpoint().isBlank()) {
            McpClient.TrustTier tier;
            try {
                tier = McpClient.TrustTier.valueOf(config.mcpTrustTier().toUpperCase());
            } catch (RuntimeException e) {
                tier = McpClient.TrustTier.LOCAL;
            }
            mcpClient = new McpClient(config.mcpEndpoint(), tier);
        }

        Tools tools = new Tools(workspace, mcpClient);
        PermissionGate gate = PermissionGate.of(config.permissionGateMode());

        // The default is a deterministic FakeModel so the UI works without a key.
        Model model;
        if ("openai".equalsIgnoreCase(config.provider())
                && config.apiKey() != null
                && !config.apiKey().isBlank()) {
            model = new OpenAiModel(config.apiKey(), config.modelName(), config.baseUrl());
        } else {
            model = new FakeModel();
            if (!"fake".equalsIgnoreCase(config.provider())) {
                System.out.println("No API key configured; falling back to FakeModel.");
            }
        }

        MinimalHarness harness = new MinimalHarness(
                model, tools,
                config.maxTurns(), config.maxCost(), config.compactAtTokens(),
                config.wallClockMaxMs(), config.maxRetries(), config.retryBackoffMs(),
                gate);
        harness.setCwd(workspace);

        // Approval requests block the agent thread until the UI decides.
        PendingApprovalStore approvals = new PendingApprovalStore(
                Duration.ofMillis(config.approvalTimeoutMs()));
        harness.setApprovalHandler(approvals::await);

        SqliteSessionStore sessionStore = new SqliteSessionStore(resolveDbPath(config, workspace));
        harness.setEventSink(sessionStore::appendEvent);
        DefaultSubAgent subAgent = new DefaultSubAgent(model, tools, config.maxTurns(), gate);

        // Longest-prefix matching makes /api/chat/stream win over /api/chat.
        HttpServer server = HttpServer.create(new InetSocketAddress(config.port()), 0);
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
        server.createContext("/api/permissions", new PermissionModeHandler(harness));
        server.createContext("/api/reset", new ResetHandler(harness));
        server.createContext("/api/compact", new CompactHandler(harness));
        server.createContext("/", new StaticFileHandler());
        server.setExecutor(Executors.newFixedThreadPool(8));

        // Stop the HTTP server and the sub-agent executor on Ctrl+C.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            subAgent.close();
        }));

        server.start();
        System.out.println("Mein Coding Agent gestartet auf http://localhost:" + config.port());
        System.out.println("Workspace: " + workspace);
        System.out.println("Provider: " + model.getClass().getSimpleName());
        System.out.println("Permission mode: " + harness.getPermissionMode());
        System.out.println("MCP: " + (mcpClient == null ? "disabled" : mcpClient.getEndpoint()));
    }

    /** Relative database paths belong to the workspace, not the process cwd. */
    private static Path resolveDbPath(AppConfig config, Path workspace) {
        Path dbPath = Path.of(config.dbPath());
        return dbPath.isAbsolute() ? dbPath : workspace.resolve(dbPath).normalize();
    }
}
