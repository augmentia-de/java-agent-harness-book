package de.augmentia.harness;

import de.augmentia.harness.core.Model;
import de.augmentia.harness.model.FakeModel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StreamingTest {

    @Test
    void fakeModelStreamsCharByChar() {
        FakeModel model = new FakeModel()
                .enqueue(new Model.Response("stream", List.of(), 6, 0.0));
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

        assertEquals("stream", tokens.toString());
        assertEquals("stream", completed.get().content());
    }
}
