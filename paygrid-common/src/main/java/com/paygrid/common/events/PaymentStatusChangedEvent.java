package com.paygrid.common.events;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/**
 * Published by payment-service every time a payment changes status (authorized, captured, failed, refunded).
 *
 * eventId is derived from (paymentId, status). A payment can enter each status at most once, so the id is stable:
 * a consumer that receives the same event twice (Kafka delivers at least once) can recognise the duplicate.
 *
 * @param type   webhook-style name, e.g. "payment.captured"
 * @param status the new PaymentStatus name
 * @param reason why, for failures and refunds; may be null
 */
public record PaymentStatusChangedEvent(UUID eventId, UUID paymentId, UUID merchantId, String type, String status,
                                        long amount, String currency, String reason, Instant occurredAt) {

    public static PaymentStatusChangedEvent of(UUID paymentId, UUID merchantId, String status, long amount,
                                               String currency, String reason, Instant occurredAt) {
        return new PaymentStatusChangedEvent(idFor(paymentId, status), paymentId, merchantId,
                "payment." + status.toLowerCase(), status, amount, currency, reason, occurredAt);
    }

    public static UUID idFor(UUID paymentId, String status) {
        return UUID.nameUUIDFromBytes((paymentId + ":" + status).getBytes(StandardCharsets.UTF_8));
    }
}
