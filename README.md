# PayGrid - Payment Orchestration & Ledger Platform

A multi-service payments backend built with Java 21 and Spring Boot 3: idempotent payment API with a state
machine, a double-entry ledger, and an event-driven saga (Kafka + Transactional Outbox) that keeps them consistent.

## Modules
| Module | Port | What it does |
|---|---|---|
| `paygrid-common`   | - | shared error model, event contracts |
| `paygrid-outbox`   | - | Transactional Outbox library (outbox table, relay, Kafka publisher) |
| `merchant-service` | 8081 | merchant onboarding, hashed API keys |
| `payment-service`  | 8082 | payments, state machine, idempotency, optimistic locking, fraud rules, emits `PaymentCaptured` and a status event per transition |
| `ledger-service`   | 8083 | double-entry ledger, ordered locking, books captures, emits `LedgerPosted`/`LedgerPostingFailed` |
| `webhook-service`  | 8084 | merchant webhook endpoints, signed callbacks, retries with backoff, redelivery |
| `settlement-service` | 8085 | Spring Batch payout job and bank reconciliation job (internal, not behind the gateway) |
| `gateway-service`  | 8080 | the only public entry point: API-key auth, trusted identity header, per-merchant rate limit, circuit breakers |
| `infra/`           | - | docker-compose: Postgres, Redis, Kafka |
| `tools/`           | - | `WebhookReceiver.java`: a fake merchant server for trying webhooks (needs only a JDK) |

Design notes: `docs/adr/` (0001 ledger, 0002 outbox + saga, 0003 API gateway, 0004 fraud rules + webhooks, 0005 settlement + reconciliation).

## Prerequisites
JDK 21+ (`java -version`), Maven 3.9+ (`mvn -version`). Docker Desktop only to run things live (tests do not need it).

## 1. Run the tests (no Docker needed)
```
cd paygrid
mvn clean test
```
Expected: merchant-service 4, payment-service 45, ledger-service 28, webhook-service 24, settlement-service 16, gateway-service 20 tests (137 total), 0 failures, `BUILD SUCCESS`.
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

## Roadmap
1. Scaffold + Merchant Service (done)
2. Payment Service: state machine, idempotency, optimistic locking (done)
3. Ledger Service: double-entry, concurrency tests (done)
4. Kafka + Outbox + Saga (done)
5. API Gateway: auth, rate limiting, circuit breakers (done)
6. Fraud rules and webhooks (done)
7. Settlement (Spring Batch) and reconciliation (done)  <- you are here
8. Docker/K8s, CI/CD, load tests, observability
