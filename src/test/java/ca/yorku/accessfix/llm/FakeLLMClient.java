package ca.yorku.accessfix.llm;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;

/** Scripted fake LLMClient for deterministic agent and facade tests. */
public class FakeLLMClient implements LLMClient {

    private final Deque<Function<LLMRequest, LLMResponse>> sendHandlers = new ArrayDeque<>();
    private final Deque<Function<LLMRequest, Object>> structuredHandlers = new ArrayDeque<>();
    private final List<LLMRequest> recordedRequests = new ArrayList<>();

    public FakeLLMClient enqueueResponse(LLMResponse response) {
        sendHandlers.addLast(req -> response);
        return this;
    }

    public FakeLLMClient enqueueHandler(Function<LLMRequest, LLMResponse> handler) {
        sendHandlers.addLast(handler);
        return this;
    }

    public FakeLLMClient enqueueFailure(RuntimeException error) {
        sendHandlers.addLast(req -> {
            throw error;
        });
        return this;
    }

    public FakeLLMClient enqueueStructured(Object value) {
        structuredHandlers.addLast(req -> value);
        return this;
    }

    public FakeLLMClient enqueueStructuredFailure(RuntimeException error) {
        structuredHandlers.addLast(req -> {
            throw error;
        });
        return this;
    }

    public List<LLMRequest> recordedRequests() {
        return List.copyOf(recordedRequests);
    }

    @Override
    public LLMResponse send(LLMRequest request) {
        recordedRequests.add(request);
        if (sendHandlers.isEmpty()) {
            throw new IllegalStateException("No scripted LLMResponse left in FakeLLMClient");
        }
        return sendHandlers.removeFirst().apply(request);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T sendStructured(LLMRequest request, Class<T> type) {
        recordedRequests.add(request);
        if (structuredHandlers.isEmpty()) {
            throw new IllegalStateException("No scripted structured response left in FakeLLMClient");
        }
        return (T) structuredHandlers.removeFirst().apply(request);
    }
}
