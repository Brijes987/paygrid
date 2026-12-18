package com.paygrid.common;

import java.time.Instant;

/** Uniform error body returned by every PayGrid service. */
public record ApiError(String code, String message, Instant timestamp) {
    public static ApiError of(String code, String message) {
        return new ApiError(code, message, Instant.now());
    }
}
