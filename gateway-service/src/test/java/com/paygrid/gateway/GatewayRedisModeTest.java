package com.paygrid.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gateway must start with rate-limit-store=redis (what Docker and Kubernetes use). Redis itself is not needed:
 * connections are opened lazily. This once failed in Docker with a bean name clash against Spring Cloud Gateway's own
 * "redisRateLimiter", which no other test could see because they all use the in-memory limiter.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "paygrid.gateway.rate-limit-store=redis",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1"})
class GatewayRedisModeTest {

    @Autowired
    RateLimiter limiter;

    @Test
    void startsWithTheRedisLimiter() {
        assertThat(limiter).isInstanceOf(RedisRateLimiter.class);
    }
}
