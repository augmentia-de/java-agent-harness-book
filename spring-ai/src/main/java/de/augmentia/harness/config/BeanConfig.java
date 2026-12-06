package de.augmentia.harness.config;

import de.augmentia.harness.core.DefaultSubAgent;
import de.augmentia.harness.core.MinimalHarness;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.core.PendingApprovalStore;
import de.augmentia.harness.core.PermissionGate;
import de.augmentia.harness.mcp.McpClient;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.model.SpringAiModel;
import de.augmentia.harness.session.SqliteSessionStore;
import de.augmentia.harness.tools.Tools;
import de.augmentia.harness.tools.SpringAiFileSystemTools;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Manual wiring for the Spring AI variant. The agent core stays framework-free;
 * Spring only provides the host, the ChatModel bean and MVC.
 *
 * <p>Keeping the core independent makes the same harness reusable in the plain
 * Java and LangChain4j variants.</p>
 */
@Configuration
public class BeanConfig {

    /** Maps Spring Environment properties to the immutable host config. */
    @Bean
    public AppConfig appConfig(Environment env) {
        return new AppConfig(
                env.getProperty("server.port", Integer.class, 18000),
                env.getProperty("agent.workspace", "workspace"),
                env.getProperty("llm.provider", "fake"),
                env.getProperty("llm.api-key", ""),
                env.getProperty("llm.model", "gpt-4o-mini"),
                env.getProperty("llm.base-url", "https://api.openai.com/v1"),
                env.getProperty("agent.max-turns", Integer.class, 25),
                env.getProperty("agent.max-cost", Double.class, 1.0),
                env.getProperty("agent.compact-at-tokens", Integer.class, 50_000),
                env.getProperty("agent.wall-clock-max-ms", Long.class, 0L),
                env.getProperty("agent.max-retries", Integer.class, 3),
                env.getProperty("agent.retry-backoff-ms", Long.class, 1_000L),
                env.getProperty("agent.permission-mode", "DEFAULT"),
                env.getProperty("agent.approval-timeout-ms", Long.class, 60_000L),
                env.getProperty("agent.db-path", "harness.db"),
                env.getProperty("mcp.endpoint", ""),
                env.getProperty("mcp.trust-tier", "LOCAL"));
    }

    /** Local tools plus an optional MCP client built from configuration. */
    @Bean
    public Tools tools(AppConfig config) {
        Path workspace = Path.of(config.workspace()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(workspace);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot create workspace " + workspace, e);
        }
        McpClient mcp = null;
        if (config.mcpEndpoint() != null && !config.mcpEndpoint().isBlank()) {
            McpClient.TrustTier tier;
            try {
                tier = McpClient.TrustTier.valueOf(config.mcpTrustTier().toUpperCase());
            } catch (RuntimeException e) {
                tier = McpClient.TrustTier.LOCAL;
            }
            mcp = new McpClient(config.mcpEndpoint(), tier);
        }
        return new Tools(workspace, mcp);
    }

    /**
     * Chooses the real Spring AI adapter only when a provider and key are
     * configured; otherwise the deterministic FakeModel keeps the app usable.
     */
    @Bean
    public Model model(AppConfig config, Tools tools,
                       ObjectProvider<ChatModel> chatModelProvider) {
        if ("openai".equalsIgnoreCase(config.provider())
                && config.apiKey() != null
                && !config.apiKey().isBlank()) {
            ChatModel chatModel = chatModelProvider.getIfAvailable();
            if (chatModel != null) {
                return new SpringAiModel(chatModel, tools);
            }
        }
        return new FakeModel();
    }

    @Bean
    public PermissionGate permissionGate(AppConfig config) {
        return PermissionGate.of(config.permissionGateMode());
    }

    /** Spring AI ChatClient with the native @Tool bean for the examples path. */
    @Bean
    public ChatClient chatClient(ChatModel chatModel, SpringAiFileSystemTools tools) {
        return ChatClient.builder(chatModel)
                .defaultTools(tools)
                .build();
    }

    /** Shared approval store; the harness blocks on it for ASK decisions. */
    @Bean
    public PendingApprovalStore pendingApprovalStore(AppConfig config) {
        return new PendingApprovalStore(Duration.ofMillis(config.approvalTimeoutMs()));
    }

    /** Builds the framework-free agent loop and connects the approval handler. */
    @Bean
    public MinimalHarness minimalHarness(Model model, Tools tools, AppConfig config,
                                         PermissionGate permissionGate,
                                         PendingApprovalStore approvals,
                                         SqliteSessionStore sessionStore) {
        MinimalHarness harness = new MinimalHarness(
                model, tools,
                config.maxTurns(), config.maxCost(), config.compactAtTokens(),
                config.wallClockMaxMs(), config.maxRetries(), config.retryBackoffMs(),
                permissionGate);
        harness.setCwd(Path.of(config.workspace()).toAbsolutePath().normalize());
        harness.setApprovalHandler(approvals::await);
        harness.setEventSink(sessionStore::appendEvent);
        return harness;
    }

    /** SQLite session store; relative paths are resolved inside the workspace. */
    @Bean
    public SqliteSessionStore sessionStore(AppConfig config) {
        Path workspace = Path.of(config.workspace()).toAbsolutePath().normalize();
        Path dbPath = Path.of(config.dbPath());
        if (!dbPath.isAbsolute()) {
            dbPath = workspace.resolve(dbPath).normalize();
        }
        return new SqliteSessionStore(dbPath);
    }

    /** Sub-agent bean; Spring calls close() on shutdown. */
    @Bean(destroyMethod = "close")
    public DefaultSubAgent subAgent(Model model, Tools tools, AppConfig config,
                                    PermissionGate permissionGate) {
        return new DefaultSubAgent(model, tools, config.maxTurns(), permissionGate);
    }
}
