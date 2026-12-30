# PayGrid - Payment Orchestration & Ledger Platform

[![CI](https://github.com/Brijes987/paygrid/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Brijes987/paygrid/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

A multi-service payments backend built with Java 21 and Spring Boot 3: idempotent payment API with a state
machine, a double-entry ledger, and an event-driven saga (Kafka + Transactional Outbox) that keeps them consistent.

## What this demonstrates
- **Correctness across services:** the Transactional Outbox plus a choreographed saga keeps payments and the ledger consistent without a distributed transaction. Delivery is at-least-once and every consumer is idempotent. A rejected capture is compensated by a refund.
- **Money rules:** a double-entry ledger (every transaction balances), ordered locking against deadlocks, idempotency keys and optimistic locking on the payment API.
- **Edge and safety:** an API gateway with key authentication, per-merchant rate limits, circuit breakers and CORS. Merchants cannot choose their own identity. Webhooks are HMAC-signed and URLs are checked against SSRF.
- **Back-office jobs:** Spring Batch payouts (one per merchant, currency and day) and bank reconciliation.
- **Running it for real:** Docker and Kubernetes, CI on every push, a leader lease so payment and ledger run as several replicas, distributed tracing (OpenTelemetry, Jaeger), business metrics and a Grafana dashboard.
- **A merchant dashboard** in React (payments, payouts, webhooks), checked in a real browser against a stub backend.
- **Tests:** over 150 Java unit and API tests, integration tests on real PostgreSQL, Kafka and Redis (Testcontainers), 11 UI unit tests, a failure test that stops the ledger mid-flight, and a load test that checks ledger balances.

Not claimed: it has never handled real money or traffic, the bank is simulated, and the limits are listed in `docs/adr/0006` and `0007`.

## Architecture

```mermaid
flowchart LR
    client["Merchant dashboard (React)<br/>or API client"] -->|"API key"| gw["API gateway :8080<br/>key auth, rate limit,<br/>circuit breakers, security headers"]
    gw <-->|"token buckets"| redis[("Redis")]
    merchant["merchant-service<br/>keys, merchants"]
    payment["payment-service<br/>state machine, fraud rules"]
    webhook["webhook-service<br/>signed, retried callbacks"]
    ledger["ledger-service<br/>double-entry"]
    settlement["settlement-service<br/>payouts, reconciliation"]
    gw --> merchant
    gw --> payment
    gw --> webhook
    payment -->|"outbox: payment.events"| kafka{{"Kafka"}}
    kafka -->|"capture"| ledger
    ledger -->|"outbox: ledger.events"| kafka
    kafka -->|"posted / failed"| payment
    kafka -->|"status events"| webhook
    settlement -->|"balances, payouts"| ledger
    webhook -->|"HMAC-signed"| ext["Merchant servers"]
```

Only the gateway (and the dashboard) are public. Every service has its own PostgreSQL database and refuses calls that do not carry the gateway's internal token. A service writes its events to its own database first (the outbox) and a relay publishes them to Kafka, so a crash never loses or invents an event. Tracing (Jaeger), metrics (Prometheus, Grafana) and the React dashboard (`ui/`) sit around this core.

**What happens when a payment is captured**

```mermaid
sequenceDiagram
    autonumber
    participant M as Merchant
    participant G as Gateway
    participant P as payment-service
    participant K as Kafka
    participant L as ledger-service
    participant W as webhook-service
    M->>G: POST /payments/{id}/capture (API key)
    G->>P: forward with trusted merchant id + internal token
    P->>P: status = CAPTURED and outbox row, one DB transaction
    P-->>M: 200 CAPTURED
    P->>K: relay publishes PaymentCaptured
    K->>L: PaymentCaptured (at-least-once)
    alt ledger accepts
        L->>L: book debit and credit once, reference is unique
        L->>K: LedgerPosted (via ledger outbox)
        K->>P: LedgerPosted, history note added
    else ledger rejects, e.g. over the limit
        L->>K: LedgerPostingFailed
        K->>P: LedgerPostingFailed
        P->>P: compensate, status = REFUNDED
    end
    K->>W: status events
    W->>M: signed webhook, retried with backoff
```

Images of both diagrams are in `docs/images/` (`architecture.png`, `payment-flow.png`) for slides and CVs; the Mermaid sources are `docs/architecture.mmd` and `docs/payment-flow.mmd`.

## Screenshots

These were taken automatically from a real run of the full stack on GitHub Actions (workflow "Screenshots"), not mocked up.

**Merchant dashboard.** 24 demo payments in every state, with a live count per status.

![Merchant dashboard](docs/images/dashboard.png)

**One payment, end to end.** The timeline, the ledger booking and the risk check for a captured payment.

![Payment detail](docs/images/payment-detail.png)

**Payouts.** What a merchant sees of its money: what is owed now, what is on its way to the bank and what has been paid, with the payout history. Taken right after the daily payout ran, so the balance has moved into a payout that was sent to the bank. "Owed to you now" is zero, and "Paid to your bank" stays zero until the bank confirms.

![Payouts](docs/images/payouts.png)

**Disputes.** A customer's bank asking for money back. The merchant sees what is on hold, what each dispute is about and what happened to the money. It can answer a dispute that needs a response. Three disputes are shown here: one the merchant won (the money returned to its balance), one with evidence sent and one waiting for a response.

![Disputes](docs/images/disputes.png)

**One request across four services.** A single trace from the gateway through payment-service, then webhook-service and ledger-service over Kafka, and back. The trace id travels in the outbox row and a Kafka header.

![Jaeger trace](docs/images/jaeger.png)

**Metrics.** The provisioned Grafana dashboard from the same run: request rate and p95 latency per service, payment state transitions, fraud decisions, ledger postings, outbox backlog and which replica holds the outbox lease, JVM and connection pool, and captured amount. The 5xx panel is empty because nothing failed, and the webhook panel is empty because the demo merchant has no receiver (webhook URLs to private addresses are blocked by design).

![Grafana dashboard](docs/images/grafana.png)

A 5-minute demo script is in [`docs/DEMO.md`](docs/DEMO.md).

## Modules
| Module | Port | What it does |
|---|---|---|
| `paygrid-common`   | - | shared error model, event contracts |
| `paygrid-outbox`   | - | Transactional Outbox library (outbox table, relay, Kafka publisher) |
| `merchant-service` | 8081 | merchant onboarding, hashed API keys, dashboard sign-in (passwords, sessions) |
| `payment-service`  | 8082 | payments, state machine, idempotency, optimistic locking, fraud rules, emits `PaymentCaptured` and a status event per transition |
| `ledger-service`   | 8083 | double-entry ledger, ordered locking, books captures, emits `LedgerPosted`/`LedgerPostingFailed` |
| `webhook-service`  | 8084 | merchant webhook endpoints, signed callbacks, retries with backoff, redelivery |
| `settlement-service` | 8085 | Spring Batch payout job and bank reconciliation job (internal, not behind the gateway) |
| `gateway-service`  | 8080 | the only public entry point: API-key auth, trusted identity header, per-merchant rate limit, circuit breakers |
| `infra/`           | - | `docker-compose.yml` (dev: Postgres, Redis, Kafka) and `docker-compose.full.yml` (the whole platform in containers) |
| `k8s/`             | - | Kubernetes manifests (kustomize) |
| `.github/`         | - | CI: tests, config validation, image builds |
| `tools/`           | - | `WebhookReceiver.java` (fake merchant server), `LoadTest.java` (load + correctness), `ChaosTest.java` (ledger-down failure test) and `Demo.java` (sample data). All need only a JDK |

Design notes: `docs/adr/` (0001 ledger, 0002 outbox + saga, 0003 API gateway, 0004 fraud rules + webhooks, 0005 settlement + reconciliation, 0006 deployment + operations).

## Prerequisites
JDK 21+ (`java -version`), Maven 3.9+ (`mvn -version`). Docker Desktop only to run things live (tests do not need it).

## 1. Run the tests (no Docker needed)
```
cd paygrid
mvn clean test
```
Expected: about 151 tests in total (merchant 4, payment about 57, ledger 30, webhook 24, settlement 16, gateway 20), 0 failures, `BUILD SUCCESS`.
The first build downloads Spring Cloud, so it takes a few minutes.

## 2. Run everything live
Start Docker Desktop and wait for "Engine running". If Docker has little memory, give it 3-4 GB (Docker Desktop > Settings > Resources).

```
cd paygrid
docker compose -f infra\docker-compose.yml up -d
docker ps
```
(`down -v` first if you started Postgres before this version: `docker compose -f infra\docker-compose.yml down -v`.)

Build and install all modules once (repeat after code changes):
```
mvn clean install -DskipTests
```
Then start each service in its own cmd window (from the `paygrid` folder):
```
mvn -pl merchant-service spring-boot:run
mvn -pl payment-service spring-boot:run
mvn -pl ledger-service spring-boot:run
mvn -pl webhook-service spring-boot:run
mvn -pl settlement-service spring-boot:run
mvn -pl gateway-service spring-boot:run
```
`webhook-service` needs its own database. A fresh `docker compose ... up` creates it. If your Postgres container already
existed, create it once by hand:
```
docker exec infra-postgres-1 psql -U paygrid -c "CREATE DATABASE webhook_db"
docker exec infra-postgres-1 psql -U paygrid -c "CREATE DATABASE settlement_db"
```
To call a receiver on your own machine (like the demo below), start the webhook service with
`set WEBHOOK_ALLOW_PRIVATE=true` first. By default it refuses http:// and private addresses.

## 3. Try it (Windows cmd)
Register a merchant and copy its `id`:
```
curl -X POST http://localhost:8081/api/v1/merchants -H "Content-Type: application/json" -d "{\"name\":\"Acme\",\"email\":\"acme@example.com\"}"
```
Create, authorize and capture a payment (use your merchant id and the payment id from the response):
```
curl -X POST http://localhost:8082/api/v1/payments -H "X-Merchant-Id: MERCHANT_ID" -H "Idempotency-Key: order-1001" -H "Content-Type: application/json" -d "{\"amount\":49900,\"currency\":\"INR\",\"description\":\"Order 1001\"}"
curl -X POST http://localhost:8082/api/v1/payments/PAYMENT_ID/authorize -H "X-Merchant-Id: MERCHANT_ID"
curl -X POST http://localhost:8082/api/v1/payments/PAYMENT_ID/capture -H "X-Merchant-Id: MERCHANT_ID"
```
Amounts are minor units: 49900 = Rs 499.00.

### The saga, happy path
Wait about a second, then look at both sides. You did not call the ledger: Kafka carried the event.
```
curl "http://localhost:8083/api/v1/ledger/accounts?code=MERCHANT:MERCHANT_ID:PAYABLE:INR"
curl http://localhost:8082/api/v1/payments/PAYMENT_ID/events -H "X-Merchant-Id: MERCHANT_ID"
```
The merchant's payable balance is 48902 (49900 minus the 2% fee), and the payment's audit trail ends with `ledger posted: ...`.

### The saga, compensation
The ledger refuses captures above 10,000,000 minor units (Rs 100,000). Capture a bigger payment:
```
curl -X POST http://localhost:8082/api/v1/payments -H "X-Merchant-Id: MERCHANT_ID" -H "Idempotency-Key: big-1" -H "Content-Type: application/json" -d "{\"amount\":20000000,\"currency\":\"INR\"}"
```
Authorize and capture it as above. A few seconds later `GET /payments/PAYMENT_ID` shows status `REFUNDED`, and its
events end with `compensation: ledger posting failed - CAPTURE_LIMIT_EXCEEDED`.

### Other things to try
- Send the same `Idempotency-Key` twice: 200 + `Idempotent-Replayed: true`, same payment.
- Stop the Kafka container (`docker stop` its id), capture a payment, start Kafka again: the event is delivered late, nothing lost.
- `curl http://localhost:8083/api/v1/ledger/trial-balance`: debits equal credits.

## 4. Use it the way a merchant would: through the gateway (port 8080)
The gateway authenticates your API key, so you no longer send `X-Merchant-Id` yourself.
```
curl -X POST http://localhost:8080/api/v1/merchants -H "Content-Type: application/json" -d "{\"name\":\"Acme\",\"email\":\"acme@example.com\"}"
```
Copy `apiKey` from the response (it is shown once), then:
```
curl -X POST http://localhost:8080/api/v1/payments -H "Authorization: Bearer API_KEY" -H "Idempotency-Key: gw-1" -H "Content-Type: application/json" -d "{\"amount\":49900,\"currency\":\"INR\"}"
curl http://localhost:8080/api/v1/payments -H "Authorization: Bearer API_KEY"
```
Merchants can also see their own payouts and what they are owed (needs settlement-service running, `--profile full` in Docker):
```
curl http://localhost:8080/api/v1/payouts/summary -H "Authorization: Bearer API_KEY"
curl http://localhost:8080/api/v1/payouts -H "Authorization: Bearer API_KEY"
```
The dashboard has a Payouts page for the same data. This is separate from the finance-team settlement API in section 6, which has no gateway route.

Things to try:
- No key, or a wrong key: `401`. Sending your own `X-Merchant-Id`: ignored, the gateway overwrites it.
- `curl -X POST http://localhost:8080/api/v1/merchants/internal/authenticate` and `curl http://localhost:8080/api/v1/ledger/trial-balance`: `404`, they are not exposed.
- Hammer it: a merchant's limit is 50 requests/s, after that `429` with a `Retry-After` header.
- Stop payment-service and call `/api/v1/payments`: a fast `503 UPSTREAM_UNAVAILABLE` instead of a hang.
- Rate limit shared across gateways: `docker compose -f infra\docker-compose.yml up -d redis`, then in a new window
  `set RATE_LIMIT_STORE=redis` and `mvn -pl gateway-service spring-boot:run`.

## 5. Fraud rules and webhooks (through the gateway)
Use the `API_KEY` from section 4.

**A payment the fraud rules decline.** Make a few small payments so the merchant has a history, then ask for a huge one:
```
for /L %i in (1,1,6) do curl -s -X POST http://localhost:8080/api/v1/payments -H "Authorization: Bearer API_KEY" -H "Idempotency-Key: small-%i" -H "Content-Type: application/json" -d "{\"amount\":1000,\"currency\":\"INR\"}"
curl -X POST http://localhost:8080/api/v1/payments -H "Authorization: Bearer API_KEY" -H "Idempotency-Key: huge-1" -H "Content-Type: application/json" -d "{\"amount\":6000000,\"currency\":\"INR\"}"
curl -X POST http://localhost:8080/api/v1/payments/PAYMENT_ID/authorize -H "Authorization: Bearer API_KEY"
curl http://localhost:8080/api/v1/payments/PAYMENT_ID/risk -H "Authorization: Bearer API_KEY"
```
The authorize answer has `"status":"FAILED"` and `fraud declined: score 75 [HIGH_AMOUNT, AMOUNT_SPIKE]`; `/risk` lists
each rule that fired. Capturing it afterwards is refused. (6,000,000 is under the ledger's own 10,000,000 limit, so it is the
fraud rules that stop it, not the ledger.)

**Webhooks.** Register where PayGrid should call you. The `secret` appears only in this answer, so copy it:
```
curl -X POST http://localhost:8080/api/v1/webhooks/endpoints -H "Authorization: Bearer API_KEY" -H "Content-Type: application/json" -d "{\"url\":\"http://localhost:9000/hook\"}"
```
In a new cmd window, start the fake merchant server. The `2` makes it answer 500 to the first two calls, so you can watch retries:
```
cd C:\Users\HP\Desktop\paygrid\paygrid
java tools\WebhookReceiver.java 9000 WHSEC_SECRET 2
```
Now create, authorize and capture a payment as in section 4. The receiver prints each call, whether the signature is
`VALID`, and the retries (about 10 s, then 30 s after a failure). See every delivery and its state:
```
curl http://localhost:8080/api/v1/webhooks/deliveries -H "Authorization: Bearer API_KEY"
```
If a delivery runs out of attempts it shows `FAILED`; `POST /api/v1/webhooks/deliveries/DELIVERY_ID/redeliver` queues it again.
Capture a 20,000,000 payment to see the saga in webhooks: a `payment.captured` call, then `payment.refunded` a moment later.

## 6. Settlement and reconciliation (internal, port 8085)
Pay out what merchants are owed (run after some payments are captured):
```
curl -X POST http://localhost:8085/api/v1/settlement/runs
curl http://localhost:8085/api/v1/settlement/payouts
```
The payout file lands in `settlement-service\data\payouts`. To reconcile, generate a fake bank statement
(demo only, on by default, switch off with `set SETTLEMENT_DEV=false`) and compare:
```
curl -X POST "http://localhost:8085/api/v1/settlement/dev/bank-statement?date=YYYY-MM-DD&currency=USD"
curl -X POST http://localhost:8085/api/v1/settlement/reconciliations -H "Content-Type: application/json" -d "{\"statementFile\":\"FILE_NAME_FROM_PREVIOUS_RESPONSE\"}"
curl http://localhost:8085/api/v1/settlement/reconciliations/RUN_ID
```
Running the payout again the same day creates nothing new (idempotent).

## 6b. Disputes (chargebacks)
A dispute is a cardholder's bank asking for money back on a captured payment. The ledger holds the money the moment the
dispute is opened, so it cannot be paid out while the decision is open. If the merchant wins, the money goes back to its
balance. If it loses, the money goes to the cardholder. The platform opens and decides disputes on the ledger API
(port 8083, internal, not routed by the gateway). The merchant sees and answers its own disputes through the gateway.

Open a dispute (use a real `paymentId` and `merchantId` from a captured payment; in Docker add `-H "X-Internal-Token: dev-internal-token"`):
```
curl -X POST http://localhost:8083/api/v1/ledger/disputes -H "Content-Type: application/json" -d "{\"paymentId\":\"PAYMENT_ID\",\"merchantId\":\"MERCHANT_ID\",\"amount\":30000,\"currency\":\"INR\",\"reason\":\"FRAUDULENT\"}"
```
The merchant side, through the gateway:
```
curl http://localhost:8080/api/v1/disputes -H "Authorization: Bearer YOUR_API_KEY"
curl -X POST http://localhost:8080/api/v1/disputes/DISPUTE_ID/evidence -H "Authorization: Bearer YOUR_API_KEY" -H "Content-Type: application/json" -d "{\"text\":\"Delivered on 3 Dec, signed for by the customer.\"}"
```
The decision from the card network (`WON` or `LOST`; repeating the same decision changes nothing, the opposite one is refused):
```
curl -X POST http://localhost:8083/api/v1/ledger/disputes/DISPUTE_ID/resolve -H "Content-Type: application/json" -d "{\"outcome\":\"LOST\"}"
```
If the merchant was already paid out, the part it no longer has becomes a receivable (it owes that money to the platform).
Not modelled yet: a chargeback fee, collecting a receivable from future sales, and a deadline that loses the dispute
automatically. The design is in [ADR 0008](docs/adr/0008-disputes.md).

## 7. Run everything in Docker
Stop the small dev stack first (same ports): `docker compose -f infra\docker-compose.yml down`.

**Memory.** Nine containers need more than a default Docker Desktop VM. Give it at least 4 GB: create
`C:\Users\<you>\.wslconfig` containing
```
[wsl2]
memory=4GB
```
then run `wsl --shutdown` and start Docker Desktop again. Build one image at a time so the build does not run out of memory:
```
set COMPOSE_PARALLEL_LIMIT=1
docker compose -f infra\docker-compose.full.yml --profile core up -d --build
```
`core` runs merchant, payment, ledger and the gateway. Use `--profile full` to add webhook and settlement, and add
`--profile observability` for Prometheus on http://localhost:9090. The first build downloads Maven dependencies and is slow;
later builds reuse a cache. Check progress with `docker compose -f infra\docker-compose.full.yml ps` (wait for `healthy`).
Only the gateway (8080) and dashboard (5173) are public; everything else, including Postgres, Kafka, the ledger and Grafana, is reachable from your machine only (see 8d). A direct call to the ledger or settlement in Docker needs `-H "X-Internal-Token: dev-internal-token"`. Use section 4's commands against
http://localhost:8080. Stop with `docker compose -f infra\docker-compose.full.yml --profile full down` (add `-v` to wipe data).

Metrics: every service serves `/actuator/prometheus`; in Prometheus try `http_server_requests_seconds_count`.

## 8. Load test (correctness under pressure, not just speed)
With the stack running (through the gateway):
```
java tools\LoadTest.java --ledger http://localhost:8083
```
Options: `--payments 200 --merchants 4 --concurrency 16 --amount 10000 --gateway http://localhost:8080`.
It prints throughput and p50/p95/p99 latency per call, proves that two simultaneous creates with the same Idempotency-Key
give one payment, and (with `--ledger`) checks every merchant's ledger balance equals captured payments x (amount - 2% fee).
In the compose stack the ledger is published on localhost only, so the balance check works there too.

**A real result.** The "Failure test" workflow (Actions tab, Run workflow) runs this against the whole platform in Docker on a
single GitHub-hosted runner. One run with 500 payments, 8 merchants and 16 in flight at once:

| | |
|---|---|
| Payments fully captured | 500 of 500 in 13.9 s (about 36 payments/s, roughly 144 API requests/s) |
| Latency per call | p50 100 to 143 ms, p95 222 to 285 ms (one create outlier at p99 1.2 s while the services warmed up) |
| Retries | 500 repeated creates with the same Idempotency-Key, 0 returned a different payment |
| Money | all 8 merchant ledger balances exactly as expected, nothing lost or booked twice |
| Errors | none, no rate limiting |

This is a correctness check under concurrency on one small machine (the services, PostgreSQL, Kafka and the test itself all
share it), not a capacity claim. The numbers will differ on other hardware.

## 8b. Failure test and demo data
**What happens to payments when the ledger is down?** With the whole platform running in Docker
(`docker compose -f infra/docker-compose.full.yml --profile full up -d --build`):
```
java tools/ChaosTest.java
```
It stops the ledger container, captures 15 payments (the payment API keeps working, the outbox stores the events), starts
the ledger again, and checks that the backlog drains through Kafka: the merchant's ledger balance is exactly right, every
payment has exactly one ledger entry, and none was wrongly refunded. Exit code 0 means nothing was lost or booked twice.
**Without a powerful machine:** the same two tests run on GitHub's servers. Open the repository's Actions tab, choose "Failure test", click Run workflow, and read the result there (it takes about 15 to 25 minutes, the service logs are attached if it fails).
**Screenshots:** the "Screenshots" workflow (Actions tab, Run workflow) starts the platform with Grafana and Jaeger, fills it with `Demo.java`, and attaches `dashboard.png`, `payment-detail.png`, `payouts.png`, `disputes.png`, `grafana.png` and `jaeger.png` to the run.
Without Docker (services started with `mvn spring-boot:run` in their own windows): add `--manual true`; the script tells you when to stop and start the ledger window.
Options: `--payments 30`, `--compose <file>`, `--gateway <url>`, `--ledger <url>`. It always starts the ledger again at the end.

**Fill a running system with realistic data** (for the dashboard, Grafana and Jaeger, or for screenshots):
```
java tools/Demo.java
```
It creates one merchant and 24 payments in all states (about 1 minute) and prints an email and password to sign in to the dashboard, and the merchant's API key.

## 8c. Integration tests on real PostgreSQL and Kafka

The normal tests (`mvn test`) use in-memory H2 and need no Docker. A second set, named `*IT`, runs against real
PostgreSQL 16 and Kafka 3.8 started by Testcontainers (the same images as docker-compose). They need Docker running:

```
mvn verify -Pintegration -pl payment-service,ledger-service,gateway-service -am -Dtest=NoUnitTests -Dsurefire.failIfNoSpecifiedTests=false
```

What they check that H2 cannot:
- **The same concurrency tests on a real database.** The payment races (one capture wins), the ledger races (no deadlock, no overdraft, one booking per reference) and the outbox leader lease run again on PostgreSQL, whose row locks behave differently from H2's. The Flyway migrations and the Hibernate schema check run on PostgreSQL too.
- **The Redis rate limiter.** The Lua token bucket in gateway-service runs against a real Redis: the burst is allowed, then rejected with a retry hint; tokens refill; merchants have separate buckets; 60 simultaneous callers never get more than the bucket holds; and with Redis unreachable it lets requests through.
- **Real Kafka, one service at a time.** payment-service: events arrive with their `event-type` and `traceparent` headers and in order; a `LedgerPostingFailed` event arriving three times refunds the payment exactly once. ledger-service: a capture delivered three times is booked and announced once; an over-limit capture comes back as a failure event; a message that is not valid JSON ends up on the dead-letter topic `payment.events.DLT`.

CI runs these in the "Integration tests" job. They are not claimed to cover both services in one JVM: the cross-service flow is covered by the failure test (section 8b).

## 8d. Security
What protects what, and what does not (the honest version):

| Layer | What it does |
|---|---|
| Gateway | Throws away any `X-Merchant-Id` the caller sends, checks the API key, sets the trusted id itself. Keys are stored as SHA-256 hashes and shown once. Per-merchant rate limit in **Redis** (shared by every gateway replica; if Redis is down it lets requests through rather than stopping payments). Adds `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`. |
| Service to service | Every service refuses a request without the shared `X-Internal-Token` (checked in constant time; `/actuator/**` stays open for health checks and Prometheus). Only the gateway and settlement send it. So someone who reaches a service port on the network still cannot pretend to be a merchant. |
| Network | In Docker, Postgres, Kafka, Prometheus, Grafana, Jaeger, the ledger and settlement listen on `127.0.0.1` only; just the gateway (8080) and dashboard (5173) are public. CI fails if a new port is published on all interfaces. |
| Dashboard sign-in | Email and password. Passwords are stored as salted PBKDF2-SHA256 (600,000 rounds). The browser gets a random 256-bit token in an `HttpOnly`, `SameSite=Strict` cookie, so page scripts cannot read it; the database keeps only its SHA-256, and signing out ends the session on the server. Five wrong passwords lock the account for 15 minutes, and an unknown email and a wrong password get the same answer. Browser calls that change data must send `X-Requested-With`, which another site cannot add (CSRF). The services behind the gateway never see the cookie. |
| Dashboard | nginx sends a strict Content-Security-Policy (scripts only from its own origin, no framing, API calls only to itself) plus `nosniff` and `no-referrer`. |
| Webhooks | HMAC-signed deliveries and an SSRF validator that refuses private addresses. |

Secrets: copy `infra/.env.example` to `infra/.env` and set `INTERNAL_TOKEN`, `DB_PASSWORD`, `GRAFANA_PASSWORD`. Without it compose uses
dev defaults (`dev-internal-token`, `paygrid`, `admin`), fine on your laptop and never for anything real. In Kubernetes the same
values live in the `paygrid-internal` and `paygrid-db` Secrets, marked dev-only; create them outside git in a real cluster.
When running services straight from Maven there is no token, so the check is off.

Not done, on purpose: no password reset or email check, no two-factor sign-in, one login per merchant, merchants created before this
feature (API only) have no password, Kafka and Postgres inside the Docker network use plain
passwords and no TLS, and there are no Kubernetes NetworkPolicies. The API is documented in [`docs/openapi.yaml`](docs/openapi.yaml)
(paste it into https://editor.swagger.io).

## 9. Kubernetes
Manifests are in `k8s/`. With a local cluster (Docker Desktop Kubernetes, minikube or kind):
```
docker build --build-arg MODULE=gateway-service -t paygrid/gateway-service:0.1.0 .      (repeat for each module)
kubectl apply -k k8s
kubectl -n paygrid get pods
kubectl -n paygrid port-forward svc/gateway-service 8080:8080
```
For kind or minikube, load the images into the cluster (`kind load docker-image ...` / `minikube image load ...`).
Read `docs/adr/0006-deployment-and-operations.md` for what is and is not production-ready.

### External Postgres and Kafka
`kubectl apply -k k8s/overlays/external-infra` (edit `k8s/overlays/external-infra/config-patch.yaml` first). Payment and
ledger run 2 replicas each; only one of them publishes outbox events at a time (ADR 0007).

## 9b. Tracing and dashboards
```
set TRACING_ENABLED=true
docker compose -f infra/docker-compose.full.yml --profile full --profile observability up -d --build
```
- Grafana: http://localhost:3000 (dashboard "PayGrid Overview")
- Jaeger: http://localhost:16686 (search service `gateway-service`; one payment shows spans in gateway, payment and ledger)
- Prometheus: http://localhost:9090
To see the leader lease, run two payment instances on different ports (`-Dserver.port=8092`) and watch `paygrid_outbox_leader`.

## 9c. Merchant dashboard
A React app in `ui/` (sign in with an email and a password, payments ledger with a detail panel, payouts, disputes with a form to send evidence, webhooks).
```
cd ui
npm install
npm run dev                  (http://localhost:5173, forwards /api to the gateway on 8080)
npm test
```
Or in Docker: the `ui` service in the full compose file serves it on http://localhost:5173.
No backend running? `npm run stub` starts a fake gateway on 8090 (sign in with `demo@example.com` and `demo-password-123`);
then run `set API_TARGET=http://localhost:8090 && npm run dev`.
The gateway also answers CORS for `paygrid.gateway.cors-allowed-origins` (default `http://localhost:5173`),
for API clients on another origin. The dashboard itself must be served from the same origin as `/api` (nginx and the Vite proxy do this), because its session cookie is never sent across origins. Behind HTTPS set `PAYGRID_AUTH_COOKIE_SECURE=true` on merchant-service so the cookie is marked `Secure`.

Create an account in the dashboard, or with the API (the password is optional; without one the merchant can only use its API key):
```
curl -X POST http://localhost:8080/api/v1/merchants -H "Content-Type: application/json" -d "{\"name\":\"Acme\",\"email\":\"you@example.com\",\"password\":\"a long password here\"}"
```
The design is in [ADR 0009](docs/adr/0009-dashboard-login.md).

## 10. CI
`.github/workflows/ci.yml` runs on every push and pull request: all tests (`mvn verify`, no Docker needed), validation of the
compose, Kubernetes and OpenAPI files, a check that no internal port is public, and an image build for each service.

## Roadmap
1. Scaffold + Merchant Service (done)
2. Payment Service: state machine, idempotency, optimistic locking (done)
3. Ledger Service: double-entry, concurrency tests (done)
4. Kafka + Outbox + Saga (done)
5. API Gateway: auth, rate limiting, circuit breakers (done)
6. Fraud rules and webhooks (done)
7. Settlement (Spring Batch) and reconciliation (done)
8. Docker, Kubernetes, CI, load test, metrics (done)
9. Outbox leader lease, tracing, Grafana/Jaeger, external-infra overlay (done)
10. Merchant dashboard UI and gateway CORS (done)
11. Screenshots, failure test, Testcontainers tests (done)
12. Security hardening: internal token, closed ports, headers, Redis limiter, OpenAPI (done)
13. Architecture diagrams and a demo script (done)
14. Payouts in the merchant dashboard (done)
15. Disputes (chargebacks) in the ledger (done)
16. Disputes page in the dashboard (done)
17. Merchant login with email and password (done)  <- you are here

Ideas for later: password reset and two-factor sign-in, more than one user per merchant, an operator console, a chargeback fee and recovering what a merchant owes from its future sales.
