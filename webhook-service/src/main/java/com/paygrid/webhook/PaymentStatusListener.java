package com.paygrid.webhook;

import com.paygrid.common.events.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Thin Kafka adapter: the logic lives in PaymentStatusHandler, which is testable without a broker. */
@Component
public class PaymentStatusListener {

    private final PaymentStatusHandler handler;

    public PaymentStatusListener(PaymentStatusHandler handler) {
        this.handler = handler;
    }

    @KafkaListener(topics = Topics.PAYMENT_STATUS, groupId = "webhook-service",
            autoStartup = "${paygrid.kafka.listener-enabled:true}")
    public void onMessage(ConsumerRecord<String, String> record) {
        handler.handle(record.value());
    }
}
