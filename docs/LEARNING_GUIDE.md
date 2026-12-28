# Learning guide

Goal: by the end you can explain every line, and you have written five features yourself. Plan about 5 sessions of 1 hour (your Tue/Thu/Sat project slots).

## Session 1: run it and follow one request

1. `make up`, run `LedgerApplication` in IntelliJ **in Debug mode**, then `make demo`.
2. Read in this order, top to bottom:
   1. `V1__init.sql`: the data model is the design. Note the CHECK and UNIQUE constraints.
   2. `TransferController` → `TransferFacade` → `TransferService` → `Account.debit/credit`.
3. Breakpoints (then run `make demo` again):
   - `TransferFacade.doExecute`: watch `begin()` return empty the first time and a cached response on the retry.
   - `TransferService.transfer`, step 2: which account is locked first, and why?
   - `Account.debit`: step into the INSUFFICIENT_FUNDS branch (demo step 6).
4. Open Jaeger (http://localhost:16686 → service `ledger-service`) and find the trace for one transfer. Count the SQL spans.

**Explain out loud (2 min):** "What happens, step by step, when a client sends POST /v1/transfers?"

## Session 2: concurrency

1. Run `LedgerFlowIT.concurrentOpposingTransfersNeitherDeadlockNorLoseMoney`.
2. **Break it on purpose:** in `TransferService`, lock `from` first and `to` second (no ordering). Run the test again. You should see a Postgres deadlock error (`40P01`). Put the fix back.
3. **Break it differently:** change `findForUpdate` calls to `findByIdAndTenantId` (no lock). Run the test. Does money get lost? Why might it still pass sometimes? (Hint: `@Version`.)

**Explain:** lost update, deadlock, why a global lock order prevents cycles.

## Session 3: idempotency and failure

1. With the app running, `docker compose stop redis`, then `make demo`. Transfers still work. Why? Check `ledger_idempotency_redis_unavailable_total` at http://localhost:8080/actuator/prometheus.
2. `docker compose start redis`.
3. Put a breakpoint after `service.transfer(...)` in `TransferFacade` and stop the app there (simulated crash after commit, before Redis update). Restart and retry the same request immediately (409), then after 30 s (replay from Postgres).

**Explain:** why Redis is not the source of truth; why two different TTLs.

## Session 4: outbox and Kafka

1. `docker compose stop redpanda`, make a few transfers, watch `ledger_outbox_pending` grow. Start Redpanda again and watch it drain.
2. Read `OutboxRelay`. Where exactly can a duplicate event come from?

**Explain:** dual-write problem, at-least-once, why consumers de-duplicate.

## Session 5: observability

`make up-obs`, `make load`, open Grafana → "Ledger service overview". Read p95 latency and the rejected rate. Write down one alert you would page on, and one you would only ticket.

---

## Exercises (write these yourself, no AI for the core logic)

Each one is a real interview talking point. Add a test for each.

1. **Idempotent consumer.** Add `processed_events(event_id PRIMARY KEY)` (Flyway `V2__...sql`). In `TransferEventListener`, insert the eventId and process only if the insert succeeds, in one transaction. Test: deliver the same event twice, process once.
2. **Freeze an account.** `POST /v1/accounts/{id}/freeze`. Transfers touching a frozen account must fail with `ACCOUNT_NOT_ACTIVE`. Think: does freezing need the row lock too?
3. **Reversal.** `POST /v1/transfers/{id}/reverse`: creates the opposite transfer, links it to the original, and allows only one reversal per transfer (which constraint enforces that?).
4. **Lock timeout.** Set Postgres `lock_timeout` to 2 s for transfers and map the timeout to `503` with `Retry-After`. Why is failing fast better than waiting forever?
5. **Per-tenant rate limit.** Redis token bucket (e.g. 50 transfers/s per tenant), `429 Too Many Requests`. Where in the request flow should it sit, and why before the idempotency check?

## Interview questions this project prepares you for

- Design a payment or wallet system (Apple WPC, Amazon FaaS).
- How do you make a POST endpoint idempotent? What if the cache is down?
- How do you avoid double-spending under concurrency? Optimistic vs pessimistic locking?
- How do you guarantee an event is published when the DB commits?
- Exactly-once vs at-least-once: what does Kafka actually give you?
- How do you isolate tenants in a shared database?
- What would you alert on for this service?
