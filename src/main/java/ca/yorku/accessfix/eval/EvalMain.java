package ca.yorku.accessfix.eval;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Persistent JSON-line evaluation entry point for KUMA ({@code --eval-session}). Keeps one
 * {@link EvalAgentSession} alive across all Inputs in a Case, exports per-Input OTel traces, and
 * emits one JSON response per Input on stdout.
 */
public final class EvalMain {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private EvalMain() {
    }

    public static void run(InputStream in, PrintStream out, EvalAgentSession session,
                           String provider, String modelName) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        PrintWriter writer = new PrintWriter(out, true, StandardCharsets.UTF_8);

        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> request = JSON.readValue(line, new TypeReference<>() { });
            String id = String.valueOf(request.get("id"));
            String input = request.get("input") == null ? "" : String.valueOf(request.get("input"));
            @SuppressWarnings("unchecked")
            Map<String, Object> otlp = request.get("otlp") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map
                    : null;

            String answer;
            boolean exported = false;
            try (EvalTrace trace = createTrace(otlp, provider, modelName);
                 AutoCloseable ignored = EvalTraceContext.bind(trace)) {
                answer = executeWithRootSpan(trace, session, input);
                if (trace != null) {
                    try {
                        trace.requireDelivered();
                        exported = true;
                    } catch (RuntimeException exportError) {
                        System.err.println("Trace export incomplete; returning the actual answer.");
                    }
                }
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("id", id);
            response.put("output", answer);
            response.put("telemetry_export_ok", exported);
            writer.println(JSON.writeValueAsString(response));
            if (writer.checkError()) {
                throw new IllegalStateException("Response pipe closed");
            }
        }
    }

    private static EvalTrace createTrace(Map<String, Object> otlp, String provider, String modelName) {
        if (otlp == null || otlp.isEmpty()) {
            return null;
        }
        try {
            return EvalTrace.fromSettings(otlp, provider, modelName);
        } catch (RuntimeException e) {
            System.err.println("Invalid OTLP settings; continuing without trace export: " + e.getMessage());
            return null;
        }
    }

    private static String executeWithRootSpan(EvalTrace trace, EvalAgentSession session, String input) {
        if (trace == null) {
            return session.handleInput(input);
        }
        Span invocation = trace.tracer().spanBuilder("invoke_agent accessfix").startSpan();
        invocation.setAttribute("gen_ai.operation.name", "invoke_agent");
        try (Scope ignored = invocation.makeCurrent()) {
            String answer = session.handleInput(input);
            invocation.setStatus(StatusCode.OK);
            return answer;
        } catch (RuntimeException error) {
            invocation.setStatus(StatusCode.ERROR, error.getMessage());
            throw error;
        } finally {
            invocation.end();
        }
    }
}
