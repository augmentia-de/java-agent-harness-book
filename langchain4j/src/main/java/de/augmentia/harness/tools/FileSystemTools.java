package de.augmentia.harness.tools;

import de.augmentia.harness.mcp.McpClient;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;

import java.util.List;

/**
 * LangChain4j-native tool surface. The host harness still uses {@link Tools}
 * so that permission checks, truncation and stuck detection stay in control.
 *
 * <p>This class exists for the AiServices path: LangChain4j generates the tool
 * schemas from the annotations instead of the hand-written JSON schemas.</p>
 */
public class FileSystemTools {
    private final Tools delegate;

    public FileSystemTools() {
        this(new Tools());
    }

    public FileSystemTools(Tools delegate) {
        this.delegate = delegate == null ? new Tools() : delegate;
    }

    public FileSystemTools(McpClient mcp) {
        this(new Tools(mcp));
    }

    /** @Tool methods are discovered reflectively by AiServices. */
    @Tool("Read a file with line numbers")
    public String readFile(String path) {
        return delegate.readFile(path, 0, Tools.DEFAULT_READ_LIMIT);
    }

    @Tool("Run a shell command and return stdout/stderr and exit code")
    public String bash(String cmd) {
        return delegate.bash(cmd);
    }

    @Tool("Write content to a file")
    public String writeFile(String path, String content) {
        return delegate.writeFile(path, content);
    }

    @Tool("Replace a unique search string in a file")
    public String searchReplace(String path, String search, String replace) {
        return delegate.searchReplace(path, search, replace);
    }

    /** Generates OpenAI-compatible tool specifications from the @Tool methods. */
    public List<ToolSpecification> toolSpecifications() {
        return ToolSpecifications.toolSpecificationsFrom(this);
    }
}
