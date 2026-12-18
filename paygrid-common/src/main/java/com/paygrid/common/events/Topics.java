package com.paygrid.common.events;

/** Kafka topic names shared by the services. Events are keyed by payment id, so one payment's events stay in order. */
public final class Topics {
    public static final String PAYMENT_EVENTS = "payment.events";
    public static final String LEDGER_EVENTS = "ledger.events";

    private Topics() {}
}
