package com.paygrid.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Token bucket kept in Redis so that several gateway instances share one budget per merchant.
 * The whole read-refill-take cycle runs as one Lua script, so it is atomic: two gateways can never both take the
 * last token. Redis time (not the gateway's clock) is used, so clock skew between gateways does not matter.
 *
 * If Redis is unreachable the limiter fails open: a rate-limiter outage must not become a payments outage.
 */
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private static final String LUA = """
            local t = redis.call('TIME')
            local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            local rate = tonumber(ARGV[1])
            local capacity = tonumber(ARGV[2])
            local d = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
            local tokens = tonumber(d[1])
            local ts = tonumber(d[2])
            if tokens == nil then
              tokens = capacity
              ts = now
            end
            tokens = math.min(capacity, tokens + math.max(0, now - ts) * rate / 1000)
            local allowed = 0
            local retry = 0
            if tokens >= 1 then
              tokens = tokens - 1
              allowed = 1
            else
              retry = math.ceil((1 - tokens) / rate * 1000)
            end
            redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', tostring(now))
            redis.call('PEXPIRE', KEYS[1], math.ceil(capacity / rate * 1000) + 1000)
            return {allowed, math.floor(tokens), retry}
            """;

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> SCRIPT = new DefaultRedisScript<>(LUA, List.class);

    private final ReactiveStringRedisTemplate redis;

    public RedisRateLimiter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Decision> tryAcquire(String key, int ratePerSec) {
        int rate = Math.max(1, ratePerSec);
        return redis.execute(SCRIPT, List.of("pg:rl:" + key), List.of(String.valueOf(rate), String.valueOf(rate)))
                .next()
                .map(result -> {
                    List<?> r = (List<?>) result;
                    return new Decision(((Number) r.get(0)).longValue() == 1,
                            ((Number) r.get(1)).longValue(),
                            ((Number) r.get(2)).longValue());
                })
                .onErrorResume(e -> {
                    log.warn("rate limiter unavailable, allowing request: {}", e.toString());
                    return Mono.just(new Decision(true, -1, 0));
                });
    }
}
