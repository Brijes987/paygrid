package com.paygrid.webhook;

/** PENDING: waiting for its next attempt. DELIVERED: the merchant answered 2xx. FAILED: gave up; can be redelivered. */
public enum DeliveryStatus {
    PENDING, DELIVERED, FAILED
}
