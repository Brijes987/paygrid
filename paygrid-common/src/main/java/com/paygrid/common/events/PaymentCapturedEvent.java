package com.paygrid.common.events;

import java.util.UUID;

/** Published by payment-service when a payment is captured. Amount is in minor units. */
public record PaymentCapturedEvent(UUID paymentId, UUID merchantId, long amount, String currency) {}
