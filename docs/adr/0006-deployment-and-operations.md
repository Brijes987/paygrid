# ADR 0006: Packaging, deployment and operations

## Context
Up to Step 7 everything ran with `mvn spring-boot:run`. A real service needs a repeatable image, a way to run the whole
platform with one command, automated checks on every change, a way to measure it under load, and metrics.

## Decision
- **One Dockerfile for all services** (build argument `MODULE`). A multi-stage build compiles only the needed module,
  then copies the jar onto a JRE image that runs as a non-root user, with a small heap and `-Duser.timezone=UTC`.
- **`infra/docker-compose.full.yml`** runs Postgres, Kafka and the services. Profiles keep memory in check:
  `core` (merchant, payment, ledger, gateway), `full` (adds webhook, settlement), `observability` (Prometheus).
  Only the gateway is published to the network; settlement is bound to localhost only.
  Kafka has two listeners: `kafka:19092` for containers and `localhost:9092` for the host.
- **Kubernetes manifests** in `k8s/` (kustomize): Deployments with startup, readiness and liveness probes on
  `/actuator/health`, resource requests and limits, a rolling update that never drops below the desired count,
  Postgres and Kafka as single-node StatefulSets for demos, and an autoscaler for the gateway.
- **GitHub Actions** runs the whole test suite on every push and pull request, validates the compose and Kubernetes files,
  and builds every image (nothing is pushed).
- **Metrics:** every service exposes `/actuator/prometheus` (Micrometer) tagged with `application`.
- **Connection pools** probe connections every 30 s (`keepalive-time`) and retire them after 10 minutes. We saw the
  first database call after a long idle period hang on Docker Desktop, and this keeps connections fresh.
- **`tools/LoadTest.java`** (JDK only) drives the public API, fires every create twice at once with the same
  idempotency key, and checks the ledger balances at the end, so it verifies correctness as well as speed.

## Known limits (honest list)
- **Payment and ledger services run as a single replica.** The outbox relay does not lock rows, so two instances would
  both publish the same event. Consumers are idempotent, so money stays correct, but it is wasteful. The fix is
  `SELECT ... FOR UPDATE SKIP LOCKED` in the relay, then these can scale out.
- **Gateway rate limiting is per instance** with the default in-memory store, so N replicas allow about N times the limit.
  Use the Redis store (already implemented) when running several replicas.
- **Settlement is a single instance** and uses an `emptyDir` for its files in the manifests. A real deployment needs a
  persistent volume or object storage.
- Secrets in `k8s/01-config.yaml` are dev values. Real clusters use a secret manager.
- Postgres and Kafka in the manifests are single-node demo setups, not production databases.
- Not done: tracing across services, log aggregation, dashboards, alert rules.
