package com.paygrid.gateway;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves an API key to a merchant by asking merchant-service, and remembers the answer for a short time so the
 * hot path does not pay a network round trip per request.
 *
 * Only successful lookups are cached, and the cache is keyed by SHA-256 of the key, so plaintext keys never sit in
 * gateway memory. Trade-off: a merchant suspended in merchant-service keeps working for up to authCacheTtl.
 */
@Component
public class MerchantDirectory {

    private static final int MAX_CACHE_ENTRIES = 10_000;

    private record Cached(MerchantIdentity identity, long expiresAtNanos) {}

    private final WebClient client;
    private final long ttlNanos;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();

    public MerchantDirectory(WebClient.Builder builder, GatewayProperties props) {
        WebClient.Builder b = builder.baseUrl(props.merchantServiceUrl());
        if (props.internalToken() != null && !props.internalToken().isBlank()) {
            b = b.defaultHeader(ApiKeyAuthFilter.INTERNAL_HEADER, props.internalToken());
        }
        this.client = b.build();
        this.ttlNanos = props.authCacheTtl().toNanos();
    }

    public Mono<MerchantIdentity> resolve(String apiKey) {
        String cacheKey = sha256(apiKey);
        Cached hit = cache.get(cacheKey);
        if (hit != null && hit.expiresAtNanos() > System.nanoTime()) {
            return Mono.just(hit.identity());
        }
        return client.post()
                .uri("/api/v1/merchants/internal/authenticate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("apiKey", apiKey))
                .exchangeToMono(resp -> {
                    int status = resp.statusCode().value();
                    if (resp.statusCode().is2xxSuccessful()) {
                        return resp.bodyToMono(MerchantIdentity.class);
                    }
                    Mono<MerchantIdentity> failure;
                    if (status == 401) {
                        failure = Mono.error(new GatewayException(401, "INVALID_API_KEY", "Invalid API key"));
                    } else if (status == 403) {
                        failure = Mono.error(new GatewayException(403, "MERCHANT_SUSPENDED", "Merchant is suspended"));
                    } else {
                        failure = Mono.error(new GatewayException(503, "AUTH_UNAVAILABLE",
                                "Authentication is temporarily unavailable"));
                    }
                    return resp.releaseBody().then(failure);
                })
                .timeout(Duration.ofSeconds(3))
                .doOnNext(identity -> remember(cacheKey, identity))
                .onErrorMap(e -> !(e instanceof GatewayException),
                        e -> new GatewayException(503, "AUTH_UNAVAILABLE", "Authentication is temporarily unavailable"));
    }

    private void remember(String cacheKey, MerchantIdentity identity) {
        long now = System.nanoTime();
        if (cache.size() > MAX_CACHE_ENTRIES) {
            cache.values().removeIf(c -> c.expiresAtNanos() < now);
        }
        cache.put(cacheKey, new Cached(identity, now + ttlNanos));
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
