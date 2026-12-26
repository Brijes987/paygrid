package com.paygrid.ledger;

import org.springframework.test.context.ContextConfiguration;

/** The same tests as PaymentEventHandlerTest, but against a real PostgreSQL 16 instead of in-memory H2. */
@ContextConfiguration(initializers = PostgresInitializer.class)
class PaymentEventHandlerOnPostgresIT extends PaymentEventHandlerTest {
}
