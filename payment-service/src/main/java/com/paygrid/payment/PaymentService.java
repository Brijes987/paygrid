package com.paygrid.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.common.PayGridException;
import com.paygrid.common.events.PaymentCapturedEvent;
import com.paygrid.common.events.Topics;
import com.paygrid.outbox.OutboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    /** replayed = true when an earlier request with the same idempotency key was returned. */
    public record Result(Payment payment, boolean replayed) {}

    private final PaymentRepository payments;
    private final PaymentEventRepository events;
    private final OutboxService outbox;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;

    public PaymentService(PaymentRepository payments, PaymentEventRepository events,
                          OutboxService outbox, ObjectMapper mapper,
                          PlatformTransactionManager txManager) {
        this.payments = payments;
        this.events = events;
        this.outbox = outbox;
        this.mapper = mapper;
        this.tx = new TransactionTemplate(txManager);
    }

    /**
     * Idempotent create. NOT @Transactional on purpose: when two identical requests race, the loser
     * hits the unique constraint (merchant_id, idempotency_key). That failure would poison an outer
     * transaction, so the insert runs in its own short transaction and the loser then re-reads the winner.
     */
    public Result create(UUID merchantId, String idempotencyKey, long amount, String currency, String description) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 100) {
            throw PayGridException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must be 1-100 characters");
        }
        String hash = fingerprint(merchantId, amount, currency, description);

        var existing = payments.findByMerchantIdAndIdempotencyKey(merchantId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), hash);
        }

        try {
            Payment created = tx.execute(status -> {
                Payment p = payments.saveAndFlush(
                        new Payment(merchantId, amount, currency, description, idempotencyKey, hash));
                events.save(new PaymentEvent(p.getId(), null, PaymentStatus.CREATED, "payment created"));
                return p;
            });
            return new Result(created, false);
        } catch (DataIntegrityViolationException raced) {
            Payment winner = payments.findByMerchantIdAndIdempotencyKey(merchantId, idempotencyKey)
                    .orElseThrow(() -> raced);
            return replay(winner, hash);
        }
    }

    private Result replay(Payment existing, String newHash) {
        if (!existing.getRequestHash().equals(newHash)) {
            throw new PayGridException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used with a different request body");
        }
        return new Result(existing, true);
    }

    /**
     * All status changes go through here: validate, apply, audit, all in one transaction.
     * When a payment is captured, the PaymentCaptured event is written to the outbox IN THE SAME TRANSACTION,
     * so "payment is CAPTURED" and "an event announcing it will be published" are one atomic fact.
     */
    @Transactional
    public Payment transition(UUID merchantId, UUID paymentId, PaymentStatus to, String reason) {
        Payment p = payments.findByIdAndMerchantId(paymentId, merchantId)
                .orElseThrow(() -> PayGridException.notFound("Payment"));
        PaymentStatus from = p.getStatus();
        p.transitionTo(to, reason);
        events.save(new PaymentEvent(p.getId(), from, to, reason));

        if (to == PaymentStatus.CAPTURED) {
            String id = p.getId().toString();
            outbox.add(Topics.PAYMENT_EVENTS, id, "Payment", id, "PaymentCaptured",
                    json(new PaymentCapturedEvent(p.getId(), p.getMerchantId(), p.getAmount(), p.getCurrency())));
        }
        return p;
    }

    /** Saga step: the ledger confirmed it booked the capture. Idempotent. */
    @Transactional
    public void recordLedgerPosted(UUID merchantId, UUID paymentId, UUID ledgerTransactionId) {
        Payment p = payments.findByIdAndMerchantId(paymentId, merchantId).orElse(null);
        if (p == null) {
            log.warn("LedgerPosted for unknown payment {}", paymentId);
            return;
        }
        String reason = "ledger posted: " + ledgerTransactionId;
        if (events.existsByPaymentIdAndReason(paymentId, reason)) {
            return;
        }
        events.save(new PaymentEvent(paymentId, p.getStatus(), p.getStatus(), reason));
    }

    /**
     * Saga compensation: the ledger could not book a capture, so we undo it by refunding the payment.
     * Idempotent: a duplicate event, or a payment that is no longer CAPTURED, changes nothing.
     */
    @Transactional
    public void compensateFailedLedgerPosting(UUID merchantId, UUID paymentId, String ledgerReason) {
        Payment p = payments.findByIdAndMerchantId(paymentId, merchantId).orElse(null);
        if (p == null) {
            log.warn("LedgerPostingFailed for unknown payment {}", paymentId);
            return;
        }
        if (p.getStatus() != PaymentStatus.CAPTURED) {
            log.info("Payment {} is {}, nothing to compensate", paymentId, p.getStatus());
            return;
        }
        String text = "compensation: ledger posting failed - " + (ledgerReason == null ? "" : ledgerReason);
        if (text.length() > 250) {
            text = text.substring(0, 250);
        }
        transition(merchantId, paymentId, PaymentStatus.REFUNDED, text);
        log.warn("Payment {} refunded by saga compensation", paymentId);
    }

    @Transactional(readOnly = true)
    public Payment get(UUID merchantId, UUID paymentId) {
        return payments.findByIdAndMerchantId(paymentId, merchantId)
                .orElseThrow(() -> PayGridException.notFound("Payment"));
    }

    @Transactional(readOnly = true)
    public List<PaymentEvent> history(UUID merchantId, UUID paymentId) {
        get(merchantId, paymentId); // enforces tenant isolation
        return events.findByPaymentIdOrderByIdAsc(paymentId);
    }

    @Transactional(readOnly = true)
    public Page<Payment> list(UUID merchantId, PaymentStatus status, int page, int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return status == null
                ? payments.findByMerchantId(merchantId, pageable)
                : payments.findByMerchantIdAndStatus(merchantId, status, pageable);
    }

    private String json(Object event) {
        try {
            return mapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize event", e);
        }
    }

    private static String fingerprint(UUID merchantId, long amount, String currency, String description) {
        String raw = merchantId + "|" + amount + "|" + currency + "|" + (description == null ? "" : description);
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
