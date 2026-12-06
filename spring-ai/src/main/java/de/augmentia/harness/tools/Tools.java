package de.augmentia.harness.tools;

import de.augmentia.harness.mcp.McpClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Tool surface of the harness.
 *
 * <p>The four local tools are intentionally small and orthogonal. Optional MCP
 * tools are appended dynamically. Every tool returns a string; failures are
 * observations ({@code ERROR: ...}) instead of exceptions so the model can
 * recover on the next turn.</p>
 */
public class Tools {
    /** Maximum tool output kept in the conversation. */
    public static final int TRUNCATE_LIMIT = 25_000;
    /** Hard wall-clock limit for one bash command. */
    public static final int BASH_TIMEOUT_SECONDS = 60;
    /** Default number of lines returned by read_file. */
    public static final int DEFAULT_READ_LIMIT = 2_000;

    private final McpClient mcp;
    /** Root for relative file paths and the bash working directory. */
    private final Path workspace;

    public Tools() {
        this(Path.of("."), null);
    }

    public Tools(McpClient mcp) {
        this(Path.of("."), mcp);
    }

    public Tools(Path workspace) {
        this(workspace, null);
    }

    public Tools(Path workspace, McpClient mcp) {
        this.workspace = (workspace == null ? Path.of(".") : workspace)
                .toAbsolutePath()
                .normalize();
        this.mcp = mcp;
    }

    public McpClient getMcpClient() {
        return mcp;
    }

    /** Absolute workspace root used by the file tools and bash. */
    public Path getWorkspace() {
        return workspace;
    }

    /** Resolves a model-supplied path against the workspace. */
    private Path resolve(String path) {
        Path candidate = Path.of(path == null ? "" : path);
        return candidate.isAbsolute()
                ? candidate.normalize()
                : workspace.resolve(candidate).normalize();
    }

    /**
     * Returns local schemas plus MCP schemas. A broken MCP server must never
     * make the local tool surface unusable, so discovery errors are swallowed.
     */
    public List<Map<String, Object>> schemas() {
        List<Map<String, Object>> schemas = new ArrayList<>(localSchemas());
        if (mcp != null) {
            try {
                schemas.addAll(mcp.toolSchemas());
            } catch (RuntimeException e) {
                // MCP unavailable: local tools remain usable.
            }
        }
        return schemas;
    }

    /** Static JSON-schema descriptions for the four built-in tools. */
    private List<Map<String, Object>> localSchemas() {
        return List.of(
                schema("bash",
                        "Run a shell command and return stdout/stderr and exit code.",
                        Map.of("cmd", prop("string", "Shell command to execute.")),
                        List.of("cmd")),
                schema("read_file",
                        "Read a file with line numbers.",
                        Map.of(
                                "path", prop("string", "Path to the file."),
                                "offset", prop("integer", "Zero-based line offset (default 0)."),
                                "limit", prop("integer", "Maximum number of lines (default 2000).")
                        ),
                        List.of("path")),
                schema("write_file",
                        "Write content to a file, creating parent directories if needed.",
                        Map.of(
                                "path", prop("string", "Path to the file."),
                                "content", prop("string", "Complete file content.")
                        ),
                        List.of("path", "content")),
                schema("search_replace",
                        "Replace a unique search string in a file.",
                        Map.of(
                                "path", prop("string", "Path to the file."),
                                "search", prop("string", "Text that must occur exactly once."),
                                "replace", prop("string", "Replacement text.")
                        ),
                        List.of("path", "search", "replace"))
        );
    }

    /** Wraps a function description in the OpenAI tools envelope. */
    private Map<String, Object> schema(String name,
                                       String description,
                                       Map<String, Object> properties,
                                       List<String> required) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", required);
        parameters.put("additionalProperties", false);

        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);
        function.put("parameters", parameters);

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("type", "function");
        tool.put("function", function);
        return tool;
    }

    private Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    /**
     * Routes a model-requested tool call. Unknown names are offered to MCP and
     * otherwise returned as an error observation.
     */
    public String dispatch(String name, Map<String, Object> args) {
        try {
            Map<String, Object> safeArgs = args == null ? Map.of() : args;
            return switch (name == null ? "" : name) {
                case "bash" -> bash(strArg(safeArgs, "cmd"));
                case "read_file" -> readFile(
                        strArg(safeArgs, "path"),
                        intArg(safeArgs, "offset", 0),
                        intArg(safeArgs, "limit", DEFAULT_READ_LIMIT));
                case "write_file" -> writeFile(
                        strArg(safeArgs, "path"),
                        strArg(safeArgs, "content"));
                case "search_replace" -> searchReplace(
                        strArg(safeArgs, "path"),
                        strArg(safeArgs, "search"),
                        strArg(safeArgs, "replace"));
                default -> {
                    // MCP tools are only consulted for names not handled locally.
                    if (mcp != null && mcp.hasTool(name)) {
                        yield mcp.callTool(name, safeArgs);
                    }
                    yield "ERROR: unknown tool: " + name;
                }
            };
        } catch (Exception e) {
            return "ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /**
     * Runs a shell command with a hard timeout and bounded output.
     *
     * <p>The output is read on a separate future so a chatty process cannot
     * block on a full pipe before {@code waitFor} returns.</p>
     */
    public String bash(String cmd) {
        if (cmd == null || cmd.isBlank()) {
            return "ERROR: empty command";
        }
        try {
            Process process = new ProcessBuilder("bash", "-c", cmd)
                    .directory(workspace.toFile())
                    .redirectErrorStream(true)
                    .start();

            // Read at most one byte beyond the truncation limit.
            CompletableFuture<String> outputFuture = CompletableFuture.supplyAsync(() -> {
                try (InputStream in = process.getInputStream()) {
                    return readLimited(in, TRUNCATE_LIMIT + 1);
                } catch (IOException e) {
                    return "ERROR reading output: " + e.getMessage();
                }
            });

            if (!process.waitFor(BASH_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor();
                return "ERROR: command timed out after " + BASH_TIMEOUT_SECONDS + "s";
            }

            String output = outputFuture.get(5, TimeUnit.SECONDS);
            return truncate("exit=" + process.exitValue() + "\n" + output);
        } catch (Exception e) {
            return "ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /** Reads at most {@code maxBytes} so huge outputs cannot exhaust the heap. */
    private String readLimited(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            int remaining = maxBytes - total;
            if (remaining <= 0) {
                break;
            }
            int toWrite = Math.min(read, remaining);
            out.write(buffer, 0, toWrite);
            total += toWrite;
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    /**
     * Reads a line range and prefixes each line with its 1-based number.
     * Numbered output makes model references to lines unambiguous.
     */
    public String readFile(String path, int offset, int limit) {
        try {
            List<String> lines = Files.readAllLines(resolve(path));
            int from = Math.max(0, offset);
            int to = Math.min(from + Math.max(1, limit), lines.size());
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < to; i++) {
                sb.append(String.format("%4d: %s%n", i + 1, lines.get(i)));
            }
            return truncate(sb.toString());
        } catch (Exception e) {
            return "ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /** Writes a complete file and creates missing parent directories. */
    public String writeFile(String path, String content) {
        try {
            Path target = resolve(path);
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(target, content == null ? "" : content);
            return "OK: wrote " + (content == null ? 0 : content.length()) + " bytes to " + path;
        } catch (Exception e) {
            return "ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /**
     * Replaces exactly one occurrence. Multiple matches are rejected to avoid
     * silent edits in the wrong place.
     */
    public String searchReplace(String path, String search, String replace) {
        try {
            Path target = resolve(path);
            String content = Files.readString(target);
            int count = countOccurrences(content, search);
            if (count != 1) {
                return "ERROR: search string must occur exactly once, found " + count;
            }
            Files.writeString(target, content.replace(search, replace));
            return "OK: replaced 1 occurrence";
        } catch (Exception e) {
            return "ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /**
     * Keeps the head and tail of oversized output. The tail is often the most
     * useful part for compiler errors and stack traces.
     */
    public String truncate(String text) {
        if (text == null) {
            return "";
        }
        if (text.length() <= TRUNCATE_LIMIT) {
            return text;
        }
        int keep = TRUNCATE_LIMIT / 2;
        return text.substring(0, keep)
                + "\n...[truncated " + (text.length() - TRUNCATE_LIMIT) + " chars]...\n"
                + text.substring(text.length() - keep);
    }

    /** Counts non-overlapping occurrences of a non-empty needle. */
    private int countOccurrences(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) {
            return 0;
        }
        int count = 0;
        int index = 0;
        while ((index = haystack.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    /** Reads a string argument without throwing on missing values. */
    private static String strArg(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : String.valueOf(value);
    }

    /**
     * Reads an integer argument. JSON parsers may produce Integer, Long or
     * String, so all three representations are accepted.
     */
    private static int intArg(Map<String, Object> args, String key, int defaultValue) {
        Object value = args.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                // Fall through to default.
            }
        }
        return defaultValue;
    }
}
