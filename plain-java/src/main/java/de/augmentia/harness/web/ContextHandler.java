package de.augmentia.harness.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import de.augmentia.harness.core.ContextDiscovery;
import de.augmentia.harness.core.MinimalHarness;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Exposes the discovered AGENTS.md/CLAUDE.md context for the property panel.
 *
 * <p>Without an explicit {@code cwd} query parameter, the harness workspace is
 * used. This keeps the panel consistent with the agent's actual tool root.</p>
 */
public class ContextHandler implements HttpHandler {
    private static final Pattern CTX_PATTERN = Pattern.compile("<ctx path='([^']+)'>");

    private final MinimalHarness harness;

    public ContextHandler(MinimalHarness harness) {
        this.harness = harness;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            HttpJson.writeError(exchange, 405, "Method not allowed");
            return;
        }

        Path cwd = harness.getCwd();
        String queryCwd = HttpJson.queryParam(exchange, "cwd");
        if (queryCwd != null && !queryCwd.isBlank() && !".".equals(queryCwd)) {
            cwd = Path.of(queryCwd);
        }

        String discovered = ContextDiscovery.discover(cwd);
        List<String> files = new ArrayList<>();
        Matcher matcher = CTX_PATTERN.matcher(discovered);
        while (matcher.find()) {
            files.add(matcher.group(1));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("cwd", cwd.toAbsolutePath().normalize().toString());
        result.put("files", files);
        result.put("content", discovered);
        HttpJson.writeJson(exchange, 200, result);
    }
}
