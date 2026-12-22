package com.paygrid.outbox;

import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Duration;

/**
 * Wires the outbox into any service that has this library on its classpath.
 * @AutoConfigurationPackage makes JPA find OutboxEvent / OutboxRepository in this package.
 */
@AutoConfiguration(after = {KafkaAutoConfiguration.class, JdbcTemplateAutoConfiguration.class})
@AutoConfigurationPackage
public class OutboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public TraceparentSource traceparentSource(ObjectProvider<Tracer> tracer) {
        return new MicrometerTraceparentSource(tracer);
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxService outboxService(OutboxRepository repository, TraceparentSource traceparent) {
        return new OutboxService(repository, traceparent);
    }

    @Bean
    @ConditionalOnMissingBean(EventPublisher.class)
    public EventPublisher kafkaEventPublisher(KafkaTemplate<String, String> kafkaTemplate) {
        return new KafkaEventPublisher(kafkaTemplate);
    }

    /** How long a copy keeps the publishing lease without renewing it. Failover after a crash takes about this long. */
    @Bean
    @ConditionalOnMissingBean
    public RelayLease relayLease(JdbcTemplate jdbc, @Value("${paygrid.outbox.lease-ttl:15s}") Duration ttl) {
        return new RelayLease(jdbc, ttl);
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxRelay outboxRelay(OutboxRepository repository, EventPublisher publisher, RelayLease lease) {
        return new OutboxRelay(repository, publisher, lease);
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxMetrics outboxMetrics(OutboxRepository repository, RelayLease lease) {
        return new OutboxMetrics(repository, lease);
    }

    /** The background poller. Tests switch it off (paygrid.outbox.relay-enabled=false) and call the relay by hand. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "paygrid.outbox.relay-enabled", havingValue = "true", matchIfMissing = true)
    static class RelayScheduling {
    }
}
