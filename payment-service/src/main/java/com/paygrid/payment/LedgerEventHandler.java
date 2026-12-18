package com.paygrid.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.common.events.LedgerPostedEvent;
import com.paygrid.common.events.LedgerPostingFailedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The payment side of the saga. Reacts to what the ledger reports:
 *  - LedgerPosted        -> note it in the payment's audit trail (the saga finished happily)
 *  - LedgerPostingFailed -> COMPENSATE: refund the capture that the ledger could not book
 * Both reactions are idempotent, because Kafka may deliver an event more than once.
 */
@Component
public class LedgerEventHandler {

    private static final Logger log = LoggerFactory.getLogger(LedgerEventHandler.class);

    private final ObjectMapper mapper;
    private final PaymentService payments;

    public LedgerEventHandler(ObjectMapper mapper, PaymentService payments) {
        this.mapper = mapper;
        this.payments = payments;
    }

    public void handle(String eventType, String payload) {
        try {
            switch (eventType) {
                case "LedgerPosted" -> {
                    LedgerPostedEvent e = mapper.readValue(payload, LedgerPostedEvent.class);
                    payments.recordLedgerPosted(e.merchantId(), e.paymentId(), e.ledgerTransactionId());
                }
                case "LedgerPostingFailed" -> {
                    LedgerPostingFailedEvent e = mapper.readValue(payload, LedgerPostingFailedEvent.class);
                    payments.compensateFailedLedgerPosting(e.merchantId(), e.paymentId(), e.reason());
                }
                default -> log.debug("Ignoring ledger event of type '{}'", eventType);
            }
        } catch (JsonProcessingException e) {
            // a malformed message can never succeed: let the error handler retry, then dead-letter it
            throw new IllegalArgumentException("Malformed " + eventType + " event", e);
        }
    }
}
