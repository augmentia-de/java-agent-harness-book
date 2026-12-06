package de.augmentia.harness.config;

import de.augmentia.harness.core.PermissionGate;

import java.util.Properties;

/**
 * Immutable runtime configuration.
 *
 * <p>Resolution order: environment variable, then {@code application.properties}
 * on the classpath, then the hard-coded default. This keeps local runs simple
 * while allowing the start scripts to override everything through {@code .env}.</p>
 */
public record AppConfig(
        int port,
        String workspace,
        String provider,
        String apiKey,
        String modelName,
        String baseUrl,
        int maxTurns,
        double maxCost,
        int compactAtTokens,
        long wallClockMaxMs,
        int maxRetries,
        long retryBackoffMs,
        String permissionMode,
        long approvalTimeoutMs,
        String dbPath,
        String mcpEndpoint,
        String mcpTrustTier
) {

    /** Loads the classpath properties and applies environment overrides. */
    public static AppConfig load() {
        Properties props = new Properties();
        try (var in = AppConfig.class.getResourceAsStream("/application.properties")) {
            if (in != null) {
                props.load(in);
            }
        } catch (Exception ignored) {
            // Configuration is optional; defaults below keep the harness runnable.
        }

        return new AppConfig(
                intProp(props, "server.port", "SERVER_PORT", "18000"),
                strProp(props, "agent.workspace", "AGENT_WORKSPACE", "workspace"),
                strProp(props, "llm.provider", "LLM_PROVIDER", "fake"),
                strProp(props, "llm.api-key", "OPENAI_API_KEY", ""),
                strProp(props, "llm.model", "OPENAI_MODEL", "gpt-4o-mini"),
                strProp(props, "llm.base-url", "OPENAI_BASE_URL", "https://api.openai.com/v1"),
                intProp(props, "agent.max-turns", "AGENT_MAX_TURNS", "25"),
                doubleProp(props, "agent.max-cost", "AGENT_MAX_COST", "1.0"),
                intProp(props, "agent.compact-at-tokens", "AGENT_COMPACT_AT", "50000"),
                longProp(props, "agent.wall-clock-max-ms", "AGENT_WALL_CLOCK", "0"),
                intProp(props, "agent.max-retries", "AGENT_MAX_RETRIES", "3"),
                longProp(props, "agent.retry-backoff-ms", "AGENT_RETRY_BACKOFF", "1000"),
                strProp(props, "agent.permission-mode", "AGENT_PERMISSION_MODE", "DEFAULT"),
                longProp(props, "agent.approval-timeout-ms", "AGENT_APPROVAL_TIMEOUT", "60000"),
                strProp(props, "agent.db-path", "AGENT_DB_PATH", "harness.db"),
                strProp(props, "mcp.endpoint", "MCP_ENDPOINT", ""),
                strProp(props, "mcp.trust-tier", "MCP_TRUST_TIER", "LOCAL")
        );
    }

    /** Parses the permission mode defensively; unknown values fail closed to DEFAULT. */
    public PermissionGate.Mode permissionGateMode() {
        try {
            return PermissionGate.Mode.valueOf(permissionMode.trim().toUpperCase());
        } catch (RuntimeException e) {
            return PermissionGate.Mode.DEFAULT;
        }
    }

    /** Environment override, then properties value, then default. */
    private static String strProp(Properties props, String key, String env, String def) {
        String value = System.getenv(env);
        if (value == null || value.isBlank()) {
            value = props.getProperty(key);
        }
        if (value == null || value.isBlank()) {
            value = def;
        }
        return value;
    }

    private static int intProp(Properties props, String key, String env, String def) {
        return Integer.parseInt(strProp(props, key, env, def).trim());
    }

    private static long longProp(Properties props, String key, String env, String def) {
        return Long.parseLong(strProp(props, key, env, def).trim());
    }

    private static double doubleProp(Properties props, String key, String env, String def) {
        return Double.parseDouble(strProp(props, key, env, def).trim());
    }
}
