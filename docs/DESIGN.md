# Design notes

Each section is a decision you should be able to defend in a system design or "deep dive into your project" round.

## 1. Double-entry, integer minor units

- A transfer writes one DEBIT and one CREDIT of the same amount. Money only moves; it is never created. Money "enters" the system through a tenant's SYSTEM account, which is allowed to go negative, so the tenant's books always sum to zero.
- Amounts are `long` minor units (paise). Never `double`: 0.1 + 0.2 != 0.3 in floating point. `Math.addExact` turns overflow into an error instead of silently wrapping.
- `ledger_entries` is append-only. A mistake is fixed with a reversing transfer, never an UPDATE. That is what makes the ledger auditable.
- `accounts.balance_minor` is a cached projection of the entries, kept for O(1) balance reads. The integration test re-derives every balance from the entries and checks they match.

**Interview follow-up:** "Why keep a balance column at all?" Summing millions of entries per read is too slow. The cost is that the cache must be updated in the same transaction as the entries, which is exactly what we do.

## 2. Concurrency: pessimistic locks in a global order

Two requests debiting the same account must not both read the old balance (lost update).

| Option | Behaviour under contention | Chosen? |
|---|---|---|
| Optimistic (`@Version`, retry on conflict) | Hot accounts cause retry storms | No (kept `@Version` as a safety net) |
| `SELECT ... FOR UPDATE` | Requests queue on the row; predictable | **Yes** |
| `UPDATE ... SET balance = balance - x WHERE balance >= x` | Fastest, but logic moves into SQL | Good alternative for one hot account |
| SERIALIZABLE isolation | Correct, but serialization failures need retries | No |

**Deadlocks:** T1 locks A then B; T2 locks B then A → cycle. We always lock the smaller UUID first, so no cycle can form. `concurrentOpposingTransfersNeitherDeadlockNorLoseMoney` proves it with 50 parallel opposite-direction transfers.

**Known limit:** a single very hot account (e.g. a merchant receiving thousands of payments/sec) serialises on one row lock. Fixes at scale: shard the hot account into N sub-accounts, or buffer credits asynchronously and post them in batches.

## 3. Idempotency

Clients and networks retry. `POST /v1/transfers` requires an `Idempotency-Key`.

1. **Redis `SET NX`** claims the key with a 30 s lease (`IN_PROGRESS`). A concurrent duplicate gets `409` immediately instead of waiting on row locks.
2. After commit, Redis stores the response (`COMPLETED`, 24 h). Retries replay it without touching Postgres.
3. **Postgres `UNIQUE (tenant_id, idempotency_key)` is the source of truth.** If Redis is down or the key expired, the service still finds the earlier transfer, or the constraint rejects the duplicate and the facade returns the winner's result.
4. Same key + different body → `422 IDEMPOTENCY_KEY_REUSED` (detected with a SHA-256 of the request).

**Failure scenario:** the process crashes after the DB commit but before Redis is updated. The key stays `IN_PROGRESS` for at most 30 s (the lease), then a retry reaches Postgres, finds the transfer, and replays it. That is why the in-progress TTL is short and the completed TTL is long.

**Trade-off:** Redis fails open. Correctness never depends on Redis; only latency does.

## 4. Transactional outbox

Writing to Postgres and then calling Kafka is a dual write: if Kafka is down after the commit, downstream never learns about the transfer. Instead, the event is inserted into `outbox_events` in the same transaction as the transfer, and `OutboxRelay` publishes it afterwards.

- **At-least-once:** if the relay crashes after Kafka acknowledges but before `published_at` commits, the event is sent again. Consumers must de-duplicate by `eventId` (Exercise 1).
- **Scale-out:** `FOR UPDATE SKIP LOCKED` lets several service instances relay in parallel without double-sending in the normal case.
- **Ordering:** events are keyed by transfer id. If consumers need per-account ordering, key by account id instead, and accept that one hot account becomes one hot partition.
- **Production alternative:** CDC (Debezium reading the Postgres WAL) instead of polling. Lower latency, no polling load, but one more system to run.
- **Housekeeping:** published rows should be deleted or partitioned by day (not implemented).

## 5. Multi-tenancy

Shared tables with a `tenant_id` column (the "pool" model). Every query filters by tenant, and the tenant is passed explicitly, not via a ThreadLocal, so it is visible in code review. Another tenant's ID returns 404, not 403, so existence isn't leaked.

| Model | Isolation | Cost | When |
|---|---|---|---|
| Pool (shared tables, `tenant_id`) | Application-enforced | Lowest | Many small tenants (this project) |
| Postgres Row-Level Security | Database-enforced | Low | Next step: defence in depth |
| Schema or database per tenant | Strong | High | Few large or regulated tenants |

## 6. Observability

- **Metrics** (`/actuator/prometheus`): `ledger_transfers_total{outcome}`, `ledger_transfer_duration_seconds` (histogram → p95/p99), `ledger_outbox_pending` (lag), `ledger_idempotency_redis_unavailable_total`, plus HTTP, JVM, Hikari pool and Kafka client metrics for free.
- **Traces:** OpenTelemetry via Micrometer Tracing → Jaeger. One trace spans HTTP request → SQL → Kafka publish → Kafka consume, because trace context travels in Kafka headers.
- **Logs** carry `traceId`/`spanId`, so a log line links to its trace.

**Alerts you would define:** p99 transfer latency > 500 ms for 5 min; `ledger_outbox_pending` growing for 5 min (Kafka or relay broken); any `rejected` spike; Redis fail-open > 0.

## 7. What changes at 100x

- Partition `ledger_entries` by month; archive old partitions to S3.
- Read replicas for statements; primary only for postings.
- Hot-account sharding (section 2).
- CDC instead of a polling outbox.
- Rate limiting per tenant (Redis token bucket) to protect shared capacity.
- Reconciliation job: re-derive balances from entries nightly and alert on any drift.
