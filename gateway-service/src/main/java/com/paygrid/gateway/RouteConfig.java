package com.paygrid.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JConfigBuilder;
import org.springframework.cloud.client.circuitbreaker.Customizer;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

import java.time.Duration;

/**
 * Only what is listed here is reachable from outside. The internal authenticate endpoint
 * (/api/v1/merchants/internal/...) and the ledger API (except the merchant's own /api/v1/disputes) deliberately have no route, so they answer 404.
 */
@Configuration
public class RouteConfig {

    @Bean
    RouteLocator routes(RouteLocatorBuilder builder, GatewayProperties props) {
        return builder.routes()
                // public: anyone can register (rate limited per IP by the auth filter)
                .route("merchant-register", r -> r.method(HttpMethod.POST).and().path("/api/v1/merchants")
                        .filters(f -> f.circuitBreaker(c -> c.setName("merchants")
                                .setFallbackUri("forward:/fallback/merchants")))
                        .uri(props.merchantServiceUrl()))
                // a merchant may read its own record or rotate its own key; the {id} must be a UUID-like value,
                // which keeps "internal" out of this route
                .route("merchant-self", r -> r.path("/api/v1/merchants/{id:[0-9a-fA-F-]+}/**")
                        .filters(f -> f.circuitBreaker(c -> c.setName("merchants")
                                .setFallbackUri("forward:/fallback/merchants")))
                        .uri(props.merchantServiceUrl()))
                // dashboard sign-in: login is public (rate limited per IP), logout and "me" need a session
                .route("auth", r -> r.path("/api/v1/auth/**")
                        .filters(f -> f.circuitBreaker(c -> c.setName("auth")
                                .setFallbackUri("forward:/fallback/auth")))
                        .uri(props.merchantServiceUrl()))
                .route("payments", r -> r.path("/api/v1/payments/**")
                        .filters(f -> f.circuitBreaker(c -> c.setName("payments")
                                .setFallbackUri("forward:/fallback/payments")))
                        .uri(props.paymentServiceUrl()))
                // merchants manage their own webhook endpoints and see their own deliveries
                .route("webhooks", r -> r.path("/api/v1/webhooks/**")
                        .filters(f -> f.circuitBreaker(c -> c.setName("webhooks")
                                .setFallbackUri("forward:/fallback/webhooks")))
                        .uri(props.webhookServiceUrl()))
                // a merchant sees its own payouts and what it is owed (the finance API of settlement-service stays unrouted)
                .route("payouts", r -> r.path("/api/v1/payouts/**")
                        .filters(f -> f.circuitBreaker(c -> c.setName("payouts")
                                .setFallbackUri("forward:/fallback/payouts")))
                        .uri(props.settlementServiceUrl()))
                // a merchant sees and answers its own disputes. Only /api/v1/disputes is routed to the ledger-service:
                // the rest of the ledger API, including the platform side of disputes, stays unreachable from outside.
                .route("disputes", r -> r.path("/api/v1/disputes/**")
                        .filters(f -> f.circuitBreaker(c -> c.setName("disputes")
                                .setFallbackUri("forward:/fallback/disputes")))
                        .uri(props.ledgerServiceUrl()))
                .build();
    }

    /**
     * Opens the circuit when half of the last 20 calls to a service fail, then fails fast for 10 seconds instead of
     * piling requests onto a service that is down. The 10 second time limit is higher than the slowest normal call.
     */
    @Bean
    Customizer<ReactiveResilience4JCircuitBreakerFactory> circuitBreakerDefaults() {
        return factory -> factory.configureDefault(id -> new Resilience4JConfigBuilder(id)
                .circuitBreakerConfig(CircuitBreakerConfig.custom()
                        .slidingWindowSize(20)
                        .minimumNumberOfCalls(5)
                        .failureRateThreshold(50)
                        .waitDurationInOpenState(Duration.ofSeconds(10))
                        .permittedNumberOfCallsInHalfOpenState(3)
                        .build())
                .timeLimiterConfig(TimeLimiterConfig.custom()
                        .timeoutDuration(Duration.ofSeconds(10))
                        .build())
                .build());
    }
}
