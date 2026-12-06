package de.augmentia.harness.core;

import de.augmentia.harness.tools.Tools;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Sub-agent with its own message context, an allowlist and a bounded executor.
 * It inherits the parent's permission mode and never escalates to YOLO.
 *
 * <p>Each task creates a fresh {@link MinimalHarness}, so a sub-agent cannot
 * read or mutate the parent conversation.</p>
 */
public class DefaultSubAgent implements SubAgent, AutoCloseable {
    private final Model model;
    private final Tools tools;
    private final int maxTurns;
    private final PermissionGate permissionGate;
    private final ExecutorService executor;

    public DefaultSubAgent(Model model, Tools tools, int maxTurns, PermissionGate permissionGate) {
        this.model = model;
        this.tools = tools;
        this.maxTurns = maxTurns;
        // A missing parent gate must never mean "allow everything".
        this.permissionGate = permissionGate == null
                ? PermissionGate.of(PermissionGate.Mode.PLAN)
                : permissionGate;
        this.executor = Executors.newFixedThreadPool(4);
    }

    @Override
    public String execute(String task, List<String> allowedTools) {
        try {
            return executor.submit(() -> runInOwnContext(task, allowedTools)).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Sub-agent interrupted", e);
        } catch (Exception e) {
            throw new IllegalStateException("Sub-agent failed", e);
        }
    }

    /** Runs several independent tasks in parallel and preserves input order. */
    public List<String> executeAll(List<String> tasks, List<String> allowedTools) {
        List<Future<String>> futures = new ArrayList<>();
        for (String task : tasks) {
            futures.add(executor.submit(() -> runInOwnContext(task, allowedTools)));
        }
        List<String> results = new ArrayList<>();
        for (Future<String> future : futures) {
            try {
                results.add(future.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Sub-agent interrupted", e);
            } catch (Exception e) {
                throw new IllegalStateException("Sub-agent failed", e);
            }
        }
        return results;
    }

    /**
     * Builds a restricted tool view: only allowlisted names are advertised and
     * executable. The parent's MCP client is shared, but MCP tools still have
     * to pass the allowlist.
     */
    private String runInOwnContext(String task, List<String> allowedTools) {
        List<String> allowed = allowedTools == null ? List.of() : List.copyOf(allowedTools);

        Tools restricted = new Tools(tools.getWorkspace(), tools.getMcpClient()) {
            @Override
            public String dispatch(String name, Map<String, Object> args) {
                if (!allowed.contains(name)) {
                    return "ERROR: tool not allowed: " + name;
                }
                return super.dispatch(name, args);
            }

            @Override
            public List<Map<String, Object>> schemas() {
                return super.schemas().stream()
                        .filter(schema -> allowed.contains(toolName(schema)))
                        .toList();
            }
        };

        MinimalHarness harness = new MinimalHarness(
                model, restricted, maxTurns, 1.0, permissionGate);
        return harness.run("You are a sub-agent. Allowed tools: " + allowed + "\nTask: " + task);
    }

    /** Extracts the function name from an OpenAI tool schema. */
    private String toolName(Map<String, Object> schema) {
        Object function = schema.get("function");
        if (function instanceof Map<?, ?> map) {
            Object name = map.get("name");
            return name == null ? "" : name.toString();
        }
        return "";
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
