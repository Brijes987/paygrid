package com.paygrid.payment;

import org.springframework.test.context.ContextConfiguration;

/** The same tests as PaymentConcurrencyTest, but against a real PostgreSQL 16 instead of in-memory H2. */
@ContextConfiguration(initializers = PostgresInitializer.class)
class PaymentConcurrencyOnPostgresIT extends PaymentConcurrencyTest {
}
