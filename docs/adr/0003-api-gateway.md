# ADR 0003: API gateway as the single trusted entry point

## Context
payment-service trusts the `X-Merchant-Id` header. That is only safe if nobody outside the platform can set it.
Merchants authenticate with API keys that only merchant-service can verify.

## Decision
A reactive Spring Cloud Gateway (`gateway-service`, port 8080) is the only thing exposed to merchants.

- **Authentication**: the gateway resolves `Authorization: Bearer <key>` (or `X-Api-Key`) by calling
  merchant-service. Results are cached for 30 s, keyed by SHA-256 of the key.
- **Trusted identity**: the gateway deletes any caller-supplied `X-Merchant-Id` and sets its own. Downstream
  services never see an identity the gateway did not verify.
- **Allow-list routing**: only registration, a merchant's own record and `/payments` have routes. The internal
  authenticate endpoint and the ledger API have none, so they return 404 from outside.
- **Rate limiting**: token bucket, per merchant (limit comes from the merchant record, default 50/s), per client IP
  for registration. `memory` store for one instance, `redis` store (atomic Lua script) when several gateways run.
- **Circuit breakers**: Resilience4j per downstream service. When a service is down or the circuit is open the
  caller gets a fast `503 UPSTREAM_UNAVAILABLE` and can retry with the same `Idempotency-Key`.

## Consequences
- Suspending a merchant takes up to 30 s to reach a gateway that cached its key (the TTL is configurable).
- The Redis limiter fails open. If Redis is down requests are allowed rather than rejected, because a limiter
  outage should not become a payments outage. The cost is a window with no rate limiting.
- Client IP uses the socket address, not `X-Forwarded-For`, which a caller could forge. Behind a load balancer
  this needs the proxy's address handling configured (a later deployment step).
- payment-service and ledger-service must be reachable only from the gateway. On a laptop that is by convention;
  in the Docker/Kubernetes step it becomes a network policy.
- A timeout through the gateway does not mean the operation failed. The payment may have been created, which is
  exactly why every create call carries an idempotency key.
