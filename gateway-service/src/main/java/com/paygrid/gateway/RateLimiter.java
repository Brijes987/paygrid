package com.paygrid.gateway;

import reactor.core.publisher.Mono;

/** Token bucket: ratePerSec tokens are added per second, up to a burst of ratePerSec. One token per request. */
public interface RateLimiter {

    Mono<Decision> tryAcquire(String key, int ratePerSec);

    /** @param remaining whole tokens left after this call, retryAfterMillis how long to wait when rejected */
    record Decision(boolean allowed, long remaining, long retryAfterMillis) {}
}
