package de.augmentia.harness.core;

import java.util.List;

/**
 * Delegation port for a sub-agent.
 *
 * <p>Implementations must use a fresh conversation context and enforce the
 * supplied tool allowlist. The parent agent's permission mode is inherited,
 * never escalated.</p>
 */
public interface SubAgent {
    /**
     * Executes one task and returns its final text answer.
     *
     * @param task         self-contained task description
     * @param allowedTools tool names the sub-agent may use
     */
    String execute(String task, List<String> allowedTools);
}
