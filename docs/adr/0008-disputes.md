# ADR 0008: Disputes (chargebacks)

## Context
A cardholder's bank can ask for money back on a payment that was already captured. The merchant may have been paid
out already. The books must stay balanced at every step, and money under dispute must not leave the platform while the
decision is open.

## Decision
Disputes live in `ledger-service` (table `disputes`, migration V4), next to the accounts they move money between.

**Open** (`POST /api/v1/ledger/disputes`) books one transaction, `dispute-hold:{id}`:
- debit `MERCHANT:{id}:PAYABLE` for what the merchant still has available, up to the disputed amount
- debit `MERCHANT:{id}:RECEIVABLE` (an asset: the merchant owes us) for the rest, when the merchant was already paid out
- credit `PLATFORM:DISPUTE_HOLD` (a liability: money we hold for whoever wins)

**Won:** debit the hold, credit the payable and receivable back by exactly the amounts taken.
**Lost:** debit the hold, credit `PLATFORM:GATEWAY_CLEARING`. The money goes to the cardholder's bank.

Rules:
- The payment must have a capture in the ledger and belong to the merchant. The disputed amount cannot exceed the captured
  amount minus what earlier disputes on the payment already lost.
- One open dispute per payment, enforced by a unique `open_key` that is set while open and cleared when closed (works on
  PostgreSQL and H2, and holds under concurrent requests).
- The dispute row and its ledger entries change in the same database transaction, using the ledger's posting hook.
- Each posting has a reference, so a retry never books twice. Repeating a decision is harmless; the opposite decision is
  refused with `DISPUTE_CLOSED`.
- The merchant payable account still may not go negative, so the shortfall goes to a receivable instead of overdrawing it.
  The settlement run only reads payable, so held money is never paid out.

Two doors: the platform API under `/api/v1/ledger/disputes` has no gateway route. Merchants use `/api/v1/disputes`, routed
by the gateway, which sets `X-Merchant-Id` from the API key. A dispute of another merchant answers 404, and the merchant
view contains neither the merchant id nor ledger transaction ids.

## Consequences
- The hold is computed from the payable balance read just before posting. A payout that lands in between can make the hold
  fail with `INSUFFICIENT_FUNDS`; the caller retries.
- Not modelled: a chargeback fee, collecting a receivable from future sales, a response deadline that loses the dispute
  automatically, events or webhooks for dispute changes, and a link to the payment's own status.
