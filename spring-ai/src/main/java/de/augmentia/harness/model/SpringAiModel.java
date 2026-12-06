package de.augmentia.harness.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.exceptions.NonRetryableException;
import de.augmentia.harness.exceptions.RetryableException;
import de.augmentia.harness.tools.Tools;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Spring AI adapter for the host's small {@link Model} port.
 *
 * <p>Tool execution is deliberately disabled inside Spring AI; the host loop
 * keeps permission checks, truncation and stuck detection under control. Spring
 * AI only translates the prompt and tool definitions to/from its own types.</p>
 */
public class SpringAiModel implements Model {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ChatModel chatModel;
    private final Tools tools;

    public SpringAiModel(ChatModel chatModel, Tools tools) {
        this.chatModel = chatModel;
        this.tools = tools;
    }

    /**
     * Blocking call. Spring AI's transient/non-transient exceptions are mapped
     * to the host's retry categories.
     */
    @Override
    public Response complete(List<Map<String, Object>> messages,
                             List<Map<String, Object>> toolSchemas) {
        try {
            ChatResponse response = chatModel.call(prompt(messages, toolSchemas));
            return toResponse(response);
        } catch (NonTransientAiException e) {
            throw new NonRetryableException("Spring AI non-transient error: " + e.getMessage(), e);
        } catch (TransientAiException e) {
            throw new RetryableException("Spring AI transient error: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new RetryableException("Spring AI call failed: " + e.getMessage(), e);
        }
    }

    /**
     * Uses Spring AI's reactive stream and forwards each chunk as a token.
     * If a provider/test double does not support streaming, the host falls
     * back to a single complete() call.
     */
    @Override
    public void stream(List<Map<String, Object>> messages,
                       List<Map<String, Object>> toolSchemas,
                       StreamingCallback callback) {
        Prompt prompt;
        try {
            prompt = prompt(messages, toolSchemas);
        } catch (Exception e) {
            callback.onError(e);
            return;
        }

        StringBuilder text = new StringBuilder();
        AtomicReference<ChatResponse> last = new AtomicReference<>();
        try {
            chatModel.stream(prompt).subscribe(
                    response -> {
                        last.set(response);
                        if (response.getResult() != null
                                && response.getResult().getOutput() != null) {
                            String token = response.getResult().getOutput().getText();
                            if (token != null && !token.isEmpty()) {
                                text.append(token);
                                callback.onToken(token);
                            }
                        }
                    },
                    callback::onError,
                    () -> callback.onComplete(new Response(
                            text.toString(),
                            last.get() == null ? List.of() : toolCalls(last.get()),
                            last.get() == null ? 0 : tokens(last.get()),
                            0.0)));
        } catch (Exception e) {
            // Some test doubles or providers do not support streaming; fall back
            // to a single complete() call.
            Model.super.stream(messages, toolSchemas, callback);
        }
    }

    /**
     * Builds the Spring AI prompt. Tool execution is disabled so the host can
     * apply the permission gate and stuck detection before running anything.
     */
    private Prompt prompt(List<Map<String, Object>> messages,
                          List<Map<String, Object>> toolSchemas) {
        List<ToolCallback> callbacks = toolCallbacks(toolSchemas);
        ToolCallingChatOptions options = ToolCallingChatOptions.builder()
                .toolCallbacks(callbacks)
                .internalToolExecutionEnabled(false)
                .build();
        List<Message> converted = toMessages(messages);
        if (converted.isEmpty()) {
            converted = List.of(new UserMessage(""));
        }
        return new Prompt(converted, options);
    }

    /**
     * Converts OpenAI-style host messages into Spring AI messages. Consecutive
     * tool results are grouped into one ToolResponseMessage, which is the
     * shape Spring AI expects after an assistant tool-call turn.
     */
    private List<Message> toMessages(List<Map<String, Object>> messages) {
        List<Message> result = new ArrayList<>();
        Map<String, String> toolNames = new HashMap<>();

        for (int i = 0; i < messages.size(); i++) {
            Map<String, Object> message = messages.get(i);
            String role = String.valueOf(message.getOrDefault("role", "user"));
            String content = String.valueOf(message.getOrDefault("content", ""));

            if ("tool".equals(role)) {
                List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>();
                while (i < messages.size()
                        && "tool".equals(String.valueOf(messages.get(i).getOrDefault("role", "")))) {
                    Map<String, Object> toolMessage = messages.get(i);
                    String id = String.valueOf(toolMessage.get("tool_call_id"));
                    String name = toolNames.getOrDefault(id, "tool");
                    responses.add(new ToolResponseMessage.ToolResponse(
                            id,
                            name,
                            String.valueOf(toolMessage.getOrDefault("content", ""))));
                    i++;
                }
                i--;
                result.add(ToolResponseMessage.builder().responses(responses).build());
                continue;
            }

            switch (role) {
                case "system" -> result.add(new SystemMessage(content));
                case "assistant" -> {
                    List<AssistantMessage.ToolCall> calls = new ArrayList<>();
                    if (message.get("tool_calls") instanceof List<?> rawCalls) {
                        for (Object rawCall : rawCalls) {
                            if (!(rawCall instanceof Map<?, ?> call)) {
                                continue;
                            }
                            String id = String.valueOf(call.get("id"));
                            Map<?, ?> function = call.get("function") instanceof Map<?, ?> map
                                    ? map
                                    : Map.of();
                            String name = String.valueOf(function.get("name"));
                            String arguments = String.valueOf(function.get("arguments"));
                            toolNames.put(id, name);
                            calls.add(new AssistantMessage.ToolCall(id, "function", name, arguments));
                        }
                    }
                    result.add(AssistantMessage.builder()
                            .content(content)
                            .toolCalls(calls)
                            .build());
                }
                default -> result.add(new UserMessage(content));
            }
        }
        return result;
    }

    /**
     * Creates Spring AI tool callbacks from the host schemas. The callback is
     * normally not invoked because internal execution is disabled, but it keeps
     * the definitions complete and allows direct invocation in tests.
     */
    private List<ToolCallback> toolCallbacks(List<Map<String, Object>> toolSchemas) {
        List<ToolCallback> callbacks = new ArrayList<>();
        if (toolSchemas == null) {
            return callbacks;
        }
        for (Map<String, Object> schema : toolSchemas) {
            if (!(schema.get("function") instanceof Map<?, ?> function)) {
                continue;
            }
            String name = String.valueOf(function.get("name"));
            String description = String.valueOf(
                    function.get("description") == null ? "" : function.get("description"));
            String inputSchema = "{}";
            try {
                inputSchema = MAPPER.writeValueAsString(
                        function.get("parameters") == null ? Map.of() : function.get("parameters"));
            } catch (Exception ignored) {
                // Fall back to an empty schema.
            }

            ToolDefinition definition = DefaultToolDefinition.builder()
                    .name(name)
                    .description(description)
                    .inputSchema(inputSchema)
                    .build();

            callbacks.add(new ToolCallback() {
                @Override
                public ToolDefinition getToolDefinition() {
                    return definition;
                }

                @Override
                public String call(String toolInput) {
                    return tools.dispatch(name, parseJson(toolInput));
                }
            });
        }
        return callbacks;
    }

    /** Normalizes a Spring AI response into the host response record. */
    private Response toResponse(ChatResponse response) {
        if (response == null || response.getResult() == null) {
            return new Response("", List.of(), 0, 0.0);
        }
        AssistantMessage message = response.getResult().getOutput();
        String content = message.getText() == null ? "" : message.getText();
        return new Response(content, toolCalls(response), tokens(response), 0.0);
    }

    /** Extracts tool calls from the assistant message. */
    private List<ToolCall> toolCalls(ChatResponse response) {
        List<ToolCall> calls = new ArrayList<>();
        if (response.getResult() == null || response.getResult().getOutput() == null) {
            return calls;
        }
        for (AssistantMessage.ToolCall call : response.getResult().getOutput().getToolCalls()) {
            calls.add(new ToolCall(
                    call.id(),
                    call.name(),
                    parseJson(call.arguments())));
        }
        return calls;
    }

    /** Token usage is optional in Spring AI; unknown usage becomes 0. */
    private int tokens(ChatResponse response) {
        if (response.getMetadata() == null) {
            return 0;
        }
        Usage usage = response.getMetadata().getUsage();
        return usage == null || usage.getTotalTokens() == null ? 0 : usage.getTotalTokens();
    }

    /** Invalid tool arguments are surfaced as raw text instead of crashing. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> parseJson(String json) {
        try {
            return MAPPER.readValue(json, Map.class);
        } catch (Exception e) {
            return Map.of("raw", json == null ? "" : json);
        }
    }
}
