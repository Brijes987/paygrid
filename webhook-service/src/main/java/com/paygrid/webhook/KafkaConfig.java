package com.paygrid.webhook;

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

    /** Declared here as well as in payment-service, so it exists whichever service starts first. Same settings. */
    @Bean
    @ConditionalOnProperty(name = "paygrid.kafka.topics-enabled", havingValue = "true", matchIfMissing = true)
    public NewTopic paymentStatusTopic() {
        return TopicBuilder.name(Topics.PAYMENT_STATUS).partitions(3).replicas(1).build();
    }

    /** Retry a failing message 3 times, one second apart, then park it on "<topic>.DLT". */
    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaTemplate<Object, Object> template) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, exception) -> new TopicPartition(record.topic() + ".DLT", -1));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3L));
    }
}
