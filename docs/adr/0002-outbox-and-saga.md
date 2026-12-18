# ADR 0002: Transactional Outbox and a choreographed Saga for payment capture

## Status
Accepted

## Context
Capturing a payment touches two services with two databases: payment-service (status becomes CAPTURED)
and ledger-service (the money is booked). There is no shared transaction between them.

The naive approach is "update the DB, then publish to Kafka". If the app crashes between the two steps,
the payment is CAPTURED but the ledger never hears about it. The reverse order is just as bad: an event
goes out for a change that then rolls back.

## Decision
1. **Transactional Outbox.** The event is inserted into an `outbox_events` table in the SAME database
   transaction as the business change. `OutboxService.add` uses `Propagation.MANDATORY`, so it refuses to run
   outside a transaction. A background relay (`OutboxRelay`) polls the table and publishes to Kafka, then marks the
   row published.
2. **At-least-once delivery, idempotent consumers.** The relay can crash after Kafka accepted an event but
   before marking it published, so an event may be sent twice. Every consumer is therefore idempotent:
   the ledger posts by unique reference, the payment side checks the current state before acting.
3. **Choreographed saga.** No central coordinator; each service reacts to events:

   ```
   payment-service                         ledger-service
   ---------------                         --------------
   capture -> status CAPTURED
            + outbox(PaymentCaptured) ---> books ledger entries
                                           + outbox(LedgerPosted)        (same transaction)
   records "ledger posted"  <------------- happy path ends here

                                           ...or the ledger rejects the capture:
   refund (compensation)    <------------- outbox(LedgerPostingFailed)
   CAPTURED -> REFUNDED
   ```
4. **Compensation instead of rollback.** The capture already committed in payment-service, so it cannot be
   rolled back. The compensating action is a refund, which is a legal transition in the payment state machine.
5. **Poison messages.** A message that keeps failing is retried 3 times (1 s apart), then moved to
   `<topic>.DLT` (dead-letter topic) so it cannot block its partition.
6. **Ordering.** Events are keyed by payment id, so all events of one payment land on one partition, in order.

## Why not two-phase commit (2PC / XA)?
It needs both databases and the broker to support distributed transactions, holds locks across services
(poor availability), and couples the services' uptime. The outbox gives the same practical guarantee
(the business change and its event are never out of sync) with local transactions only.

## Alternatives considered
- **Change Data Capture (Debezium) instead of polling:** lower latency and no polling load, but one more
  moving part to run. Polling is enough here and easy to reason about; CDC is the natural next step at scale.
- **Orchestrated saga** (a central coordinator): easier to see the whole flow, but a new service that every
  step depends on. Choreography is fine for two participants; we would orchestrate with more steps.

## Consequences
- Eventual consistency: for a moment after capture, the payment is CAPTURED but not yet in the ledger.
- The relay may emit duplicates, and with several instances of a service running, two relays could pick up the
  same row. Acceptable because consumers are idempotent; production hardening is `SELECT ... FOR UPDATE SKIP LOCKED`.
- Published rows should eventually be purged (a retention job, not built yet).
