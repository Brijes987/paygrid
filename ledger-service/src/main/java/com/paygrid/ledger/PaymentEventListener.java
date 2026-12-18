package com.paygrid.ledger;

import com.paygrid.common.events.Topics;
import com.paygrid.outbox.KafkaEventPublisher;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/** Thin Kafka adapter: all the logic lives in PaymentEventHandler, which is testable without a broker. */
@Component
public class PaymentEventListener {

    private final PaymentEventHandler handler;

    public PaymentEventListener(PaymentEventHandler handler) {
        this.handler = handler;
    }

    @KafkaListener(topics = Topics.PAYMENT_EVENTS, groupId = "ledger-service",
            autoStartup = "${paygrid.kafka.listener-enabled:true}")
    public void onMessage(ConsumerRecord<String, String> record) {
        Header header = record.headers().lastHeader(KafkaEventPublisher.EVENT_TYPE_HEADER);
        String eventType = header == null ? "" : new String(header.value(), StandardCharsets.UTF_8);
        handler.handle(eventType, record.value());
    }
}
