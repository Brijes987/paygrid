package com.paygrid.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Lets the merchant dashboard (a browser app on another origin) call the API.
 * This is a WebFilter, so it runs before the API key filter: a browser's preflight (OPTIONS) request carries no API
 * key and must be answered without one, and a 401 or 429 must still carry the CORS headers or the browser hides the
 * error body from the dashboard.
 * Only the origins listed in paygrid.gateway.cors-allowed-origins are accepted (default: the Vite dev server).
 */
@Configuration
public class CorsConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    CorsWebFilter corsWebFilter(
            @Value("${paygrid.gateway.cors-allowed-origins:http://localhost:5173}") String origins) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "X-Api-Key", "Content-Type", "Idempotency-Key", "X-Request-Id"));
        cors.setExposedHeaders(List.of("X-Request-Id", "X-RateLimit-Limit", "X-RateLimit-Remaining", "Retry-After",
                "Idempotent-Replayed"));
        cors.setMaxAge(3600L);
        // Credentials stay off: the dashboard's session cookie is only ever sent same-origin (nginx or the dev proxy serve
        // the UI and /api from one origin), so no other origin can use it. X-Requested-With is deliberately not allowed
        // here, which is what makes it a CSRF check: a cross-site page cannot send it.
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return new CorsWebFilter(source);
    }
}
