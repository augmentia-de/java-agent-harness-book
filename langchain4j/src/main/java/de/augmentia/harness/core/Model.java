package de.augmentia.harness.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Port between the agent loop and an LLM provider.
 *
 * <p>The rest of the harness deliberately works with simple maps because the
 * OpenAI-compatible wire format is map-based. Provider adapters translate
 * between this small port and their own SDK types.</p>
 */
public interface Model {

    /**
     * Runs one blocking completion.
     *
     * @param messages OpenAI-style chat messages (system, user, assistant, tool)
     * @param tools    OpenAI-style function schemas; may be empty
     * @return the assistant answer, tool calls, token usage and cost
     */
    Response complete(List<Map<String, Object>> messages,
                      List<Map<String, Object>> tools);

    /**
     * Default streaming implementation: falls back to a single complete() call.
     * Adapters with native SSE support override this method.
     */
    default void stream(List<Map<String, Object>> messages,
                        List<Map<String, Object>> tools,
                        StreamingCallback callback) {
        try {
            Response response = complete(messages, tools);
            callback.onToken(response.content());
            callback.onComplete(response);
        } catch (Exception e) {
            callback.onError(e);
        }
    }

    /**
     * Normalized model answer.
     *
     * @param content   visible assistant text, never {@code null}
     * @param toolCalls requested tool invocations, never {@code null}
     * @param tokens    total tokens reported by the provider (0 if unknown)
     * @param cost      provider-specific cost estimate (0.0 if unknown)
     */
    record Response(String content, List<ToolCall> toolCalls, int tokens, double cost) {
        public Response {
            content = content == null ? "" : content;
            toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        }
    }

    /**
     * One tool invocation requested by the model.
     *
     * <p>{@code args} is a defensive copy because the map is later reused for
     * approval hashing, logging and tool dispatch.</p>
     */
    record ToolCall(String id, String name, Map<String, Object> args) {
        public ToolCall {
            args = args == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(args));
        }
    }

    /**
     * Callback contract for token streaming. Implementations must tolerate
     * providers that emit the whole answer as one token.
     */
    interface StreamingCallback {
        void onToken(String token);

        void onComplete(Response response);

        void onError(Throwable error);
    }
}
