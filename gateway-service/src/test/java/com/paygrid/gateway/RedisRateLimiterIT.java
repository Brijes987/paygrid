package com.paygrid.gateway;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** The Lua token bucket against a real Redis: the limit holds, it is atomic under concurrency, and it fails open. */
class RedisRateLimiterIT {

    static GenericContainer<?> redis;
    static LettuceConnectionFactory factory;
    static RedisRateLimiter limiter;

    @BeforeAll
    static void start() {
        redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
        redis.start();
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(redis.getHost(), redis.getMappedPort(6379)));
        factory.afterPropertiesSet();
        limiter = new RedisRateLimiter(new ReactiveStringRedisTemplate(factory));
    }

    @AfterAll
    static void stop() {
        factory.destroy();
        redis.stop();
    }

    private static String key() {
        return "merchant:" + UUID.randomUUID();
    }

    @Test
    void allowsTheBurstThenRejectsWithARetryHint() {
        String k = key();
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryAcquire(k, 5).block().allowed()).as("request %d", i + 1).isTrue();
        }
        RateLimiter.Decision denied = limiter.tryAcquire(k, 5).block();
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterMillis()).isBetween(1L, 1000L);
    }

    @Test
    void refillsOverTime() throws Exception {
        String k = key();
        for (int i = 0; i < 2; i++) limiter.tryAcquire(k, 2).block();
        assertThat(limiter.tryAcquire(k, 2).block().allowed()).isFalse();
        Thread.sleep(1100);
        assertThat(limiter.tryAcquire(k, 2).block().allowed()).isTrue();
    }

    @Test
    void merchantsHaveSeparateBuckets() {
        String a = key();
        String b = key();
        for (int i = 0; i < 3; i++) limiter.tryAcquire(a, 3).block();
        assertThat(limiter.tryAcquire(a, 3).block().allowed()).isFalse();
        assertThat(limiter.tryAcquire(b, 3).block().allowed()).isTrue();
    }

    @Test
    void concurrentCallersNeverGetMoreThanTheBucketHolds() throws Exception {
        String k = key();
        int rate = 10;
        int callers = 60;
        AtomicInteger allowed = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch done = new CountDownLatch(callers);
        for (int i = 0; i < callers; i++) {
            pool.submit(() -> {
                try {
                    go.await();
                    if (limiter.tryAcquire(k, rate).block().allowed()) allowed.incrementAndGet();
                } catch (InterruptedException ignored) {
                } finally {
                    done.countDown();
                }
            });
        }
        go.countDown();
        done.await();
        pool.shutdown();
        // 10 tokens in the bucket, plus whatever refills while 60 calls run (well under a second)
        assertThat(allowed.get()).isBetween(rate, rate + 4);
    }

    @Test
    void failsOpenWhenRedisIsUnreachable() {
        LettuceConnectionFactory dead = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1));
        dead.afterPropertiesSet();
        try {
            RedisRateLimiter broken = new RedisRateLimiter(new ReactiveStringRedisTemplate(dead));
            assertThat(broken.tryAcquire(key(), 1).block().allowed()).isTrue();
        } finally {
            dead.destroy();
        }
    }
}
