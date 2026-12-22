package com.paygrid.outbox;

/** Builds a W3C trace-context header value: version-traceId-spanId-flags (https://www.w3.org/TR/trace-context/). */
public final class Traceparent {

    private Traceparent() {}

    /** Returns null when the ids are missing or not valid hex, so a bad id never breaks saving an event. */
    public static String format(String traceId, String spanId, boolean sampled) {
        if (traceId == null || spanId == null) {
            return null;
        }
        String trace = "0".repeat(Math.max(0, 32 - traceId.length())) + traceId;   // some tracers use 16-char ids
        if (trace.length() != 32 || spanId.length() != 16 || !isHex(trace) || !isHex(spanId)) {
            return null;
        }
        return "00-" + trace + "-" + spanId + "-" + (sampled ? "01" : "00");
    }

    private static boolean isHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.digit(s.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }
}
