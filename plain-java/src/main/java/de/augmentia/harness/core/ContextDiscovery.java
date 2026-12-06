package de.augmentia.harness.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Discovers project instruction files from the working directory up to the Git root.
 *
 * <p>The result is embedded into the system prompt. Root-level rules come first;
 * more specific rules from subdirectories are appended afterwards, so the model
 * sees the general policy before local overrides.</p>
 */
public final class ContextDiscovery {
    // Common conventions used by coding agents. Add project-specific names here.
    private static final List<String> CONVENTIONS = List.of(
            "AGENTS.md", "CLAUDE.md", "CONTEXT.md", ".cursorrules", "GEMINI.md");

    private ContextDiscovery() {
    }

    /**
     * Walks from {@code cwd} upwards, collecting all convention files.
     * The walk stops at the first directory containing {@code .git} (workspace
     * root) or at the filesystem root.
     */
    public static String discover(Path cwd) {
        List<String> parts = new ArrayList<>();
        Path current = (cwd == null ? Path.of(".") : cwd).toAbsolutePath().normalize();

        while (current != null) {
            for (String name : CONVENTIONS) {
                Path file = current.resolve(name);
                if (Files.isRegularFile(file)) {
                    try {
                        // insert(0) keeps root-level rules before more specific rules.
                        parts.add(0, "<ctx path='" + file + "'>\n"
                                + Files.readString(file) + "\n</ctx>");
                    } catch (Exception ignored) {
                        // Unreadable files are skipped; discovery must never crash a run.
                    }
                }
            }

            // Do not walk above the workspace root.
            if (Files.isDirectory(current.resolve(".git"))) {
                break;
            }
            current = current.getParent();
        }
        return String.join("\n", parts);
    }
}
