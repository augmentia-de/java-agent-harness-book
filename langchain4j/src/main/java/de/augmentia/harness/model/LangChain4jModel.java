package de.augmentia.harness.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.exceptions.NonRetryableException;
import de.augmentia.harness.exceptions.RetryableException;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LangChain4j adapter for the host's small {@link Model} port.
 *
 * <p>The agent loop, permissions, limits and persistence stay in plain Java.
 * LangChain4j only owns the LLM protocol and tool specification format.</p>
 */
public class LangChain4jModel implements Model {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ChatModel chatModel;
    private final StreamingChatModel streamingModel;

    public LangChain4jModel(ChatModel chatModel, StreamingChatModel streamingModel) {
        this.chatModel = chatModel;
        this.streamingModel = streamingModel;
    }

    /** Factory for the OpenAI-compatible LangChain4j models. */
    public static LangChain4jModel openAi(String apiKey, String modelName, String baseUrl) {
        ChatModel chatModel = OpenAiChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .baseUrl(baseUrl)
                .temperature(0.0)
                .build();
        StreamingChatModel streamingModel = OpenAiStreamingChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .baseUrl(baseUrl)
                .temperature(0.0)
                .build();
        return new LangChain4jModel(chatModel, streamingModel);
    }

    /**
     * Blocking call. LangChain4j exceptions are translated into the host's
     * retryable/non-retryable categories so the harness can apply backoff.
     */
    @Override
    public Response complete(List<Map<String, Object>> messages,
                             List<Map<String, Object>> tools) {
        try {
            ChatRequest request = request(messages, tools);
            ChatResponse response = chatModel.chat(request);
            return toResponse(response);
        } catch (dev.langchain4j.exception.NonRetriableException e) {
            throw new NonRetryableException("LangChain4j non-retriable error: " + e.getMessage(), e);
        } catch (dev.langchain4j.exception.RetriableException e) {
            throw new RetryableException("LangChain4j retriable error: " + e.getMessage(), e);
        } catch (Exception e) {
            throw new RetryableException("LangChain4j call failed: " + e.getMessage(), e);
        }
    }

    /**
     * Native streaming when a streaming model is configured; otherwise the
     * interface default emits the complete answer as one token.
     */
    @Override
    public void stream(List<Map<String, Object>> messages,
                       List<Map<String, Object>> tools,
                       StreamingCallback callback) {
        if (streamingModel == null) {
            Model.super.stream(messages, tools, callback);
            return;
        }
        try {
            streamingModel.chat(request(messages, tools), new StreamingChatResponseHandler() {
                @Override
                public void onPartialResponse(String partialResponse) {
                    callback.onToken(partialResponse);
                }

                @Override
                public void onCompleteResponse(ChatResponse response) {
                    callback.onComplete(toResponse(response));
                }

                @Override
                public void onError(Throwable error) {
                    callback.onError(error);
                }
            });
        } catch (Exception e) {
            callback.onError(e);
        }
    }

    /** Converts host messages/tool schemas into a LangChain4j request. */
    private ChatRequest request(List<Map<String, Object>> messages,
                                List<Map<String, Object>> tools) {
        List<ChatMessage> converted = toMessages(messages);
        if (converted.isEmpty()) {
            converted = List.of(UserMessage.from(""));
        }
        ChatRequest.Builder builder = ChatRequest.builder()
                .messages(converted);
        List<ToolSpecification> specifications = toSpecifications(tools);
        if (!specifications.isEmpty()) {
            builder.toolSpecifications(specifications);
        }
        return builder.build();
    }

    /**
     * Converts OpenAI-style host messages into LangChain4j message types.
     * Tool names are remembered by call id because tool result messages only
     * carry the id, not the tool name.
     */
    private List<ChatMessage> toMessages(List<Map<String, Object>> messages) {
        List<ChatMessage> result = new ArrayList<>();
        Map<String, String> toolNames = new HashMap<>();

        for (Map<String, Object> message : messages) {
            String role = String.valueOf(message.getOrDefault("role", "user"));
            String content = String.valueOf(message.getOrDefault("content", ""));
            switch (role) {
                case "system" -> result.add(SystemMessage.from(content));
                case "assistant" -> {
                    List<ToolExecutionRequest> requests = new ArrayList<>();
                    Object rawCalls = message.get("tool_calls");
                    if (rawCalls instanceof List<?> calls) {
                        for (Object rawCall : calls) {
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
                            requests.add(ToolExecutionRequest.builder()
                                    .id(id)
                                    .name(name)
                                    .arguments(arguments)
                                    .build());
                        }
                    }
                    result.add(requests.isEmpty()
                            ? AiMessage.from(content)
                            : AiMessage.from(content, requests));
                }
                case "tool" -> {
                    String id = String.valueOf(message.get("tool_call_id"));
                    String name = toolNames.getOrDefault(id, "tool");
                    result.add(ToolExecutionResultMessage.from(id, name, content));
                }
                default -> result.add(UserMessage.from(content));
            }
        }
        return result;
    }

    /**
     * Converts OpenAI function schemas into LangChain4j tool specifications.
     * Only the scalar JSON-schema types used by the local tools are mapped;
     * everything else falls back to a string property.
     */
    @SuppressWarnings("unchecked")
    private List<ToolSpecification> toSpecifications(List<Map<String, Object>> tools) {
        List<ToolSpecification> result = new ArrayList<>();
        if (tools == null) {
            return result;
        }
        for (Map<String, Object> tool : tools) {
            Object rawFunction = tool.get("function");
            if (!(rawFunction instanceof Map<?, ?> function)) {
                continue;
            }
            String name = String.valueOf(function.get("name"));
            String description = String.valueOf(
                    function.get("description") == null ? "" : function.get("description"));
            Map<String, Object> parameters = function.get("parameters") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map
                    : Map.of();

            JsonObjectSchema.Builder schema = JsonObjectSchema.builder();
            Object rawProperties = parameters.get("properties");
            if (rawProperties instanceof Map<?, ?> properties) {
                for (Map.Entry<?, ?> entry : properties.entrySet()) {
                    String propertyName = String.valueOf(entry.getKey());
                    Map<?, ?> property = entry.getValue() instanceof Map<?, ?> map ? map : Map.of();
                    String type = String.valueOf(property.get("type"));
                    String propertyDescription = String.valueOf(
                            property.get("description") == null ? "" : property.get("description"));
                    switch (type) {
                        case "integer" -> schema.addIntegerProperty(propertyName, propertyDescription);
                        case "number" -> schema.addNumberProperty(propertyName, propertyDescription);
                        case "boolean" -> schema.addBooleanProperty(propertyName, propertyDescription);
                        default -> schema.addStringProperty(propertyName, propertyDescription);
                    }
                }
            }
            Object rawRequired = parameters.get("required");
            if (rawRequired instanceof List<?> required) {
                schema.required(required.stream().map(String::valueOf).toList());
            }
            schema.additionalProperties(false);

            result.add(ToolSpecification.builder()
                    .name(name)
                    .description(description)
                    .parameters(schema.build())
                    .build());
        }
        return result;
    }

    /** Maps the LangChain4j answer back to the host's normalized response. */
    private Response toResponse(ChatResponse response) {
        AiMessage message = response.aiMessage();
        String content = message.text() == null ? "" : message.text();
        List<ToolCall> calls = new ArrayList<>();
        if (message.toolExecutionRequests() != null) {
            for (ToolExecutionRequest request : message.toolExecutionRequests()) {
                calls.add(new ToolCall(
                        request.id(),
                        request.name(),
                        parseJson(request.arguments())));
            }
        }
        int tokens = 0;
        if (response.tokenUsage() != null && response.tokenUsage().totalTokenCount() != null) {
            tokens = response.tokenUsage().totalTokenCount();
        }
        return new Response(content, calls, tokens, 0.0);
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
