package de.augmentia.harness.tools;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

/**
 * Spring AI native tool surface. The host harness still uses {@link Tools}
 * so permissions, truncation and stuck detection remain in control.
 *
 * <p>This bean demonstrates the idiomatic {@code @Tool} + {@code ChatClient}
 * path used in the Spring AI examples.</p>
 */
@Component
public class SpringAiFileSystemTools {
    private final Tools delegate;

    public SpringAiFileSystemTools(Tools delegate) {
        this.delegate = delegate;
    }

    /** @Tool methods are converted to ToolCallbacks by Spring AI. */
    @Tool(description = "Read a file with line numbers")
    public String readFile(String path) {
        return delegate.readFile(path, 0, Tools.DEFAULT_READ_LIMIT);
    }

    @Tool(description = "Run a shell command and return stdout/stderr and exit code")
    public String bash(String cmd) {
        return delegate.bash(cmd);
    }

    @Tool(description = "Write content to a file")
    public String writeFile(String path, String content) {
        return delegate.writeFile(path, content);
    }

    @Tool(description = "Replace a unique search string in a file")
    public String searchReplace(String path, String search, String replace) {
        return delegate.searchReplace(path, search, replace);
    }
}
