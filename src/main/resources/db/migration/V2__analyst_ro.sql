-- V2: read-only analytics access for the sibling project ledger-analyst-agent.
--
-- WHY a separate schema of views instead of granting SELECT on the base tables:
--   1. It is an explicit, reviewable contract. The analyst agent can only ever see the
--      columns listed here, so adding a column to a base table does not silently expose it.
--   2. It keeps operational columns out of analytics. idempotency_key and request_hash are
--      how the service de-duplicates retries; they are useless for business questions and
--      they leak client behaviour, so they are not in the view.
--   3. outbox_events is deliberately absent. It carries event payloads for Kafka and is an
--      implementation detail of delivery, not a business fact.
--
-- WHY a dedicated login role: the agent executes SQL that an LLM generated. Even with
-- parsing guardrails in the application, the database must be the last line of defence --
-- a role that physically cannot write is worth more than any prompt instruction.

CREATE SCHEMA IF NOT EXISTS analytics;

CREATE OR REPLACE VIEW analytics.accounts AS
SELECT id,
       tenant_id,
       owner_ref,
       type,
       currency,
       balance_minor,
       status,
       created_at
FROM public.accounts;

CREATE OR REPLACE VIEW analytics.transfers AS
SELECT id,
       tenant_id,
       from_account_id,
       to_account_id,
       amount_minor,
       currency,
       reference,
       status,
       created_at
FROM public.transfers;

CREATE OR REPLACE VIEW analytics.ledger_entries AS
SELECT id,
       tenant_id,
       transfer_id,
       account_id,
       direction,
       amount_minor,
       balance_after_minor,
       created_at
FROM public.ledger_entries;

-- The role. Flyway migrations are checked into git, so this password is a local-development
-- credential only: in a real deployment the role is created by infrastructure code and the
-- password comes from a secret manager. See docs/DESIGN.md in ledger-analyst-agent.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'analyst_ro') THEN
        CREATE ROLE analyst_ro LOGIN PASSWORD 'analyst_ro';
    END IF;
END
$$;

-- Least privilege. A new role starts with no table privileges in Postgres, so these
-- REVOKEs are mostly no-ops -- they are here to state the intent explicitly and to survive
-- someone granting something broad by hand later.
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM analyst_ro;
REVOKE CREATE ON SCHEMA public FROM analyst_ro;
REVOKE ALL ON SCHEMA analytics FROM analyst_ro;

GRANT USAGE ON SCHEMA analytics TO analyst_ro;
GRANT SELECT ON analytics.accounts TO analyst_ro;
GRANT SELECT ON analytics.transfers TO analyst_ro;
GRANT SELECT ON analytics.ledger_entries TO analyst_ro;

-- The views are owned by the ledger role and run with its privileges, so analyst_ro can read
-- through them without ever holding a privilege on accounts, transfers or ledger_entries.
