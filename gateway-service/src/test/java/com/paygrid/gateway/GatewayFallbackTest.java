package com.paygrid.gateway;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Duration;

/** payment-service is down (nothing listens on the port): the caller gets a clean 503, not a hung or garbled call. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayFallbackTest {

    static final StubServer merchants = new StubServer(r -> new StubServer.Response(200,
            "{\"id\":\"11111111-1111-1111-1111-111111111111\",\"name\":\"Acme\",\"email\":\"a@b.c\","
                    + "\"apiKeyPrefix\":\"pg_live_x\",\"status\":\"ACTIVE\",\"rateLimitPerSec\":50}"));

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("paygrid.gateway.merchant-service-url", merchants::url);
        registry.add("paygrid.gateway.payment-service-url", () -> "http://127.0.0.1:1");
    }

    @AfterAll
    static void stop() {
        merchants.close();
    }

    @Autowired
    WebTestClient injected;

    /** The first call to a dead port is slow (circuit breaker start-up, and Windows is slow to refuse a connection). */
    private WebTestClient web() {
        return injected.mutate().responseTimeout(Duration.ofSeconds(30)).build();
    }

    @Test
    void deadUpstreamGives503WithFallbackBody() {
        web().get().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_any").exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("UPSTREAM_UNAVAILABLE");
    }

    @Test
    void postToDeadUpstreamAlsoGets503() {
        web().post().uri("/api/v1/payments").header("Authorization", "Bearer pg_live_any")
                .header("Idempotency-Key", "k-1")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("UPSTREAM_UNAVAILABLE");
    }
}
