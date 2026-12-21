package com.paygrid.webhook;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * @param retryDelays         wait before retry 1, retry 2, ...; the number of attempts is one more than this list
 * @param allowPrivateTargets false = https only and no private/loopback addresses (production setting)
 */
@ConfigurationProperties(prefix = "paygrid.webhook")
public record WebhookProperties(
        @DefaultValue("5s") Duration timeout,
        @DefaultValue({"10s", "30s", "2m", "10m", "1h", "6h"}) List<Duration> retryDelays,
        @DefaultValue("false") boolean allowPrivateTargets) {

    public int maxAttempts() {
        return retryDelays.size() + 1;
    }
}
