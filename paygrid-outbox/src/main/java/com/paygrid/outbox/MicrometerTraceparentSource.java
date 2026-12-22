package com.paygrid.outbox;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;

/** Reads the current span from Micrometer Tracing. Looked up lazily, so it also works when tracing is switched off. */
public class MicrometerTraceparentSource implements TraceparentSource {

    private final ObjectProvider<Tracer> tracer;

    public MicrometerTraceparentSource(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer;
    }

    @Override
    public String current() {
        Tracer t = tracer.getIfAvailable();
        if (t == null) {
            return null;
        }
        Span span = t.currentSpan();
        if (span == null) {
            return null;
        }
        TraceContext c = span.context();
        return Traceparent.format(c.traceId(), c.spanId(), Boolean.TRUE.equals(c.sampled()));
    }
}
