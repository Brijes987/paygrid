package com.paygrid.ledger;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.common.PayGridException;
import com.paygrid.common.events.LedgerPostedEvent;
import com.paygrid.common.events.LedgerPostingFailedEvent;
import com.paygrid.common.events.PaymentCapturedEvent;
import com.paygrid.common.events.Topics;
import com.paygrid.outbox.OutboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * The ledger side of the saga. On PaymentCaptured it books the money and, in the SAME transaction,
 * records a LedgerPosted event in the outbox. If the ledger rejects the capture for a business reason,
 * it records LedgerPostingFailed instead, which makes payment-service refund the payment (compensation).
 *
 * Kafka may deliver the same event twice. That is safe: the ledger posting is idempotent by reference,
 * and a replayed posting does not add a second LedgerPosted event.
 */
@Component
public class PaymentEventHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventHandler.class);

    private final ObjectMapper mapper;
    private final CapturePostingService capture;
    private final OutboxService outbox;
    private final TransactionTemplate tx;
    private final LedgerMetrics metrics;

    public PaymentEventHandler(ObjectMapper mapper, CapturePostingService capture, OutboxService outbox,
                               PlatformTransactionManager txManager, LedgerMetrics metrics) {
        this.metrics = metrics;
        this.mapper = mapper;
        this.capture = capture;
        this.outbox = outbox;
        this.tx = new TransactionTemplate(txManager);
    }

    public void handle(String eventType, String payload) {
        if (!"PaymentCaptured".equals(eventType)) {
            log.debug("Ignoring payment event of type '{}'", eventType);
            return;
        }
        PaymentCapturedEvent event = read(payload);
        try {
            boolean[] fresh = {false};   // stays false for a redelivered event, which posts nothing new
            capture.postCapture(event.paymentId(), event.merchantId(), event.amount(), event.currency(),
                    ledgerTx -> {
                        fresh[0] = true;
                        emit(event.paymentId(), "LedgerPosted",
                                new LedgerPostedEvent(event.paymentId(), event.merchantId(), ledgerTx.getId()));
                    });
            if (fresh[0]) {
                metrics.capture("posted", event.amount());
            }
        } catch (PayGridException rejected) {
            metrics.capture("rejected", event.amount());
            log.warn("Ledger rejected capture of payment {}: {}", event.paymentId(), rejected.getMessage());
            tx.executeWithoutResult(status -> emit(event.paymentId(), "LedgerPostingFailed",
                    new LedgerPostingFailedEvent(event.paymentId(), event.merchantId(),
                            rejected.code() + ": " + rejected.getMessage())));
        }
    }

    private void emit(UUID paymentId, String eventType, Object event) {
        String id = paymentId.toString();
        outbox.add(Topics.LEDGER_EVENTS, id, "Payment", id, eventType, json(event));
    }

    private PaymentCapturedEvent read(String payload) {
        try {
            return mapper.readValue(payload, PaymentCapturedEvent.class);
        } catch (JsonProcessingException e) {
            // a malformed message can never succeed: let the error handler retry, then dead-letter it
            throw new IllegalArgumentException("Malformed PaymentCaptured event", e);
        }
    }

    private String json(Object event) {
        try {
            return mapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize event", e);
        }
    }
}
