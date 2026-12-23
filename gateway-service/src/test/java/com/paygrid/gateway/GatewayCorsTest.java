package com.paygrid.gateway;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Duration;

/** The dashboard runs on another origin, so the browser sends a preflight first and needs CORS headers on errors too. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "paygrid.gateway.cors-allowed-origins=http://localhost:5173")
class GatewayCorsTest {

    static final StubServer merchants = new StubServer(r -> new StubServer.Response(401, "{}"));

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

    private WebTestClient web() {
        return injected.mutate().responseTimeout(Duration.ofSeconds(30)).build();
    }

    @Test
    void preflightIsAnsweredWithoutAnApiKey() {
        web().method(HttpMethod.OPTIONS).uri("/api/v1/payments")
                .header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "authorization")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:5173")
                .expectHeader().exists("Access-Control-Allow-Headers");
    }

    @Test
    void rejectedRequestStillCarriesCorsHeaders() {
        web().get().uri("/api/v1/payments").header("Origin", "http://localhost:5173").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:5173");
    }

    @Test
    void unknownOriginGetsNoCorsHeaders() {
        web().method(HttpMethod.OPTIONS).uri("/api/v1/payments")
                .header("Origin", "http://evil.example")
                .header("Access-Control-Request-Method", "GET")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist("Access-Control-Allow-Origin");
    }
}
