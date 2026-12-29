package com.paygrid.gateway;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayTest {

    static final String MID = "11111111-1111-1111-1111-111111111111";
    static final String OTHER = "22222222-2222-2222-2222-222222222222";
    static final String LIMITED = "33333333-3333-3333-3333-333333333333";
    static final String CACHED = "44444444-4444-4444-4444-444444444444";

    static final Map<String, AtomicInteger> authCalls = new ConcurrentHashMap<>();
    static final Pattern API_KEY = Pattern.compile("\"apiKey\"\\s*:\\s*\"([^\"]+)\"");
    static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");

    static final StubServer merchants = new StubServer(GatewayTest::merchantHandler);
    static final StubServer payments = new StubServer(GatewayTest::paymentHandler);

    static String view(String id, int rate) {
        return "{\"id\":\"" + id + "\",\"name\":\"Acme\",\"email\":\"a@b.c\",\"apiKeyPrefix\":\"pg_live_x\","
                + "\"status\":\"ACTIVE\",\"rateLimitPerSec\":" + rate + "}";
    }

    static StubServer.Response merchantHandler(StubServer.Recorded r) {
        if (!"test-internal-token".equals(r.headers().get("x-internal-token"))) {
            return new StubServer.Response(401, "{\"code\":\"INTERNAL_AUTH_REQUIRED\"}");   // what the real service does
        }
        if (r.path().equals("/api/v1/merchants/internal/authenticate")) {
            Matcher m = API_KEY.matcher(r.body());
            String key = m.find() ? m.group(1) : "";
            authCalls.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
            return switch (key) {
                case "pg_live_good" -> new StubServer.Response(200, view(MID, 50));
                case "pg_live_other" -> new StubServer.Response(200, view(OTHER, 50));
                case "pg_live_limited" -> new StubServer.Response(200, view(LIMITED, 1));
                case "pg_live_cached" -> new StubServer.Response(200, view(CACHED, 50));
                case "pg_live_suspended" -> new StubServer.Response(403, "{\"code\":\"MERCHANT_SUSPENDED\"}");
                case "pg_live_boom" -> new StubServer.Response(500, "{\"code\":\"INTERNAL\"}");
                default -> new StubServer.Response(401, "{\"code\":\"INVALID_API_KEY\"}");
            };
        }
        if (r.path().equals("/api/v1/merchants/internal/session")) {
            Matcher m = TOKEN.matcher(r.body());
            String token = m.find() ? m.group(1) : "";
            authCalls.computeIfAbsent("session:" + token, k -> new AtomicInteger()).incrementAndGet();
            return switch (token) {
                case "good-session", "logout-session" -> new StubServer.Response(200, view(MID, 50));
                case "other-session" -> new StubServer.Response(200, view(OTHER, 50));
                default -> new StubServer.Response(401, "{\"code\":\"INVALID_SESSION\"}");
            };
        }
        if (r.path().equals("/api/v1/auth/login")) {
            return new StubServer.Response(200, view(MID, 50));
        }
        if (r.path().equals("/api/v1/auth/logout")) {
            return new StubServer.Response(204, "");
        }
        if (r.path().equals("/api/v1/auth/me")) {
            return new StubServer.Response(200, view(r.headers().get("x-merchant-id"), 50));
        }
        if (r.method().equals("POST") && r.path().equals("/api/v1/merchants")) {
            return new StubServer.Response(201, "{\"merchant\":" + view(MID, 50) + ",\"apiKey\":\"pg_live_new\"}");
        }
        if (r.method().equals("GET") && r.path().startsWith("/api/v1/merchants/")) {
            return new StubServer.Response(200, view(MID, 50));
        }
        return new StubServer.Response(404, "{}");
    }

    static StubServer.Response paymentHandler(StubServer.Recorded r) {
        String seen = r.headers().get("x-merchant-id");
        String idem = r.headers().get("idempotency-key");
        return new StubServer.Response(200, "{\"merchantIdSeen\":" + (seen == null ? "null" : "\"" + seen + "\"")
                + ",\"idempotencyKey\":" + (idem == null ? "null" : "\"" + idem + "\"")
                + ",\"requestIdSeen\":" + (r.headers().get("x-request-id") != null)
                + ",\"cookieSeen\":" + (r.headers().get("cookie") != null)
                + ",\"internalTokenSeen\":" + ("test-internal-token".equals(r.headers().get("x-internal-token"))) + "}");
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("paygrid.gateway.merchant-service-url", merchants::url);
        registry.add("paygrid.gateway.payment-service-url", payments::url);
        registry.add("paygrid.gateway.webhook-service-url", payments::url);   // the stub answers any path
        registry.add("paygrid.gateway.settlement-service-url", payments::url);
        registry.add("paygrid.gateway.ledger-service-url", payments::url);
        registry.add("paygrid.gateway.internal-token", () -> "test-internal-token");
    }

    @AfterAll
    static void stop() {
        merchants.close();
        payments.close();
    }

    @Autowired
    WebTestClient web;

    @Test
    void missingApiKeyIs401() {
        web.get().uri("/api/v1/payments").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("MISSING_API_KEY");
    }

    @Test
    void unknownApiKeyIs401() {
        web.get().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_nope").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_API_KEY");
    }

    @Test
    void suspendedMerchantIs403() {
        web.get().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_suspended").exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("MERCHANT_SUSPENDED");
    }

    @Test
    void merchantServiceFailureIs503NotAnAuthFailure() {
        web.get().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_boom").exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("AUTH_UNAVAILABLE");
    }

    @Test
    void validKeyIsProxiedWithTrustedMerchantHeader() {
        web.post().uri("/api/v1/payments")
                .header("Authorization", "Bearer pg_live_good")
                .header("Idempotency-Key", "order-1")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"amount\":100}")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Request-Id")
                .expectBody()
                .jsonPath("$.merchantIdSeen").isEqualTo(MID)
                .jsonPath("$.idempotencyKey").isEqualTo("order-1")
                .jsonPath("$.requestIdSeen").isEqualTo(true);
    }

    @Test
    void servicesReceiveTheInternalTokenAndCallersCannotSupplyTheirOwn() {
        web.get().uri("/api/v1/payments").header("X-Api-Key", "pg_live_good")
                .header("X-Internal-Token", "guess").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.internalTokenSeen").isEqualTo(true);   // the gateway's value replaced the guess
    }

    @Test
    void registrationReachesMerchantServiceWithTheInternalToken() {
        web.post().uri("/api/v1/merchants").contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"Acme\",\"email\":\"a@b.c\"}").exchange()
                .expectStatus().isCreated();
    }

    @Test
    void proxiedResponsesCarrySecurityHeaders() {
        web.get().uri("/api/v1/payments").header("X-Api-Key", "pg_live_good").exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader().valueEquals("X-Frame-Options", "DENY")
                .expectHeader().exists("Referrer-Policy");
    }

    @Test
    void payoutsAreRoutedForAuthenticatedMerchantsOnly() {
        web.get().uri("/api/v1/payouts/summary").exchange().expectStatus().isUnauthorized();
        web.get().uri("/api/v1/payouts/summary").header("X-Api-Key", "pg_live_good").exchange().expectStatus().isOk();
    }

    @Test
    void disputesAreRoutedForMerchantsButTheLedgerItselfIsNot() {
        web.get().uri("/api/v1/disputes").exchange().expectStatus().isUnauthorized();
        web.get().uri("/api/v1/disputes").header("X-Api-Key", "pg_live_good").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.merchantIdSeen").isEqualTo(MID);
        // the platform side of disputes and the rest of the ledger have no route at all
        web.get().uri("/api/v1/ledger/disputes/" + java.util.UUID.randomUUID()).header("X-Api-Key", "pg_live_good")
                .exchange().expectStatus().isNotFound();
        web.post().uri("/api/v1/ledger/disputes").header("X-Api-Key", "pg_live_good")
                .exchange().expectStatus().isNotFound();
    }

    @Test
    void aSignedInBrowserIsAuthenticatedByItsCookie() {
        web.get().uri("/api/v1/payments").cookie("paygrid_session", "good-session").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.merchantIdSeen").isEqualTo(MID)
                .jsonPath("$.internalTokenSeen").isEqualTo(true)
                .jsonPath("$.cookieSeen").isEqualTo(false);   // services other than sign-in never see the cookie
    }

    @Test
    void aCallerCannotChooseItsIdentityWithACookieEither() {
        web.get().uri("/api/v1/payments").cookie("paygrid_session", "good-session")
                .header("X-Merchant-Id", OTHER).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.merchantIdSeen").isEqualTo(MID);
    }

    @Test
    void anUnknownOrExpiredSessionIs401() {
        web.get().uri("/api/v1/payments").cookie("paygrid_session", "stale-session").exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_SESSION");
    }

    @Test
    void changingDataWithOnlyACookieNeedsTheCsrfHeader() {
        web.post().uri("/api/v1/payments").cookie("paygrid_session", "good-session")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("CSRF_CHECK_FAILED");
        web.post().uri("/api/v1/payments").cookie("paygrid_session", "good-session")
                .header("X-Requested-With", "paygrid-dashboard")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange()
                .expectStatus().isOk();
        // an API key is sent on purpose in a header, so no extra header is needed
        web.post().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_good")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange()
                .expectStatus().isOk();
    }

    @Test
    void loginIsPublicButNeedsTheCsrfHeader() {
        web.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"email\":\"a@b.c\",\"password\":\"whatever-password\"}").exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("CSRF_CHECK_FAILED");
        web.post().uri("/api/v1/auth/login").header("X-Requested-With", "paygrid-dashboard")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"email\":\"a@b.c\",\"password\":\"whatever-password\"}").exchange()
                .expectStatus().isOk();
    }

    @Test
    void meAndLogoutNeedASessionAndMeIsAnsweredForTheSessionsMerchant() {
        web.get().uri("/api/v1/auth/me").exchange().expectStatus().isUnauthorized();
        web.get().uri("/api/v1/auth/me").cookie("paygrid_session", "good-session").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.id").isEqualTo(MID);
    }

    @Test
    void signingOutTakesEffectAtOnceEvenThoughSessionsAreCachedBriefly() {
        web.get().uri("/api/v1/payments").cookie("paygrid_session", "logout-session").exchange().expectStatus().isOk();
        web.get().uri("/api/v1/payments").cookie("paygrid_session", "logout-session").exchange().expectStatus().isOk();
        assertThat(authCalls.get("session:logout-session").get()).isEqualTo(1);   // the second one came from the cache

        web.post().uri("/api/v1/auth/logout").cookie("paygrid_session", "logout-session")
                .header("X-Requested-With", "paygrid-dashboard").exchange().expectStatus().isNoContent();
        web.get().uri("/api/v1/payments").cookie("paygrid_session", "logout-session").exchange().expectStatus().isOk();

        assertThat(authCalls.get("session:logout-session").get()).isEqualTo(2);   // asked again after the sign out
    }

    @Test
    void xApiKeyHeaderWorksToo() {
        web.get().uri("/api/v1/payments").header("X-Api-Key", "pg_live_good").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.merchantIdSeen").isEqualTo(MID);
    }

    @Test
    void callerCannotSpoofTheMerchantHeader() {
        web.get().uri("/api/v1/payments")
                .header("Authorization", "Bearer pg_live_good")
                .header("X-Merchant-Id", OTHER)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.merchantIdSeen").isEqualTo(MID);
    }

    @Test
    void registrationIsPublic() {
        web.post().uri("/api/v1/merchants")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"Acme\",\"email\":\"a@b.c\"}")
                .exchange()
                .expectStatus().isCreated()
                .expectBody().jsonPath("$.apiKey").isEqualTo("pg_live_new");
    }

    @Test
    void merchantCanReadOnlyItsOwnRecord() {
        web.get().uri("/api/v1/merchants/" + MID).header("Authorization", "Bearer pg_live_good").exchange()
                .expectStatus().isOk();
        web.get().uri("/api/v1/merchants/" + OTHER).header("Authorization", "Bearer pg_live_good").exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("FORBIDDEN");
    }

    @Test
    void internalAuthenticateEndpointIsNotExposed() {
        web.post().uri("/api/v1/merchants/internal/authenticate")
                .header("Authorization", "Bearer pg_live_good")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"apiKey\":\"pg_live_good\"}")
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void webhookManagementIsProxiedWithTheTrustedMerchantHeader() {
        web.get().uri("/api/v1/webhooks/endpoints")
                .header("Authorization", "Bearer pg_live_good")
                .header("X-Merchant-Id", OTHER)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.merchantIdSeen").isEqualTo(MID);
        web.get().uri("/api/v1/webhooks/endpoints").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void ledgerApiIsNotExposed() {
        web.get().uri("/api/v1/ledger/trial-balance").header("Authorization", "Bearer pg_live_good").exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void requestsAreRateLimitedPerMerchant() {
        List<Integer> statuses = new ArrayList<>();
        String retryAfter = null;
        for (int i = 0; i < 6; i++) {
            var result = web.get().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_limited")
                    .exchange().returnResult(String.class);
            statuses.add(result.getStatus().value());
            if (result.getStatus().value() == 429 && retryAfter == null) {
                retryAfter = result.getResponseHeaders().getFirst("Retry-After");
            }
        }
        assertThat(statuses.get(0)).isEqualTo(200);
        assertThat(statuses).contains(429);
        assertThat(retryAfter).isNotNull();
        // another merchant is unaffected by LIMITED running out of tokens
        web.get().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_good").exchange()
                .expectStatus().isOk();
    }

    @Test
    void resolvedKeysAreCached() {
        for (int i = 0; i < 3; i++) {
            web.get().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_cached").exchange()
                    .expectStatus().isOk();
        }
        assertThat(authCalls.get("pg_live_cached").get()).isEqualTo(1);
    }
}
