package com.paygrid.gateway;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The front door. For every routed request it:
 * 1. throws away any X-Merchant-Id the caller sent (they must never be able to choose their own identity),
 * 2. authenticates the caller against merchant-service: an API key (Authorization: Bearer ... or X-Api-Key) for servers,
 *    or the dashboard's session cookie. Browser requests that rely on the cookie must also carry a custom header
 *    (CSRF protection: another site cannot add it without the browser asking this gateway's permission first),
 * 3. rate limits per merchant (per client IP for the public registration endpoint),
 * 4. forwards the request with a trusted X-Merchant-Id and an X-Request-Id for tracing.
 *
 * Requests that match no route (for example the internal authenticate endpoint or the ledger API) never reach
 * this filter: the gateway answers 404 because nothing is exposed for them.
 */
@Component
public class ApiKeyAuthFilter implements GlobalFilter, Ordered {

    static final String MERCHANT_HEADER = "X-Merchant-Id";
    static final String INTERNAL_HEADER = "X-Internal-Token";
    static final String REQUEST_ID_HEADER = "X-Request-Id";
    static final String SESSION_COOKIE = "paygrid_session";
    static final String CSRF_HEADER = "X-Requested-With";
    static final String CSRF_VALUE = "paygrid-dashboard";
    private static final Pattern MERCHANT_PATH = Pattern.compile("^/api/v1/merchants/([^/]+)(/.*)?$");

    private final MerchantDirectory directory;
    private final RateLimiter limiter;
    private final GatewayProperties props;

    public ApiKeyAuthFilter(MerchantDirectory directory, RateLimiter limiter, GatewayProperties props) {
        this.directory = directory;
        this.limiter = limiter;
        this.props = props;
    }

    @Override
    public int getOrder() {
        return -1;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String requestId = request.getHeaders().getFirst(REQUEST_ID_HEADER);
        if (requestId == null || requestId.isBlank()) {
            requestId = UUID.randomUUID().toString();
        }
        exchange.getResponse().getHeaders().set(REQUEST_ID_HEADER, requestId);
        String path = request.getURI().getPath();

        if (isRegistration(request, path)) {
            return admit(exchange, chain, "ip:" + clientIp(request), props.registerRatePerSec(), null, requestId);
        }
        if (isLogin(request, path)) {
            if (!hasCsrfHeader(request)) {
                return reject(exchange, 403, "CSRF_CHECK_FAILED", "Missing " + CSRF_HEADER + " header");
            }
            return admit(exchange, chain, "ip:" + clientIp(request), props.registerRatePerSec(), null, requestId);
        }

        String apiKey = extractApiKey(request);
        String session = apiKey == null ? sessionCookie(request) : null;
        if (apiKey == null && session == null) {
            return reject(exchange, 401, "MISSING_API_KEY",
                    "Send your API key as 'Authorization: Bearer <key>' or 'X-Api-Key: <key>', or sign in to the dashboard");
        }
        if (session != null && isUnsafe(request) && !hasCsrfHeader(request)) {
            return reject(exchange, 403, "CSRF_CHECK_FAILED", "Missing " + CSRF_HEADER + " header");
        }
        final String finalRequestId = requestId;
        Mono<MerchantIdentity> caller = apiKey != null ? directory.resolve(apiKey) : directory.resolveSession(session);
        return caller
                .flatMap(merchant -> {
                    if (session != null && "/api/v1/auth/logout".equals(path)) {
                        directory.forgetSession(session);
                    }
                    if (!merchant.active()) {
                        return reject(exchange, 403, "MERCHANT_SUSPENDED", "Merchant is suspended");
                    }
                    Matcher m = MERCHANT_PATH.matcher(path);
                    if (m.matches() && !m.group(1).equalsIgnoreCase(merchant.id().toString())) {
                        return reject(exchange, 403, "FORBIDDEN", "You can only access your own merchant record");
                    }
                    return admit(exchange, chain, "merchant:" + merchant.id(), merchant.rateLimitPerSec(),
                            merchant.id(), finalRequestId);
                })
                .onErrorResume(GatewayException.class, e -> reject(exchange, e.status(), e.code(), e.getMessage()));
    }

    private Mono<Void> admit(ServerWebExchange exchange, GatewayFilterChain chain, String rateKey, int rate,
                             UUID merchantId, String requestId) {
        return limiter.tryAcquire(rateKey, rate).flatMap(decision -> {
            var responseHeaders = exchange.getResponse().getHeaders();
            responseHeaders.set("X-RateLimit-Limit", String.valueOf(rate));
            responseHeaders.set("X-RateLimit-Remaining", String.valueOf(Math.max(0, decision.remaining())));
            if (!decision.allowed()) {
                long seconds = Math.max(1, (decision.retryAfterMillis() + 999) / 1000);
                responseHeaders.set("Retry-After", String.valueOf(seconds));
                return reject(exchange, 429, "RATE_LIMITED", "Too many requests, slow down");
            }
            ServerHttpRequest mutated = exchange.getRequest().mutate().headers(h -> {
                h.remove(MERCHANT_HEADER);
                h.remove(INTERNAL_HEADER);   // never let a caller choose this one either
                if (!exchange.getRequest().getURI().getPath().startsWith("/api/v1/auth/")) {
                    h.remove(HttpHeaders.COOKIE);   // only the sign-in service needs the session cookie
                }
                if (props.internalToken() != null && !props.internalToken().isBlank()) {
                    h.set(INTERNAL_HEADER, props.internalToken());
                }
                h.set(REQUEST_ID_HEADER, requestId);
                if (merchantId != null) {
                    h.set(MERCHANT_HEADER, merchantId.toString());
                }
            }).build();
            return chain.filter(exchange.mutate().request(mutated).build());
        });
    }

    private static boolean isRegistration(ServerHttpRequest request, String path) {
        return HttpMethod.POST.equals(request.getMethod())
                && ("/api/v1/merchants".equals(path) || "/api/v1/merchants/".equals(path));
    }

    private static boolean isLogin(ServerHttpRequest request, String path) {
        return HttpMethod.POST.equals(request.getMethod()) && "/api/v1/auth/login".equals(path);
    }

    private static boolean isUnsafe(ServerHttpRequest request) {
        HttpMethod m = request.getMethod();
        return !(HttpMethod.GET.equals(m) || HttpMethod.HEAD.equals(m) || HttpMethod.OPTIONS.equals(m));
    }

    private static boolean hasCsrfHeader(ServerHttpRequest request) {
        return CSRF_VALUE.equals(request.getHeaders().getFirst(CSRF_HEADER));
    }

    private static String sessionCookie(ServerHttpRequest request) {
        var cookie = request.getCookies().getFirst(SESSION_COOKIE);
        return (cookie == null || cookie.getValue().isBlank()) ? null : cookie.getValue();
    }

    private static String extractApiKey(ServerHttpRequest request) {
        String auth = request.getHeaders().getFirst("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = auth.substring(7).trim();
            if (!token.isEmpty()) {
                return token;
            }
        }
        String header = request.getHeaders().getFirst("X-Api-Key");
        return (header == null || header.isBlank()) ? null : header.trim();
    }

    /** The socket address, deliberately not X-Forwarded-For: a caller could fake that header to dodge the limit. */
    private static String clientIp(ServerHttpRequest request) {
        var address = request.getRemoteAddress();
        return (address == null || address.getAddress() == null) ? "unknown" : address.getAddress().getHostAddress();
    }

    private static Mono<Void> reject(ServerWebExchange exchange, int status, String code, String message) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatusCode.valueOf(status));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"code\":\"" + code + "\",\"message\":\"" + message + "\",\"timestamp\":\"" + Instant.now() + "\"}";
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
    }
}
