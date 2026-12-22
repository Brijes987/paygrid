# ADR 0007: Outbox leader lease, tracing and business metrics

## Context
After Step 8 payment and ledger had to run as one replica, because every replica's outbox relay would publish every
pending event. There was also no way to follow one payment across services, and no dashboard.

## Decision 1: a leader lease for the outbox relay (not SKIP LOCKED)
A table `outbox_relay_lease` holds one row. A relay takes or renews it with one atomic statement:
`UPDATE outbox_relay_lease SET owner=?, expires_at=? WHERE id=1 AND (owner=? OR expires_at<?)`.
If one row was updated it is the leader and publishes. Others do nothing until the lease expires (default 15 s).
A clean shutdown releases the lease so a new leader starts at once. The leader renews before each event after the first,
so a slow leader stops publishing once it has lost the lease.

Why not `SELECT ... FOR UPDATE SKIP LOCKED`: it lets several relays publish in parallel, but then events of the same
payment can be published out of order (the capture event could overtake the authorize event). One publisher at a time keeps
the order. The cost is that publishing throughput is one relay's, which is far above what the DB can write anyway.
Delivery is still at-least-once: after a failover an event may be sent twice. Consumers are idempotent (ADR 0002).
Limit: the lease uses the database clock of the writer's JVM (`expires_at` is set from the app clock), so keep node clocks
within a few seconds, or raise `paygrid.outbox.lease-ttl`.

## Decision 2: distributed tracing with OpenTelemetry
Micrometer Tracing with the OTel bridge sends spans over OTLP/HTTP to Jaeger (or any collector). It is off by default
(`TRACING_ENABLED=false`). HTTP calls get spans for free. The hard part is Kafka: the event is written in one transaction
and published later by another thread, so the current span is gone. The outbox therefore stores the W3C `traceparent` in the
row when the event is written, and the relay sends it as a Kafka header. Consumers have listener observation on, so they
continue the same trace. Producer observation is left off on purpose, otherwise it would overwrite the stored header.

## Decision 3: business metrics and a dashboard
Counters for payment state transitions, fraud decisions, ledger postings, captured amount and webhook attempts, plus gauges
for outbox backlog and "this instance is leader". Counters for DB changes are incremented after commit, so a rollback is
not counted. `http.server.requests` publishes histogram buckets so Grafana can show p95. The dashboard `PayGrid Overview`
is provisioned from `infra/observability/grafana/`.

## Kubernetes
Payment and ledger now run 2 replicas. `k8s/overlays/external-infra` removes the demo Postgres and Kafka and points the
services at managed ones (edit `config-patch.yaml`). Service JDBC URLs now read `DB_HOST` from the config map.

## Still not done
No UI yet. Gateway rate limit is still per instance unless Redis is configured. Settlement is still a single instance.
