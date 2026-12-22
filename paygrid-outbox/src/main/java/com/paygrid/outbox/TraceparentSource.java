package com.paygrid.outbox;

/** Tells the outbox which trace the current thread is in, as a W3C "traceparent" value, or null if there is none. */
@FunctionalInterface
public interface TraceparentSource {
    String current();
}
