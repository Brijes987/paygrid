package com.paygrid.gateway;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryRateLimiterTest {

    private final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    private final InMemoryRateLimiter limiter = new InMemoryRateLimiter(nanos::get);

    private RateLimiter.Decision take(String key, int rate) {
        return limiter.tryAcquire(key, rate).block();
    }

    private void advanceMillis(long ms) {
        nanos.addAndGet(ms * 1_000_000L);
    }

    @Test
    void allowsABurstUpToTheRateThenRejects() {
        assertThat(take("m", 3).allowed()).isTrue();
        assertThat(take("m", 3).allowed()).isTrue();
        var third = take("m", 3);
        assertThat(third.allowed()).isTrue();
        assertThat(third.remaining()).isZero();

        var rejected = take("m", 3);
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterMillis()).isBetween(1L, 334L);
    }

    @Test
    void tokensComeBackOverTime() {
        for (int i = 0; i < 3; i++) take("m", 3);
        assertThat(take("m", 3).allowed()).isFalse();

        advanceMillis(340);                       // 3 per second -> one token every 333 ms
        assertThat(take("m", 3).allowed()).isTrue();
        assertThat(take("m", 3).allowed()).isFalse();

        advanceMillis(10_000);                    // long idle: refills only up to the burst size
        for (int i = 0; i < 3; i++) assertThat(take("m", 3).allowed()).isTrue();
        assertThat(take("m", 3).allowed()).isFalse();
    }

    @Test
    void keysDoNotShareABucket() {
        assertThat(take("a", 1).allowed()).isTrue();
        assertThat(take("a", 1).allowed()).isFalse();
        assertThat(take("b", 1).allowed()).isTrue();
    }

    @Test
    void zeroOrNegativeRateStillAllowsOneRequestPerSecond() {
        assertThat(take("z", 0).allowed()).isTrue();
        assertThat(take("z", 0).allowed()).isFalse();
    }
}
