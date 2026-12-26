package com.paygrid.ledger;

import org.springframework.test.context.ContextConfiguration;

/** The same tests as LedgerApiTest, but against a real PostgreSQL 16 instead of in-memory H2. */
@ContextConfiguration(initializers = PostgresInitializer.class)
class LedgerApiOnPostgresIT extends LedgerApiTest {
}
