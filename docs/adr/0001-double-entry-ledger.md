# ADR 0001: Double-entry, append-only ledger with cached balances

## Status
Accepted

## Context
PayGrid moves other people's money. A single wrong balance is a real bug, and we must be able to
explain every rupee after the fact.

## Decision
- Every movement is a **transaction** made of **entries**; total debits must equal total credits
  per currency, or the transaction is rejected (422 UNBALANCED_TRANSACTION).
- Entries are **append-only** (`@Immutable` in the ORM; corrections are new, reversing transactions).
- Each account keeps a **cached balance** for fast reads. The entries are the source of truth, and
  `GET /accounts/{id}/verify` rebuilds the balance from them to prove the cache is right.
- Amounts are `long` **minor units** (paise/cents). No floating point anywhere.
- Posting is **idempotent** through a unique `reference` (e.g. `payment-capture:{paymentId}`).

## Concurrency
- Touched accounts are locked with `SELECT ... FOR UPDATE` **in a fixed order (by id)**, so transfers
  in opposite directions cannot deadlock.
- The overdraft rule is checked on the **locked, final** balance, so concurrent withdrawals cannot overdraw.
- An `@Version` column is a safety net; contention failures are retried up to 5 times.
- The reference is claimed (unique insert) **before** any account is locked, so duplicates fail fast
  and never touch balances.

## Alternatives considered
- Optimistic locking only: simpler, but hot accounts (a platform fee account touched by every payment)
  would suffer constant retries. To be benchmarked against pessimistic locking in the load-test step.
- Mutable balance column with no entries: cannot be audited or rebuilt.

## Consequences
- Hot accounts serialize writers. Mitigation later: split a hot account into N sub-accounts.
- In production, also REVOKE UPDATE/DELETE on `ledger_entries` from the application database role.
