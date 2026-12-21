package com.paygrid.webhook;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns the dispatcher's @Scheduled polling on. Tests switch it off and call the dispatcher themselves. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "paygrid.webhook.dispatcher-enabled", havingValue = "true", matchIfMissing = true)
public class WebhookSchedulingConfig {
}
