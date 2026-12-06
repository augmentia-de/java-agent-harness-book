package de.augmentia.harness.core;

/**
 * Minimal interface used by AiServices examples.
 *
 * <p>AiServices creates a proxy that turns this call into a LangChain4j chat
 * request and executes annotated tools on the model's behalf.</p>
 */
public interface LangChain4jAssistant {
    String chat(String message);
}
