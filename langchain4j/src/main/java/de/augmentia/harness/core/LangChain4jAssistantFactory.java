package de.augmentia.harness.core;

import de.augmentia.harness.tools.FileSystemTools;
import de.augmentia.harness.tools.Tools;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;

/**
 * Builds an AiServices-based assistant. This is the idiomatic LangChain4j
 * path used by the examples; the main harness uses LangChain4jModel instead.
 *
 * <p>The host model keeps control over permissions and limits; this factory is
 * intentionally a separate, small demonstration.</p>
 */
public final class LangChain4jAssistantFactory {
    private LangChain4jAssistantFactory() {
    }

    public static LangChain4jAssistant create(ChatModel chatModel, Tools tools) {
        return AiServices.builder(LangChain4jAssistant.class)
                .chatModel(chatModel)
                .tools(new FileSystemTools(tools))
                .build();
    }
}
