package ca.yorku.accessfix.eval;

import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owns the OTLP HTTP/protobuf trace exporter for one Input in a persistent KUMA evaluation session.
 */
public final class EvalTrace implements AutoCloseable {

    private final CheckedExporter exporter;
    private final SdkTracerProvider tracerProvider;
    private final String provider;
    private final String modelName;

    private EvalTrace(CheckedExporter exporter, String provider, String modelName) {
        this.exporter = exporter;
        this.tracerProvider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build();
        this.provider = provider;
        this.modelName = modelName;
    }

    public static EvalTrace fromSettings(Map<String, Object> settings, String provider, String modelName) {
        if (settings == null) {
            throw new IllegalStateException("Missing otlp settings");
        }
        String endpoint = stringSetting(settings, "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT");
        String protocol = stringSetting(settings, "OTEL_EXPORTER_OTLP_TRACES_PROTOCOL");
        String headers = stringSetting(settings, "OTEL_EXPORTER_OTLP_TRACES_HEADERS");
        String prefix = "Authorization=";
        if (!"http/protobuf".equals(protocol) || !headers.startsWith(prefix + "Bearer ")) {
            throw new IllegalStateException("Expected the OTLP settings from the course runner");
        }
        SpanExporter delegate = OtlpHttpSpanExporter.builder()
                .setEndpoint(endpoint)
                .addHeader("Authorization", headers.substring(prefix.length()))
                .setTimeout(Duration.ofSeconds(3))
                .build();
        return new EvalTrace(new CheckedExporter(delegate), provider, modelName);
    }

    static EvalTrace forTest(SpanExporter exporter, String provider, String modelName) {
        return new EvalTrace(new CheckedExporter(exporter), provider, modelName);
    }

    private static String stringSetting(Map<String, Object> settings, String key) {
        Object value = settings.get(key);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalStateException("Missing OTLP setting: " + key);
        }
        return text;
    }

    public Tracer tracer() {
        return tracerProvider.get("ca.yorku.accessfix.eval");
    }

    public String provider() {
        return provider;
    }

    public String modelName() {
        return modelName;
    }

    public void requireDelivered() {
        boolean flushed = tracerProvider.forceFlush().join(4, TimeUnit.SECONDS).isSuccess();
        boolean delivered = !exporter.exports.isEmpty()
                && CompletableResultCode.ofAll(exporter.exports).join(4, TimeUnit.SECONDS).isSuccess();
        if (!flushed || !delivered) {
            throw new IllegalStateException("Trace export failed");
        }
    }

    @Override
    public void close() {
        tracerProvider.close();
    }

    private static final class CheckedExporter implements SpanExporter {
        private final SpanExporter delegate;
        private final Collection<CompletableResultCode> exports = new ConcurrentLinkedQueue<>();

        CheckedExporter(SpanExporter delegate) {
            this.delegate = delegate;
        }

        @Override
        public CompletableResultCode export(Collection<SpanData> spans) {
            CompletableResultCode result = delegate.export(spans);
            exports.add(result);
            return result;
        }

        @Override
        public CompletableResultCode flush() {
            return delegate.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return delegate.shutdown();
        }
    }
}
