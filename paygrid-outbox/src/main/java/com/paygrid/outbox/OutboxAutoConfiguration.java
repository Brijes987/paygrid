package com.paygrid.outbox;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Wires the outbox into any service that has this library on its classpath.
 * @AutoConfigurationPackage makes JPA find OutboxEvent / OutboxRepository in this package.
 */
@AutoConfiguration(after = KafkaAutoConfiguration.class)
@AutoConfigurationPackage
public class OutboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OutboxService outboxService(OutboxRepository repository) {
        return new OutboxService(repository);
    }

    @Bean
    @ConditionalOnMissingBean(EventPublisher.class)
    public EventPublisher kafkaEventPublisher(KafkaTemplate<String, String> kafkaTemplate) {
        return new KafkaEventPublisher(kafkaTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public OutboxRelay outboxRelay(OutboxRepository repository, EventPublisher publisher) {
        return new OutboxRelay(repository, publisher);
    }

    /** The background poller. Tests switch it off (paygrid.outbox.relay-enabled=false) and call the relay by hand. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "paygrid.outbox.relay-enabled", havingValue = "true", matchIfMissing = true)
    static class RelayScheduling {
    }
}
