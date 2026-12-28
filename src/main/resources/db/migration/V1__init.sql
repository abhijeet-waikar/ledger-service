-- Ledger schema. Money is stored as BIGINT minor units (paise/cents): never floating point.

CREATE TABLE accounts (
    id            UUID         PRIMARY KEY,
    tenant_id     VARCHAR(64)  NOT NULL,
    owner_ref     VARCHAR(128) NOT NULL,
    type          VARCHAR(16)  NOT NULL CHECK (type IN ('CUSTOMER', 'SYSTEM')),
    currency      VARCHAR(3)   NOT NULL,
    balance_minor BIGINT       NOT NULL DEFAULT 0,
    status        VARCHAR(16)  NOT NULL CHECK (status IN ('ACTIVE', 'FROZEN')),
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL,
    -- Defence in depth: even if application code has a bug, a customer account can never go negative.
    CONSTRAINT customer_balance_non_negative CHECK (type = 'SYSTEM' OR balance_minor >= 0)
);
CREATE INDEX idx_accounts_tenant ON accounts (tenant_id);

-- One row per business transfer (the "journal").
CREATE TABLE transfers (
    id               UUID         PRIMARY KEY,
    tenant_id        VARCHAR(64)  NOT NULL,
    idempotency_key  VARCHAR(128) NOT NULL,
    request_hash     VARCHAR(64)  NOT NULL,
    from_account_id  UUID         NOT NULL REFERENCES accounts (id),
    to_account_id    UUID         NOT NULL REFERENCES accounts (id),
    amount_minor     BIGINT       NOT NULL CHECK (amount_minor > 0),
    currency         VARCHAR(3)   NOT NULL,
    reference        VARCHAR(140),
    status           VARCHAR(16)  NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL,
    -- Source of truth for idempotency. Redis is only a fast path in front of this.
    CONSTRAINT uq_transfer_idempotency UNIQUE (tenant_id, idempotency_key)
);

-- Immutable double-entry postings: every transfer writes exactly one DEBIT and one CREDIT.
CREATE TABLE ledger_entries (
    id                  UUID        PRIMARY KEY,
    tenant_id           VARCHAR(64) NOT NULL,
    transfer_id         UUID        NOT NULL REFERENCES transfers (id),
    account_id          UUID        NOT NULL REFERENCES accounts (id),
    direction           VARCHAR(6)  NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount_minor        BIGINT      NOT NULL CHECK (amount_minor > 0),
    balance_after_minor BIGINT      NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_entries_account_time ON ledger_entries (account_id, created_at DESC);

-- Transactional outbox: written in the same DB transaction as the transfer, published to Kafka afterwards.
CREATE TABLE outbox_events (
    id             UUID        PRIMARY KEY,
    tenant_id      VARCHAR(64) NOT NULL,
    aggregate_type VARCHAR(32) NOT NULL,
    aggregate_id   UUID        NOT NULL,
    event_type     VARCHAR(64) NOT NULL,
    payload        JSONB       NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    published_at   TIMESTAMPTZ
);
CREATE INDEX idx_outbox_unpublished ON outbox_events (created_at) WHERE published_at IS NULL;
