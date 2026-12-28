.PHONY: help up up-obs down reset run test unit demo load

help:  ## List targets
	@grep -E '^[a-z-]+:.*##' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*## "}; {printf "  make %-8s %s\n", $$1, $$2}'

up:  ## Start Postgres, Redis, Redpanda, Jaeger
	docker compose up -d

up-obs:  ## Start core + Prometheus + Grafana (http://localhost:3000)
	docker compose --profile obs up -d

down:  ## Stop everything (keeps data)
	docker compose --profile obs down

reset:  ## Stop everything and DELETE the database volume
	docker compose --profile obs down -v

run:  ## Run the service on :8080 (or use IntelliJ: Run LedgerApplication)
	mvn spring-boot:run

unit:  ## Fast unit tests only (no Docker)
	mvn test

test:  ## Unit + integration tests (Testcontainers, needs Docker running)
	mvn verify

demo:  ## Walk through accounts, funding, a transfer and an idempotent retry
	./scripts/demo.sh

load:  ## Fire 200 transfers to see the Grafana dashboard move
	./scripts/load.sh
