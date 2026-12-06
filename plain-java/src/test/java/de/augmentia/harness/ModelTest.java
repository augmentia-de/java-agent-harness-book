package de.augmentia.harness;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.exceptions.NonRetryableException;
import de.augmentia.harness.exceptions.RetryableException;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.model.OpenAiModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelTest {
    private final List<HttpServer> servers = new ArrayList<>();

    @AfterEach
    void stopServers() {
        servers.forEach(server -> server.stop(0));
        servers.clear();
    }

    @Test
    void fakeModelReturnsConfiguredResponses() {
        FakeModel fake = new FakeModel(List.of("Hello", "World"));
        assertEquals("Hello", fake.complete(List.of(), List.of()).content());
        assertEquals("World", fake.complete(List.of(), List.of()).content());
    }

    @Test
    void fakeModelEnqueueAndReset() {
        FakeModel fake = new FakeModel();
        fake.enqueue("one").enqueue("two");
        assertEquals("one", fake.complete(List.of(), List.of()).content());
        fake.reset();
        assertEquals("one", fake.complete(List.of(), List.of()).content());
    }

    @Test
    void openAiModelParsesContentToolCallsAndUsage() throws Exception {
        String baseUrl = start(exchange -> json(exchange, 200, """
                {"choices":[{"message":{"content":"Hello",
                "tool_calls":[{"id":"c1","function":{"name":"read_file","arguments":"{\\"path\\":\\"x.txt\\"}"}}]}}],
                "usage":{"total_tokens":7}}
                """));
        OpenAiModel model = new OpenAiModel("key", "gpt-4o-mini", baseUrl);
        Model.Response response = model.complete(List.of(Map.of("role", "user", "content", "hi")), List.of());

        assertEquals("Hello", response.content());
        assertEquals(7, response.tokens());
        assertEquals(1, response.toolCalls().size());
        assertEquals("read_file", response.toolCalls().getFirst().name());
        assertEquals("x.txt", response.toolCalls().getFirst().args().get("path"));
    }

    @Test
    void openAiModelClassifiesAuthErrorAsNonRetryable() throws Exception {
        String baseUrl = start(exchange -> json(exchange, 401, "{\"error\":\"bad key\"}"));
        OpenAiModel model = new OpenAiModel("key", "gpt-4o-mini", baseUrl);
        assertThrows(NonRetryableException.class,
                () -> model.complete(List.of(), List.of()));
    }

    @Test
    void openAiModelClassifiesRateLimitAsRetryable() throws Exception {
        String baseUrl = start(exchange -> json(exchange, 429, "{\"error\":\"slow down\"}"));
        OpenAiModel model = new OpenAiModel("key", "gpt-4o-mini", baseUrl);
        assertThrows(RetryableException.class,
                () -> model.complete(List.of(), List.of()));
    }

    @Test
    void openAiModelStreamsTokens() throws Exception {
        String baseUrl = start(exchange -> sse(exchange, """
                data: {"choices":[{"delta":{"content":"H"}}]}

                data: {"choices":[{"delta":{"content":"i"}}]}

                data: [DONE]

                """));
        OpenAiModel model = new OpenAiModel("key", "gpt-4o-mini", baseUrl);
        StringBuilder tokens = new StringBuilder();
        AtomicReference<Model.Response> completed = new AtomicReference<>();

        model.stream(List.of(), List.of(), new Model.StreamingCallback() {
            @Override
            public void onToken(String token) {
                tokens.append(token);
            }

            @Override
            public void onComplete(Model.Response response) {
                completed.set(response);
            }

            @Override
            public void onError(Throwable error) {
                throw new AssertionError(error);
            }
        });

        assertEquals("Hi", tokens.toString());
        assertEquals("Hi", completed.get().content());
        assertTrue(completed.get().toolCalls().isEmpty());
    }

    @Test
    void openAiModelRejectsEmptyAndMalformedBodies() throws Exception {
        String emptyBase = start(exchange -> json(exchange, 200, ""));
        OpenAiModel emptyModel = new OpenAiModel("key", "gpt", emptyBase);
        assertThrows(NonRetryableException.class,
                () -> emptyModel.complete(List.of(), List.of()));

        String malformedBase = start(exchange -> json(exchange, 200, "not-json"));
        OpenAiModel malformedModel = new OpenAiModel("key", "gpt", malformedBase);
        assertThrows(NonRetryableException.class,
                () -> malformedModel.complete(List.of(), List.of()));
    }

    @Test
    void openAiModelClassifiesUnknownStatusAsNonRetryable() throws Exception {
        String baseUrl = start(exchange -> json(exchange, 418, "{}"));
        OpenAiModel model = new OpenAiModel("key", "gpt", baseUrl);
        assertThrows(NonRetryableException.class,
                () -> model.complete(List.of(), List.of()));
    }

    @Test
    void openAiModelStreamsToolCallDeltas() throws Exception {
        String baseUrl = start(exchange -> sse(exchange, """
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"read_file","arguments":"{\\"path\\":"}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\\"x.txt\\"}"}}]}}]}

                data: [DONE]

                """));
        OpenAiModel model = new OpenAiModel("key", "gpt", baseUrl);
        AtomicReference<Model.Response> completed = new AtomicReference<>();

        model.stream(List.of(), List.of(), new Model.StreamingCallback() {
            @Override
            public void onToken(String token) {
            }

            @Override
            public void onComplete(Model.Response response) {
                completed.set(response);
            }

            @Override
            public void onError(Throwable error) {
                throw new AssertionError(error);
            }
        });

        assertEquals(1, completed.get().toolCalls().size());
        assertEquals("c1", completed.get().toolCalls().getFirst().id());
        assertEquals("read_file", completed.get().toolCalls().getFirst().name());
        assertEquals("x.txt", completed.get().toolCalls().getFirst().args().get("path"));
    }

    @Test
    void openAiModelStreamHttpErrorCallsOnError() throws Exception {
        String baseUrl = start(exchange -> json(exchange, 503, "{}"));
        OpenAiModel model = new OpenAiModel("key", "gpt", baseUrl);
        AtomicReference<Throwable> error = new AtomicReference<>();

        model.stream(List.of(), List.of(), new Model.StreamingCallback() {
            @Override
            public void onToken(String token) {
            }

            @Override
            public void onComplete(Model.Response response) {
            }

            @Override
            public void onError(Throwable throwable) {
                error.set(throwable);
            }
        });

        assertTrue(error.get() instanceof RetryableException);
    }

    private String start(HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", handler);
        server.start();
        servers.add(server);
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void sse(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
