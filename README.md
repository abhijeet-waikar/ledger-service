# ledger-service

[![ci](https://github.com/abhijeet-waikar/ledger-service/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/abhijeet-waikar/ledger-service/actions/workflows/ci.yml)

A multi-tenant **double-entry payments ledger** in Java 21 / Spring Boot 3.5.

It shows how a payments backend avoids the classic failure modes: double charges on retries, lost updates under concurrency, deadlocks, and events that disagree with the database.

| Concern | How it is handled | Where |
|---|---|---|
| Money never created or lost | Every transfer = 1 debit + 1 credit; tests assert all balances sum to 0 | `TransferService`, `LedgerFlowIT` |
| Retries never double-charge | Required `Idempotency-Key`: Redis fast path + Postgres `UNIQUE` constraint as source of truth | `IdempotencyStore`, `TransferFacade` |
| Concurrent transfers stay correct | `SELECT ... FOR UPDATE` row locks taken in a global order (no deadlocks) | `TransferService`, `AccountRepository` |
| Events match the database | Transactional outbox, relayed to Kafka with `FOR UPDATE SKIP LOCKED` | `outbox/` |
| Tenants are isolated | Every query filters by `tenant_id`; foreign IDs return 404 | all repositories |
| Bugs can't overdraw | DB `CHECK` constraint backs up the application rule | `V1__init.sql` |
| You can see what's happening | Prometheus metrics, Grafana dashboard, OpenTelemetry traces in Jaeger (HTTP → DB → Kafka) | `ops/`, `application.yml` |

## Architecture

```mermaid
flowchart LR
    C[Client] -->|POST /v1/transfers<br/>Idempotency-Key| API[TransferController]
    API --> F[TransferFacade]
    F <-->|claim / replay key| R[(Redis)]
    F --> S[TransferService<br/>one DB transaction]
    S -->|lock accounts, journal,<br/>2 entries, outbox row| PG[(Postgres)]
    O[OutboxRelay<br/>every 500 ms] -->|SKIP LOCKED batch| PG
    O -->|TransferCompleted| K[(Redpanda / Kafka)]
    K --> L[TransferEventListener<br/>audit consumer]
    API -. traces .-> J[Jaeger]
    API -. /actuator/prometheus .-> P[Prometheus] --> G[Grafana]
```

## Run it locally (M1, 8 GB)

Prerequisites: Docker Desktop (Settings → Resources → Memory: 3–4 GB), Java 21, IntelliJ (bundled Maven) or `brew install maven`.

```bash
make up          # Postgres :5433, Redis :6379, Redpanda :19092, Jaeger :16686
make run         # or in IntelliJ: run LedgerApplication
make demo        # scripted walkthrough of every feature
```

Optional dashboards: `make up-obs`, then `make load` and open Grafana at http://localhost:3000 (dashboard "Ledger service overview").

Tests:

```bash
make unit        # fast, no Docker
make test        # + Testcontainers integration tests (real Postgres, Redis, Redpanda)
```

Close other heavy apps while running `make test`: it starts its own three containers.

## API

All requests need `X-Tenant-Id`. Amounts are integers in minor units (paise/cents). Errors are RFC 9457 `application/problem+json` with a stable `code`.

| Method | Path | Notes |
|---|---|---|
| POST | `/v1/accounts` | `{ownerRef, type: CUSTOMER\|SYSTEM, currency}` |
| GET | `/v1/accounts/{id}` | balance |
| GET | `/v1/accounts/{id}/entries?limit=50` | statement, newest first |
| POST | `/v1/transfers` | requires `Idempotency-Key`; replay returns `Idempotent-Replayed: true` |
| GET | `/v1/transfers/{id}` | |

Error codes: `INSUFFICIENT_FUNDS`, `CURRENCY_MISMATCH`, `SAME_ACCOUNT`, `ACCOUNT_NOT_ACTIVE`, `IDEMPOTENCY_KEY_REUSED` (422) · `IDEMPOTENCY_IN_PROGRESS` (409) · `NOT_FOUND` (404) · validation (400).

## Docs

- [docs/DESIGN.md](docs/DESIGN.md): decisions, trade-offs, failure scenarios, what would change at 100x scale
- [docs/LEARNING_GUIDE.md](docs/LEARNING_GUIDE.md): reading order, debugger breakpoints, exercises

## Roadmap

- [x] Phase 1: ledger, idempotency, outbox, observability, integration tests, CI
- [ ] Phase 2: gRPC balance API, k3d (local Kubernetes) deployment with probes and HPA
- [ ] Phase 3: Terraform → AWS (ECS Fargate, RDS, ElastiCache, MSK Serverless or SQS)
