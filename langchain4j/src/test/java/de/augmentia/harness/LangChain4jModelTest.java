package de.augmentia.harness;

import de.augmentia.harness.core.LangChain4jAssistant;
import de.augmentia.harness.core.LangChain4jAssistantFactory;
import de.augmentia.harness.core.Model;
import de.augmentia.harness.exceptions.NonRetryableException;
import de.augmentia.harness.exceptions.RetryableException;
import de.augmentia.harness.model.FakeModel;
import de.augmentia.harness.model.LangChain4jModel;
import de.augmentia.harness.tools.FileSystemTools;
import de.augmentia.harness.tools.Tools;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LangChain4jModelTest {

    @Test
    void completeConvertsMessagesToolsAndToolCalls() {
        ChatResponse response = ChatResponse.builder()
                .aiMessage(AiMessage.from("Hello", List.of(
                        ToolExecutionRequest.builder()
                                .id("c1")
                                .name("read_file")
                                .arguments("{\"path\":\"x.txt\"}")
                                .build())))
                .tokenUsage(new TokenUsage(3, 4, 7))
                .build();
        FakeChatModel chatModel = new FakeChatModel(response);
        LangChain4jModel model = new LangChain4jModel(chatModel, null);

        Model.Response result = model.complete(
                List.of(
                        Map.of("role", "system", "content", "rules"),
                        Map.of("role", "user", "content", "hi")),
                List.of(Map.of("type", "function", "function", Map.of(
                        "name", "read_file",
                        "description", "Read a file",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "path", Map.of("type", "string", "description", "path"),
                                        "offset", Map.of("type", "integer", "description", "offset")),
                                "required", List.of("path"))))));

        assertEquals("Hello", result.content());
        assertEquals(7, result.tokens());
        assertEquals(1, result.toolCalls().size());
        assertEquals("c1", result.toolCalls().getFirst().id());
        assertEquals("read_file", result.toolCalls().getFirst().name());
        assertEquals("x.txt", result.toolCalls().getFirst().args().get("path"));
        assertEquals(2, chatModel.lastRequest.messages().size());
        assertEquals(1, chatModel.lastRequest.toolSpecifications().size());
        assertEquals("read_file", chatModel.lastRequest.toolSpecifications().getFirst().name());
    }

    @Test
    void completeConvertsAssistantAndToolHistory() {
        FakeChatModel chatModel = new FakeChatModel(ChatResponse.builder()
                .aiMessage(AiMessage.from("ok"))
                .build());
        LangChain4jModel model = new LangChain4jModel(chatModel, null);

        model.complete(List.of(
                Map.of("role", "assistant", "content", "", "tool_calls", List.of(Map.of(
                        "id", "c1",
                        "type", "function",
                        "function", Map.of("name", "bash", "arguments", "{\"cmd\":\"echo hi\"}")))),
                Map.of("role", "tool", "tool_call_id", "c1", "content", "exit=0\nhi")),
                List.of());

        assertEquals(2, chatModel.lastRequest.messages().size());
        assertTrue(chatModel.lastRequest.messages().getFirst() instanceof AiMessage);
    }

    @Test
    void mapsRetriableAndNonRetriableErrors() {
        LangChain4jModel retryable = new LangChain4jModel(
                new ThrowingChatModel(new dev.langchain4j.exception.RateLimitException("slow")), null);
        assertThrows(RetryableException.class,
                () -> retryable.complete(List.of(), List.of()));

        LangChain4jModel nonRetryable = new LangChain4jModel(
                new ThrowingChatModel(new dev.langchain4j.exception.AuthenticationException("bad key")), null);
        assertThrows(NonRetryableException.class,
                () -> nonRetryable.complete(List.of(), List.of()));
    }

    @Test
    void streamUsesStreamingModelOrFallsBack() {
        FakeStreamingModel streaming = new FakeStreamingModel();
        LangChain4jModel model = new LangChain4jModel(
                new FakeChatModel(ChatResponse.builder().aiMessage(AiMessage.from("Hi")).build()),
                streaming);

        StringBuilder tokens = new StringBuilder();
        AtomicReference<Model.Response> completed = new AtomicReference<>();
        model.stream(List.of(Map.of("role", "user", "content", "hi")), List.of(),
                new Model.StreamingCallback() {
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

        LangChain4jModel fallback = new LangChain4jModel(
                new FakeChatModel(ChatResponse.builder().aiMessage(AiMessage.from("fallback")).build()),
                null);
        StringBuilder fallbackTokens = new StringBuilder();
        fallback.stream(List.of(), List.of(), new Model.StreamingCallback() {
            @Override
            public void onToken(String token) {
                fallbackTokens.append(token);
            }

            @Override
            public void onComplete(Model.Response response) {
            }

            @Override
            public void onError(Throwable error) {
                throw new AssertionError(error);
            }
        });
        assertEquals("fallback", fallbackTokens.toString());
    }

    @Test
    void invalidToolArgumentsFallBackToRaw() {
        ChatResponse response = ChatResponse.builder()
                .aiMessage(AiMessage.from("", List.of(
                        ToolExecutionRequest.builder()
                                .id("c1")
                                .name("read_file")
                                .arguments("not-json")
                                .build())))
                .build();
        LangChain4jModel model = new LangChain4jModel(new FakeChatModel(response), null);

        Model.Response result = model.complete(List.of(), List.of());
        assertEquals("not-json", result.toolCalls().getFirst().args().get("raw"));
    }

    @Test
    void fakeModelStillWorks() {
        FakeModel fake = new FakeModel(List.of("Hello", "World"));
        assertEquals("Hello", fake.complete(List.of(), List.of()).content());
        assertEquals("World", fake.complete(List.of(), List.of()).content());
    }

    @Test
    void fileSystemToolsAndAiServicesFactory(@TempDir Path tempDir) throws Exception {
        Tools tools = new Tools();
        FileSystemTools fileSystemTools = new FileSystemTools(tools);
        assertEquals(4, fileSystemTools.toolSpecifications().size());
        Path file = tempDir.resolve("x.txt");
        assertTrue(fileSystemTools.writeFile(file.toString(), "hello").startsWith("OK:"));
        assertTrue(fileSystemTools.readFile(file.toString()).contains("hello"));
        assertTrue(fileSystemTools.searchReplace(file.toString(), "hello", "world").startsWith("OK:"));
        assertEquals("world", Files.readString(file));
        assertTrue(fileSystemTools.bash("echo hi").contains("hi"));

        FakeChatModel chatModel = new FakeChatModel(ChatResponse.builder()
                .aiMessage(AiMessage.from("assistant reply"))
                .build());
        LangChain4jAssistant assistant = LangChain4jAssistantFactory.create(chatModel, tools);
        assertEquals("assistant reply", assistant.chat("hi"));
    }

    private static final class FakeChatModel implements ChatModel {
        private final ChatResponse response;
        private ChatRequest lastRequest;

        private FakeChatModel(ChatResponse response) {
            this.response = response;
        }

        @Override
        public ChatResponse doChat(ChatRequest request) {
            this.lastRequest = request;
            return response;
        }
    }

    private static final class ThrowingChatModel implements ChatModel {
        private final RuntimeException error;

        private ThrowingChatModel(RuntimeException error) {
            this.error = error;
        }

        @Override
        public ChatResponse doChat(ChatRequest request) {
            throw error;
        }
    }

    private static final class FakeStreamingModel implements StreamingChatModel {
        @Override
        public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
            handler.onPartialResponse("H");
            handler.onPartialResponse("i");
            handler.onCompleteResponse(ChatResponse.builder()
                    .aiMessage(AiMessage.from("Hi"))
                    .build());
        }
    }
}
