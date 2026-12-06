package de.augmentia.harness.model;

import de.augmentia.harness.core.Model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Deterministic test double for {@link Model}. It supports plain text answers,
 * tool-call answers, complete queued responses and streaming.
 *
 * <p>This is the default provider when no API key is configured, so the whole
 * UI and every chapter can be exercised without network access.</p>
 */
public class FakeModel implements Model {
    // Replayable answer sequence. The last entry is repeated when the index
    // runs past the end, which keeps multi-turn tests concise.
    private final List<String> contents;
    private final List<List<ToolCall>> toolCalls;
    // Fully queued responses take precedence over the content/toolCall lists.
    private final List<Response> queued = new ArrayList<>();
    private int index = 0;

    public FakeModel() {
        this(List.of(), List.of());
    }

    public FakeModel(List<String> contents) {
        this(contents, List.of());
    }

    public FakeModel(List<String> contents, List<List<ToolCall>> toolCalls) {
        this.contents = contents == null ? List.of() : List.copyOf(contents);
        this.toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public synchronized FakeModel enqueue(Response... responses) {
        if (responses != null) {
            queued.addAll(List.of(responses));
        }
        return this;
    }

    /** Convenience overload for a plain text answer. */
    public synchronized FakeModel enqueue(String content) {
        return enqueue(new Response(content, List.of(), 1, 0.0));
    }

    /** Rewinds the sequence so a test can replay the same script. */
    public synchronized void reset() {
        index = 0;
    }

    /** Number of completions consumed since construction or {@link #reset()}. */
    public synchronized int getTurn() {
        return index;
    }

    @Override
    public synchronized Response complete(List<Map<String, Object>> messages,
                                          List<Map<String, Object>> tools) {
        // Explicitly queued responses win over the simple list constructor.
        if (index < queued.size()) {
            return queued.get(index++);
        }
        // A bare FakeModel still produces a usable answer for smoke tests.
        if (contents.isEmpty()) {
            return new Response("Fake response", List.of(), 0, 0.0);
        }
        // Reuse the last answer after the configured sequence is exhausted.
        String content = contents.get(Math.min(index, contents.size() - 1));
        List<ToolCall> calls = index < toolCalls.size() ? toolCalls.get(index) : List.of();
        index++;
        return new Response(content, calls, 1, 0.0);
    }

    /**
     * Emits one character per callback so the SSE UI can be tested without a
     * real provider.
     */
    @Override
    public void stream(List<Map<String, Object>> messages,
                       List<Map<String, Object>> tools,
                       StreamingCallback callback) {
        Response response = complete(messages, tools);
        for (char c : response.content().toCharArray()) {
            callback.onToken(String.valueOf(c));
        }
        callback.onComplete(response);
    }
}
