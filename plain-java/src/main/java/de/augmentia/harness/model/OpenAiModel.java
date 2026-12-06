package de.augmentia.harness.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.exceptions.NonRetryableException;
import de.augmentia.harness.exceptions.RetryableException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * OpenAI-compatible chat model adapter built on the JDK HttpClient.
 *
 * <p>This adapter owns the wire protocol only. Retries, permissions, limits and
 * tool execution remain in {@code MinimalHarness}. HTTP status codes are mapped
 * to the harness's retryable/non-retryable exception types.</p>
 */
public class OpenAiModel implements Model {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final HttpClient client;

    public OpenAiModel(String apiKey, String model, String baseUrl) {
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model;
        // Normalize once so endpoint construction never produces a double slash.
        this.baseUrl = baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1)
                : baseUrl;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public Response complete(List<Map<String, Object>> messages,
                             List<Map<String, Object>> tools) {
        // Build the OpenAI chat-completions payload (no stream flag).
        Map<String, Object> request = request(messages, tools, false);
        try {
            String json = MAPPER.writeValueAsString(request);
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .timeout(Duration.ofSeconds(60))
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            HttpResponse<String> response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throwForStatus(response.statusCode(), response.body());
            }
            if (response.body() == null || response.body().isBlank()) {
                // An empty body is a protocol violation, not a transient outage.
                throw new NonRetryableException("LLM returned an empty response body");
            }
            return parseResponse(response.body());
        } catch (HttpTimeoutException e) {
            throw new RetryableException("LLM request timed out", e);
        } catch (IOException e) {
            throw new RetryableException("I/O error while calling LLM", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RetryableException("Interrupted while calling LLM", e);
        }
    }

    @Override
    public void stream(List<Map<String, Object>> messages,
                       List<Map<String, Object>> tools,
                       StreamingCallback callback) {
        // The stream flag changes the response to text/event-stream.
        Map<String, Object> request = request(messages, tools, true);
        StringBuilder content = new StringBuilder();
        // Tool-call arguments arrive in fragments keyed by the provider's index.
        Map<Integer, ToolCallBuilder> builders = new LinkedHashMap<>();

        try {
            String json = MAPPER.writeValueAsString(request);
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .header("Authorization", "Bearer " + apiKey)
                    .timeout(Duration.ofSeconds(120))
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            // BodyHandlers.ofLines() keeps SSE parsing in plain Java.
            HttpResponse<Stream<String>> response =
                    client.send(httpRequest, HttpResponse.BodyHandlers.ofLines());
            if (response.statusCode() >= 400) {
                throwForStatus(response.statusCode(), "");
            }
            try (Stream<String> lines = response.body()) {
                for (String line : (Iterable<String>) lines::iterator) {
                    if (!line.startsWith("data:")) {
                        continue; // SSE comments/blank lines are ignored.
                    }
                    String data = line.substring(5).trim();
                    if (data.isEmpty()) {
                        continue;
                    }
                    if ("[DONE]".equals(data)) {
                        break;
                    }
                    handleDelta(data, content, builders, callback);
                }
            }

            callback.onComplete(new Response(content.toString(), buildToolCalls(builders), 0, 0.0));
        } catch (HttpTimeoutException e) {
            callback.onError(new RetryableException("LLM stream timed out", e));
        } catch (IOException e) {
            callback.onError(new RetryableException("I/O error while streaming LLM response", e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            callback.onError(new RetryableException("Interrupted while streaming LLM response", e));
        } catch (Exception e) {
            callback.onError(e);
        }
    }

    /** Builds the common request envelope for blocking and streaming calls. */
    private Map<String, Object> request(List<Map<String, Object>> messages,
                                        List<Map<String, Object>> tools,
                                        boolean stream) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("messages", messages);
        if (stream) {
            request.put("stream", true);
        }
        if (tools != null && !tools.isEmpty()) {
            // Tool schemas are already in OpenAI function format.
            request.put("tools", tools);
            request.put("tool_choice", "auto");
        }
        return request;
    }

    /**
     * 400/401/403/404 are configuration or auth errors; retrying is useless.
     * 408/429/5xx are transient and may succeed after backoff.
     */
    private void throwForStatus(int status, String body) {
        String message = "LLM request failed with HTTP " + status
                + (body == null || body.isBlank() ? "" : ": " + body);
        if (status == 400 || status == 401 || status == 403 || status == 404) {
            throw new NonRetryableException(message);
        }
        if (status == 408 || status == 429 || status >= 500) {
            throw new RetryableException(message);
        }
        throw new NonRetryableException(message);
    }

    /**
     * Parses a non-streaming chat completion.
     *
     * <p>Jackson's {@code path()} accessors are used deliberately: they are
     * null-safe and avoid unsafe {@code Map} casts from generic JSON.</p>
     */
    private Response parseResponse(String body) {
        try {
            JsonNode root = MAPPER.readTree(body);
            JsonNode message = root.path("choices").path(0).path("message");
            String content = message.path("content").asText("");

            List<ToolCall> toolCalls = new ArrayList<>();
            for (JsonNode tc : message.path("tool_calls")) {
                JsonNode function = tc.path("function");
                toolCalls.add(new ToolCall(
                        tc.path("id").asText(),
                        function.path("name").asText(),
                        parseJson(function.path("arguments").asText("{}"))));
            }

            int tokens = root.path("usage").path("total_tokens").asInt(0);
            return new Response(content, toolCalls, tokens, 0.0);
        } catch (Exception e) {
            throw new NonRetryableException("Could not parse LLM response", e);
        }
    }

    /**
     * Applies one SSE delta. Text tokens are forwarded immediately; tool-call
     * fragments are buffered until the stream is complete.
     */
    private void handleDelta(String data,
                             StringBuilder content,
                             Map<Integer, ToolCallBuilder> builders,
                             StreamingCallback callback) {
        try {
            JsonNode delta = MAPPER.readTree(data).path("choices").path(0).path("delta");

            String token = delta.path("content").asText("");
            if (!token.isEmpty()) {
                content.append(token);
                callback.onToken(token);
            }

            for (JsonNode tc : delta.path("tool_calls")) {
                int index = tc.path("index").asInt(0);
                ToolCallBuilder builder = builders.computeIfAbsent(index, ignored -> new ToolCallBuilder());
                if (tc.hasNonNull("id")) {
                    builder.id = tc.get("id").asText();
                }
                JsonNode function = tc.path("function");
                if (function.hasNonNull("name")) {
                    builder.name = function.get("name").asText();
                }
                if (function.hasNonNull("arguments")) {
                    // Arguments are split across deltas and must be concatenated.
                    builder.arguments.append(function.get("arguments").asText());
                }
            }
        } catch (Exception e) {
            callback.onError(new NonRetryableException("Could not parse streaming delta", e));
        }
    }

    /** Materializes buffered tool-call deltas into immutable host records. */
    private List<ToolCall> buildToolCalls(Map<Integer, ToolCallBuilder> builders) {
        List<ToolCall> result = new ArrayList<>();
        for (ToolCallBuilder builder : builders.values()) {
            result.add(new ToolCall(builder.id, builder.name, parseJson(builder.arguments.toString())));
        }
        return result;
    }

    /**
     * Invalid tool arguments are kept as a raw string so the model can see the
     * parsing error on the next turn instead of crashing the loop.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> parseJson(String json) {
        try {
            return MAPPER.readValue(json, Map.class);
        } catch (Exception e) {
            return Map.of("raw", json == null ? "" : json);
        }
    }

    /** Mutable accumulator for one streamed tool call. */
    private static final class ToolCallBuilder {
        private String id = "";
        private String name = "";
        private final StringBuilder arguments = new StringBuilder();
    }
}
