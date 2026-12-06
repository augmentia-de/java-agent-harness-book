package de.augmentia.harness;

import de.augmentia.harness.core.Model;
import de.augmentia.harness.exceptions.NonRetryableException;
import de.augmentia.harness.exceptions.RetryableException;
import de.augmentia.harness.model.SpringAiModel;
import de.augmentia.harness.tools.Tools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.ai.tool.ToolCallback;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpringAiModelTest {

    @Test
    void completeConvertsMessagesToolsAndResponse() {
        ChatResponse response = response(new AssistantMessage("Hello"), 3);
        FakeChatModel chatModel = new FakeChatModel(response, null, null);
        SpringAiModel model = new SpringAiModel(chatModel, new Tools());

        Model.Response result = model.complete(
                List.of(
                        Map.of("role", "system", "content", "rules"),
                        Map.of("role", "user", "content", "hi")),
                toolSchemas());

        assertEquals("Hello", result.content());
        assertEquals(3, result.tokens());
        assertEquals(2, chatModel.lastPrompt.getInstructions().size());
        ToolCallingChatOptions options = (ToolCallingChatOptions) chatModel.lastPrompt.getOptions();
        assertEquals(4, options.getToolCallbacks().size());
        assertEquals(false, options.getInternalToolExecutionEnabled());

        ToolCallback bash = options.getToolCallbacks().getFirst();
        assertTrue(bash.call("{\"cmd\":\"echo hi\"}").contains("hi"));
    }

    @Test
    void completeConvertsToolCallsAndHistory() {
        AssistantMessage message = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(
                        "c1", "function", "read_file", "{\"path\":\"x.txt\"}")))
                .build();
        FakeChatModel chatModel = new FakeChatModel(response(message, 7), null, null);
        SpringAiModel model = new SpringAiModel(chatModel, new Tools());

        Model.Response result = model.complete(List.of(
                Map.of("role", "assistant", "content", "", "tool_calls", List.of(Map.of(
                        "id", "c1",
                        "type", "function",
                        "function", Map.of("name", "read_file", "arguments", "{\"path\":\"x.txt\"}")))),
                Map.of("role", "tool", "tool_call_id", "c1", "content", "file content")),
                List.of());

        assertEquals(1, result.toolCalls().size());
        assertEquals("c1", result.toolCalls().getFirst().id());
        assertEquals("x.txt", result.toolCalls().getFirst().args().get("path"));
        assertEquals(2, chatModel.lastPrompt.getInstructions().size());
        assertTrue(chatModel.lastPrompt.getInstructions().getFirst() instanceof AssistantMessage);
        assertTrue(chatModel.lastPrompt.getInstructions().get(1) instanceof ToolResponseMessage);
    }

    @Test
    void mapsNonTransientAndTransientErrors() {
        SpringAiModel nonTransient = new SpringAiModel(
                new FakeChatModel(null, new NonTransientAiException("bad key"), null), new Tools());
        assertThrows(NonRetryableException.class,
                () -> nonTransient.complete(List.of(), List.of()));

        SpringAiModel transientModel = new SpringAiModel(
                new FakeChatModel(null, new TransientAiException("slow"), null), new Tools());
        assertThrows(RetryableException.class,
                () -> transientModel.complete(List.of(), List.of()));
    }

    @Test
    void streamUsesSpringAiFlux() {
        ChatResponse first = response(new AssistantMessage("H"), 1);
        ChatResponse second = response(new AssistantMessage("i"), 2);
        FakeChatModel chatModel = new FakeChatModel(null, null, Flux.just(first, second));
        SpringAiModel model = new SpringAiModel(chatModel, new Tools());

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
        assertEquals(2, completed.get().tokens());
    }

    @Test
    void invalidToolArgumentsFallBackToRaw() {
        AssistantMessage message = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(
                        "c1", "function", "read_file", "not-json")))
                .build();
        SpringAiModel model = new SpringAiModel(
                new FakeChatModel(response(message, 1), null, null), new Tools());

        Model.Response result = model.complete(List.of(), List.of());
        assertEquals("not-json", result.toolCalls().getFirst().args().get("raw"));
    }

    @Test
    void nativeSpringAiToolsDelegateToHost(@TempDir java.nio.file.Path tempDir) throws Exception {
        de.augmentia.harness.tools.SpringAiFileSystemTools fileSystemTools =
                new de.augmentia.harness.tools.SpringAiFileSystemTools(new Tools());
        java.nio.file.Path file = tempDir.resolve("x.txt");
        assertTrue(fileSystemTools.writeFile(file.toString(), "hello").startsWith("OK:"));
        assertTrue(fileSystemTools.readFile(file.toString()).contains("hello"));
        assertTrue(fileSystemTools.searchReplace(file.toString(), "hello", "world").startsWith("OK:"));
        assertEquals("world", java.nio.file.Files.readString(file));
        assertTrue(fileSystemTools.bash("echo hi").contains("hi"));
    }

    private ChatResponse response(AssistantMessage message, int tokens) {
        return new ChatResponse(
                List.of(new Generation(message)),
                ChatResponseMetadata.builder()
                        .usage(new DefaultUsage(1, Math.max(1, tokens - 1), tokens))
                        .build());
    }

    private List<Map<String, Object>> toolSchemas() {
        return List.of(
                tool("bash", "Run a command", Map.of("cmd", Map.of("type", "string")), List.of("cmd")),
                tool("read_file", "Read a file", Map.of("path", Map.of("type", "string")), List.of("path")),
                tool("write_file", "Write a file", Map.of(
                        "path", Map.of("type", "string"),
                        "content", Map.of("type", "string")), List.of("path", "content")),
                tool("search_replace", "Replace text", Map.of(
                        "path", Map.of("type", "string"),
                        "search", Map.of("type", "string"),
                        "replace", Map.of("type", "string")), List.of("path", "search", "replace")));
    }

    private Map<String, Object> tool(String name, String description,
                                     Map<String, Object> properties, List<String> required) {
        return Map.of("type", "function", "function", Map.of(
                "name", name,
                "description", description,
                "parameters", Map.of(
                        "type", "object",
                        "properties", properties,
                        "required", required)));
    }

    private static final class FakeChatModel implements ChatModel {
        private final ChatResponse response;
        private final RuntimeException error;
        private final Flux<ChatResponse> stream;
        private Prompt lastPrompt;

        private FakeChatModel(ChatResponse response, RuntimeException error, Flux<ChatResponse> stream) {
            this.response = response;
            this.error = error;
            this.stream = stream;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            this.lastPrompt = prompt;
            if (error != null) {
                throw error;
            }
            return response;
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            this.lastPrompt = prompt;
            return stream == null ? Flux.empty() : stream;
        }
    }
}
