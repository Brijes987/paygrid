package com.paygrid.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param rateLimitStore     "memory" (default, one gateway instance) or "redis" (shared across instances)
 * @param registerRatePerSec per-client-IP limit for the public merchant registration endpoint
 * @param authCacheTtl       how long a resolved API key is remembered; also the delay before a suspension takes effect
 * @param sessionCacheTtl    how long a dashboard session is remembered; short, because signing out must take effect quickly
 * @param internalToken      shared secret sent to the services as X-Internal-Token; empty = not sent (local runs)
 */
@ConfigurationProperties(prefix = "paygrid.gateway")
public record GatewayProperties(
        String merchantServiceUrl,
        String paymentServiceUrl,
        String webhookServiceUrl,
        @DefaultValue("http://localhost:8085") String settlementServiceUrl,
        @DefaultValue("http://localhost:8083") String ledgerServiceUrl,
        @DefaultValue("memory") String rateLimitStore,
        @DefaultValue("5") int registerRatePerSec,
        @DefaultValue("30s") Duration authCacheTtl,
        @DefaultValue("5s") Duration sessionCacheTtl,
        @DefaultValue("") String internalToken) {
}
