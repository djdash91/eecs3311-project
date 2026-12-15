package ca.yorku.accessfix.eval;

import ca.yorku.accessfix.llm.ContentBlock;
import ca.yorku.accessfix.llm.LLMRequest;
import ca.yorku.accessfix.llm.LLMResponse;
import ca.yorku.accessfix.llm.Message;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Thread-local holder for the active KUMA evaluation step's {@link EvalTrace} and helpers to
 * serialize model/tool payloads into OpenTelemetry GenAI semantic attributes.
 */
public final class EvalTraceContext {

    private static final ThreadLocal<EvalTrace> CURRENT = new ThreadLocal<>();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private EvalTraceContext() {
    }

    public static AutoCloseable bind(EvalTrace trace) {
        EvalTrace previous = CURRENT.get();
        if (trace == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(trace);
        }
        return () -> {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    public static EvalTrace current() {
        return CURRENT.get();
    }

    public static String serializeInputMessages(LLMRequest request) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (request.system() != null && !request.system().isBlank()) {
            out.add(Map.of("role", "system", "content", request.system()));
        }
        for (Message message : request.messages()) {
            if (message.role() == Message.Role.USER) {
                appendUserMessage(out, message.content());
            } else {
                appendAssistantMessage(out, message.content());
            }
        }
        return serializeJson(out);
    }

    public static String serializeOutputMessages(LLMResponse response) {
        List<Map<String, Object>> out = new ArrayList<>();
        appendAssistantMessage(out, response.content());
        return serializeJson(out);
    }

    public static String serializeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JacksonException e) {
            return String.valueOf(value);
        }
    }

    private static void appendUserMessage(List<Map<String, Object>> out, List<ContentBlock> blocks) {
        StringBuilder textContent = new StringBuilder();
        for (ContentBlock block : blocks) {
            switch (block) {
                case ContentBlock.Text text -> appendPart(textContent, text.text());
                case ContentBlock.Image image -> appendPart(textContent, "[image: " + image.mediaType() + "]");
                case ContentBlock.ToolResultBlock result -> {
                    Map<String, Object> toolMsg = new LinkedHashMap<>();
                    toolMsg.put("role", "tool");
                    toolMsg.put("tool_call_id", result.toolUseId());
                    String content = result.content();
                    if (result.image() != null) {
                        content = content + " [image: " + result.image().mediaType() + "]";
                    }
                    toolMsg.put("content", content);
                    out.add(toolMsg);
                }
                default -> {
                    // Thinking/ToolUse blocks do not appear in user messages.
                }
            }
        }
        if (!textContent.isEmpty()) {
            Map<String, Object> userMsg = new LinkedHashMap<>();
            userMsg.put("role", "user");
            userMsg.put("content", textContent.toString());
            out.add(userMsg);
        }
    }

    private static void appendAssistantMessage(List<Map<String, Object>> out, List<ContentBlock> blocks) {
        StringBuilder textContent = new StringBuilder();
        List<Map<String, Object>> toolCalls = new ArrayList<>();
        for (ContentBlock block : blocks) {
            switch (block) {
                case ContentBlock.Text text -> appendPart(textContent, text.text());
                case ContentBlock.ToolUse call -> {
                    Map<String, Object> fn = new LinkedHashMap<>();
                    fn.put("name", call.name());
                    fn.put("arguments", serializeJson(call.input() == null ? Map.of() : call.input()));
                    Map<String, Object> tc = new LinkedHashMap<>();
                    tc.put("id", call.id());
                    tc.put("type", "function");
                    tc.put("function", fn);
                    toolCalls.add(tc);
                }
                default -> {
                    // Omit Thinking/RedactedThinking signatures from OTel trace messages.
                }
            }
        }
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "assistant");
        if (!textContent.isEmpty() || toolCalls.isEmpty()) {
            msg.put("content", textContent.toString());
        }
        if (!toolCalls.isEmpty()) {
            msg.put("tool_calls", toolCalls);
        }
        out.add(msg);
    }

    private static void appendPart(StringBuilder builder, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (!builder.isEmpty()) {
            builder.append('\n');
        }
        builder.append(text);
    }
}
