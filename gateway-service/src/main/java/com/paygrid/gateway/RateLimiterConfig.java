package com.paygrid.gateway;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

// Bean names are prefixed on purpose: Spring Cloud Gateway registers its own bean called "redisRateLimiter".
@Configuration
public class RateLimiterConfig {

    @Bean
    @ConditionalOnProperty(name = "paygrid.gateway.rate-limit-store", havingValue = "memory", matchIfMissing = true)
    RateLimiter paygridInMemoryRateLimiter() {
        return new InMemoryRateLimiter(System::nanoTime);
    }

    @Bean
    @ConditionalOnProperty(name = "paygrid.gateway.rate-limit-store", havingValue = "redis")
    RateLimiter paygridRedisRateLimiter(ReactiveStringRedisTemplate redis) {
        return new RedisRateLimiter(redis);
    }
}
