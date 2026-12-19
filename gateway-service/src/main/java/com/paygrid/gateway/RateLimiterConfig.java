package com.paygrid.gateway;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

@Configuration
public class RateLimiterConfig {

    @Bean
    @ConditionalOnProperty(name = "paygrid.gateway.rate-limit-store", havingValue = "memory", matchIfMissing = true)
    RateLimiter inMemoryRateLimiter() {
        return new InMemoryRateLimiter(System::nanoTime);
    }

    @Bean
    @ConditionalOnProperty(name = "paygrid.gateway.rate-limit-store", havingValue = "redis")
    RateLimiter redisRateLimiter(ReactiveStringRedisTemplate redis) {
        return new RedisRateLimiter(redis);
    }
}
