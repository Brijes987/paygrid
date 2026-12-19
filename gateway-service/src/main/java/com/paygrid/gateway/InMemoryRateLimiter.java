package com.paygrid.gateway;

import reactor.core.publisher.Mono;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Single-instance limiter. The clock is injectable so tests can move time without sleeping. */
public class InMemoryRateLimiter implements RateLimiter {

    private static final int MAX_BUCKETS = 10_000;
    private static final long IDLE_EVICT_NANOS = 60_000_000_000L;

    private static final class Bucket {
        double tokens;
        volatile long lastNanos;

        Bucket(double tokens, long lastNanos) {
            this.tokens = tokens;
            this.lastNanos = lastNanos;
        }
    }

    private final LongSupplier nanoClock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public InMemoryRateLimiter(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    @Override
    public Mono<Decision> tryAcquire(String key, int ratePerSec) {
        return Mono.fromSupplier(() -> acquire(key, ratePerSec));
    }

    private Decision acquire(String key, int ratePerSec) {
        int rate = Math.max(1, ratePerSec);
        long now = nanoClock.getAsLong();
        evictIfLarge(now);
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(rate, now));
        synchronized (bucket) {
            double elapsedSeconds = (now - bucket.lastNanos) / 1_000_000_000.0;
            bucket.tokens = Math.min(rate, bucket.tokens + Math.max(0, elapsedSeconds) * rate);
            bucket.lastNanos = now;
            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                return new Decision(true, (long) Math.floor(bucket.tokens), 0);
            }
            long retryAfterMillis = (long) Math.ceil((1 - bucket.tokens) / rate * 1000);
            return new Decision(false, 0, retryAfterMillis);
        }
    }

    private void evictIfLarge(long now) {
        if (buckets.size() > MAX_BUCKETS) {
            buckets.values().removeIf(b -> now - b.lastNanos > IDLE_EVICT_NANOS);
        }
    }
}
