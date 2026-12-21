package com.paygrid.payment;

import com.paygrid.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {

    /** Topic this service publishes to. Three partitions, keyed by payment id. */
    @Bean
    @ConditionalOnProperty(name = "paygrid.kafka.topics-enabled", havingValue = "true", matchIfMissing = true)
    public NewTopic paymentEventsTopic() {
        return TopicBuilder.name(Topics.PAYMENT_EVENTS).partitions(3).replicas(1).build();
    }

    /** Every status change, for the webhook service. Same partitioning rule: keyed by payment id. */
    @Bean
    @ConditionalOnProperty(name = "paygrid.kafka.topics-enabled", havingValue = "true", matchIfMissing = true)
    public NewTopic paymentStatusTopic() {
        return TopicBuilder.name(Topics.PAYMENT_STATUS).partitions(3).replicas(1).build();
    }

    /**
     * A message that keeps failing is retried 3 times, one second apart, then parked on "<topic>.DLT"
     * (dead-letter topic) so it cannot block the partition forever.
     */
    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaTemplate<Object, Object> template) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, exception) -> new TopicPartition(record.topic() + ".DLT", -1));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3L));
    }
}
