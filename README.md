# PayGrid - Payment Orchestration & Ledger Platform

## Prerequisites
- JDK 21 (`java -version`)
- Maven 3.9+ (`mvn -version`)
- Docker Desktop (only to run the app against Postgres; NOT needed for tests)

## Contents
- `paygrid-common`  : shared error model + global exception handler
- `merchant-service`: merchant onboarding, hashed API keys, key rotation (port 8081)
- `payment-service` : payments, state machine, idempotency, optimistic locking (port 8082)
- `ledger-service`  : double-entry ledger, locking, fee split on capture (port 8083)
- `infra/`          : docker-compose for Postgres, Redis, Kafka

## 1. Run the tests (no Docker needed, uses in-memory H2)
```
cd paygrid
mvn clean test
```
Expected: merchant-service `Tests run: 4`, payment-service `Tests run: 16`, ledger-service `Tests run: 17` (4 + 10 + 3), 0 failures, `BUILD SUCCESS`.
The first run downloads dependencies and takes a few minutes.

## 2. Run the service for real
```
docker compose -f infra\docker-compose.yml up -d
mvn -pl merchant-service -am spring-boot:run
```
In a second cmd window:
```
mvn -pl payment-service -am spring-boot:run
```
In a third cmd window:
```
mvn -pl ledger-service -am spring-boot:run
```
(Postgres databases `merchant_db`, `payment_db`, `ledger_db` are created automatically on first start.
If you started Postgres before, run `docker compose -f infra\docker-compose.yml down -v` first.)

## 3. Try it (Windows cmd)
Register a merchant:
```
curl -X POST http://localhost:8081/api/v1/merchants -H "Content-Type: application/json" -d "{\"name\":\"Acme\",\"email\":\"acme@example.com\"}"
```
Copy the `apiKey` from the response, then authenticate with it:
```
curl -X POST http://localhost:8081/api/v1/merchants/internal/authenticate -H "Content-Type: application/json" -d "{\"apiKey\":\"PASTE_KEY_HERE\"}"
```
Health: `curl http://localhost:8081/actuator/health`

### Payments (Step 2)
Use the merchant `id` from the register response as X-Merchant-Id (the gateway will inject this later).
Amounts are in minor units: 49900 = Rs 499.00.
```
curl -i -X POST http://localhost:8082/api/v1/payments -H "X-Merchant-Id: PASTE_MERCHANT_ID" -H "Idempotency-Key: order-1001" -H "Content-Type: application/json" -d "{\"amount\":49900,\"currency\":\"INR\",\"description\":\"Order 1001\"}"
```
Run the SAME command again: you get 200 and header `Idempotent-Replayed: true`, same payment id (no double charge).
Change the amount but keep the key: 422 IDEMPOTENCY_KEY_REUSED.

Move it through its lifecycle (PAYMENT_ID from the response):
```
curl -X POST http://localhost:8082/api/v1/payments/PAYMENT_ID/authorize -H "X-Merchant-Id: PASTE_MERCHANT_ID"
curl -X POST http://localhost:8082/api/v1/payments/PAYMENT_ID/capture   -H "X-Merchant-Id: PASTE_MERCHANT_ID"
curl http://localhost:8082/api/v1/payments/PAYMENT_ID/events           -H "X-Merchant-Id: PASTE_MERCHANT_ID"
```
Try capture on a brand-new payment: 409 INVALID_TRANSITION.

### Ledger (Step 3)
Book a captured payment (platform fee is 2%, so 49900 becomes 48902 to the merchant and 998 to the platform):
```
curl -i -X POST http://localhost:8083/api/v1/ledger/payments/capture -H "Content-Type: application/json" -d "{\"paymentId\":\"11111111-1111-1111-1111-111111111111\",\"merchantId\":\"PASTE_MERCHANT_ID\",\"amount\":49900,\"currency\":\"INR\"}"
```
Run it again: 200 + `Idempotent-Replayed: true`, balances unchanged.
```
curl "http://localhost:8083/api/v1/ledger/accounts?code=MERCHANT:PASTE_MERCHANT_ID:PAYABLE:INR"
curl http://localhost:8083/api/v1/ledger/trial-balance
curl http://localhost:8083/api/v1/ledger/accounts/ACCOUNT_ID/verify
```
Design notes: see `docs/adr/0001-double-entry-ledger.md`.

## Roadmap
1. Scaffold + Merchant Service  (done)
2. Payment Service (state machine, idempotency, optimistic locking)  (done)
3. Ledger Service (double-entry, concurrency tests)  <- you are here
4. Kafka + Outbox + Saga
5. API Gateway, routing, Resilience4j, fraud rules, webhooks
6. Settlement (Spring Batch), reconciliation, observability
7. Docker/K8s, CI/CD, load tests, docs
