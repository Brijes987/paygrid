# 5-minute demo script

Goal: show that this is not a CRUD app. Three things to land: **money stays correct when things fail**, **services never trust the caller**, and **you can see what happened** (trace, metrics, history).

Pick the version that fits where you are. Both use the same story.

## Version A: no setup, works on any laptop (browser only)

Open these tabs before the call: the repository README, the Actions tab, and `docs/images/`.

| Min | Show | Say |
|---|---|---|
| 0:00 | README, architecture diagram | "Merchants call one gateway. Behind it are five services, each with its own database, talking through Kafka." |
| 1:00 | The capture sequence diagram | "When a payment is captured, the payment service saves the new status and an outbox row in one transaction. A relay publishes it to Kafka. The ledger books it exactly once even if Kafka delivers it three times. If the ledger refuses, the payment is refunded automatically." |
| 2:00 | Screenshots: `payment-detail.png`, then `jaeger.png` | "This is one real run. The history shows the ledger booking. The trace follows one request across four services, through Kafka." |
| 3:00 | Actions tab: the green "Failure test" run, open its log | "In CI I start the whole stack in Docker, stop the ledger, capture 15 payments, start the ledger again. The balance is exactly right and nothing was booked twice or wrongly refunded." |
| 4:00 | Actions: the green "Integration tests" job | "The concurrency tests run again on real PostgreSQL, Kafka and Redis with Testcontainers, because H2 behaves differently from Postgres." |
| 4:40 | README, section 8d Security | "Services refuse calls without an internal token, internal ports are closed, and a CI check fails if someone opens one." |

## Version B: live (needs a machine with about 6 GB free for Docker, or run it on a cloud VM)

Before the call (takes several minutes the first time):
```
docker compose -f infra\docker-compose.full.yml --profile full up -d --build
java tools\Demo.java
```
`Demo.java` prints an email and password, and an API key, and fills the system with 24 payments. Open http://localhost:5173 and sign in with the email and password.

| Min | Do | Say |
|---|---|---|
| 0:00 | Dashboard | "A merchant signs in with an email and password. The session is an HttpOnly cookie, so no script in the page can read it. Every call goes through the gateway." |
| 0:45 | Click a captured payment | "The timeline shows the ledger note. I never called the ledger: Kafka carried the event." |
| 1:30 | Terminal: same `Idempotency-Key` twice (below) | "A retry returns the same payment instead of charging twice." |
| 2:15 | Terminal: no key, wrong key, own `X-Merchant-Id` | "The gateway ignores any identity the caller claims." |
| 2:45 | Terminal: a 20,000,000 payment, authorize, capture | "The ledger has a capture limit. It rejects, and the saga refunds the payment. No human involved." |
| 3:30 | `java tools\ChaosTest.java` (about 1 minute) | "I stop the ledger, capture payments, bring it back. Balance exact, one entry each." |
| 4:30 | Jaeger at http://localhost:16686 | "Here is the same request across the services." |

Commands (replace `KEY` with the API key that `Demo.java` printed; servers use the key, the dashboard uses the cookie):
```
curl -X POST http://localhost:8080/api/v1/payments -H "Authorization: Bearer KEY" -H "Idempotency-Key: demo-1" -H "Content-Type: application/json" -d "{\"amount\":49900,\"currency\":\"INR\"}"
curl -X POST http://localhost:8080/api/v1/payments -H "Authorization: Bearer KEY" -H "Idempotency-Key: demo-1" -H "Content-Type: application/json" -d "{\"amount\":49900,\"currency\":\"INR\"}" -i
curl http://localhost:8080/api/v1/payments -i
curl http://localhost:8080/api/v1/payments -H "Authorization: Bearer wrong" -i
```
The second call answers `200` with `Idempotent-Replayed: true`.

For the refund step use a **brand-new merchant**. The demo merchant already has a payment history, so the fraud rules would stop a huge payment first (also a good thing to show, see README section 5). A new merchant has no history, so only the ledger refuses it:
```
curl -X POST http://localhost:8080/api/v1/merchants -H "Content-Type: application/json" -d "{\"name\":\"Fresh\",\"email\":\"fresh@example.com\"}"
curl -X POST http://localhost:8080/api/v1/payments -H "Authorization: Bearer KEY2" -H "Idempotency-Key: big-1" -H "Content-Type: application/json" -d "{\"amount\":20000000,\"currency\":\"INR\"}"
curl -X POST http://localhost:8080/api/v1/payments/ID/authorize -H "Authorization: Bearer KEY2"
curl -X POST http://localhost:8080/api/v1/payments/ID/capture -H "Authorization: Bearer KEY2"
curl http://localhost:8080/api/v1/payments/ID/events -H "Authorization: Bearer KEY2"
```
`KEY2` is the `apiKey` in the registration answer, `ID` the payment id.
A few seconds after the capture, the events end with `compensation: ledger posting failed - CAPTURE_LIMIT_EXCEEDED` and the status is `REFUNDED`.

## If something goes wrong live
Say so and move on to Version A's tabs. Interviewers care more about how you handle it than about a perfect run. Never say a screenshot is live.
