# ADR 0004: Fraud rules inside payment-service, webhooks in their own service

## Fraud rules

**Where.** The rule engine runs inside payment-service, in the same transaction as the authorize step. A separate
fraud service would add a network call to every authorization and a new way for authorization to fail. It would also
make "the verdict" and "the status change" two separate facts that can disagree. The code is isolated in
`com.paygrid.payment.risk` so it can be split out later; the rules only see a `RiskContext`, never the database.

**How.** Each rule is a small class that returns a hit with a score. The engine adds the scores:

| Rule | Fires when | Score |
|---|---|---|
| HIGH_AMOUNT | one payment is 5,000,000 minor units or more | 40 |
| VELOCITY | a merchant created 30 payments in the last minute | 60 |
| AMOUNT_SPIKE | the amount is over 10x the merchant's recent average (needs 5 earlier payments) | 35 |

Total below 40: ALLOW. 40 to 69: REVIEW (the payment proceeds, flagged). 70 or more: DECLINE. A decline turns the
requested AUTHORIZED into FAILED with a readable reason, so the payment can never be captured and the ledger never
hears about it. Every verdict is stored in `risk_assessments`, with the rules that fired, and is readable at
`GET /api/v1/payments/{id}/risk`. Thresholds are configuration (`paygrid.risk.*`).

**Limits, honestly.** These are merchant-level signals. PayGrid holds no card or customer data, so it cannot do
per-card velocity, geolocation or device checks. Rule scores are hand-set, not learned. The point of the design is
that adding a signal means adding one class.

## Webhooks

**Event source.** Every status change writes a `PaymentStatusChanged` row to the outbox in the same transaction as the
change (ADR 0002), onto the `payment.status` topic. The event id is derived from (payment, status). A payment enters
each status at most once, so the id is stable across redeliveries and the consumer can recognise duplicates.

**A database table as the delivery queue.** webhook-service turns each event into one `webhook_deliveries` row per
active merchant endpoint, unique on (endpoint, event). Kafka's own retry is the wrong tool here: retries are spaced
hours apart (10 s, 30 s, 2 m, 10 m, 1 h, 6 h), a merchant must be able to see each delivery's state, and a merchant
must be able to ask for a redelivery. A row with `status`, `attempts` and `next_attempt_at` gives all three.

**Several dispatchers.** A dispatcher claims a delivery with `UPDATE ... SET locked_until = lease WHERE ... AND
(locked_until IS NULL OR locked_until < now)`. Exactly one instance gets "1 row updated" and the others skip it. The
lease expires on its own, so a dispatcher that crashes mid-call does not lose the delivery. The HTTP call happens
outside any database transaction.

**Signatures.** Each endpoint has a secret (`whsec_...`, shown once). Every call carries
`X-PayGrid-Signature: t=<unix seconds>,v1=<HMAC-SHA256 of "t.body">`. The timestamp is inside the signed text and
receivers reject anything older than five minutes, so a captured request cannot be replayed later.

**SSRF.** A merchant chooses the URL we call. In the default (production) mode only https URLs are accepted, and
any URL whose host resolves to a loopback, private, link-local, multicast or carrier-grade-NAT address is refused,
both when the endpoint is registered and again before each call. Redirects are never followed. Not covered: a
hostile DNS server that answers differently between the check and the connection. A real deployment would pin the
resolved address or send webhooks through an egress proxy.

## Consequences
- Delivery is at least once. Merchants must treat the event `id` as an idempotency key.
- Order is not guaranteed. If the `authorized` call fails and is retried, `captured` can arrive first. Each payload
  has `createdAt` for the receiver to sort by.
- Endpoint secrets are stored readable, because computing an HMAC needs the key. Production would encrypt the column
  with a key from a KMS.
- Response bodies from merchants are not stored. Only the status code and an error summary are kept.
