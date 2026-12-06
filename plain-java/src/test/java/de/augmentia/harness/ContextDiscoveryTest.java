package de.augmentia.harness;

import de.augmentia.harness.core.ContextDiscovery;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextDiscoveryTest {

    @Test
    void discoversAgentsMd(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("AGENTS.md"), "Project rules here");
        String result = ContextDiscovery.discover(tempDir);
        assertTrue(result.contains("Project rules here"));
        assertTrue(result.contains("AGENTS.md"));
    }

    @Test
    void discoversHierarchicalRootFirst(@TempDir Path tempDir) throws Exception {
        Path sub = tempDir.resolve("sub");
        Files.createDirectories(sub);
        Files.createDirectory(tempDir.resolve(".git"));
        Files.writeString(tempDir.resolve("AGENTS.md"), "Root rules");
        Files.writeString(sub.resolve("AGENTS.md"), "Sub rules");

        String result = ContextDiscovery.discover(sub);
        assertTrue(result.contains("Root rules"));
        assertTrue(result.contains("Sub rules"));
        assertTrue(result.indexOf("Root rules") < result.indexOf("Sub rules"));
    }

    @Test
    void stopsAtGitRoot(@TempDir Path tempDir) throws Exception {
        Path gitRoot = tempDir.resolve("workspace");
        Path sub = gitRoot.resolve("sub");
        Files.createDirectories(sub);
        Files.createDirectory(gitRoot.resolve(".git"));
        Files.writeString(tempDir.resolve("AGENTS.md"), "Outside rules");
        Files.writeString(gitRoot.resolve("AGENTS.md"), "Inside rules");

        String result = ContextDiscovery.discover(sub);
        assertTrue(result.contains("Inside rules"));
        assertTrue(!result.contains("Outside rules"));
    }

    @Test
    void multipleConventionFiles(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("AGENTS.md"), "agents");
        Files.writeString(tempDir.resolve("CLAUDE.md"), "claude");
        String result = ContextDiscovery.discover(tempDir);
        assertTrue(result.contains("agents"));
        assertTrue(result.contains("claude"));
    }

    @Test
    void emptyDirectoryDoesNotThrow() {
        assertNotNull(ContextDiscovery.discover(Path.of("/tmp/does-not-exist-xyz")));
    }
}
