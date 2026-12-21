# ADR 0005: Settlement and reconciliation

## Context
Captured money sits in each merchant's `MERCHANT:{id}:PAYABLE:{cur}` ledger account. Merchants have to be paid out, and
what we think we paid has to be checked against what the bank says it moved.

## Decision
`settlement-service` (port 8085, own database `settlement_db`) runs two Spring Batch jobs.

**payoutJob** (3 steps)
1. `createPayouts`: asks ledger-service for payable accounts above `min-payout`, creates one `PENDING` payout per
   merchant, currency and settlement date. A unique constraint on `(merchant_id, currency, settlement_date)` plus a
   processor check make re-runs harmless.
2. `bookPayouts`: posts each payout to the ledger (debit merchant payable, credit `PLATFORM:BANK`) using the idempotent
   reference `payout:{payoutId}`. Temporary ledger failures are retried 3 times with a fixed back-off, then skipped and left
   `PENDING` for the next run. A permanent rejection (4xx, e.g. insufficient funds) marks the payout `FAILED`.
3. `writePayoutFile`: writes `BOOKED` payouts to an atomic CSV (temp file then rename) and marks them `SENT`.

**reconciliationJob** (2 steps): loads a bank statement CSV (bad lines are skipped and counted), then compares it with
`SENT` payouts. Each item is classified `MATCHED`, `AMOUNT_MISMATCH`, `MISSING_IN_BANK`, `UNKNOWN_IN_BANK` or
`DUPLICATE_IN_BANK`.

## Consequences
- Restart-safe: a crashed run can be launched again; the ledger reference and the unique constraint prevent double payouts.
- `PLATFORM:BANK` is allowed to go negative: the transfer from the payment gateway into our bank is not modelled here.
- Settlement is ops-only and is deliberately not routed through the public gateway.
- Spring Batch keeps its own metadata tables in `settlement_db`; Flyway baselines at version 0 so both can coexist.
