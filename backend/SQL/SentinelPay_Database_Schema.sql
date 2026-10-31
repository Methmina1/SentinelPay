-- SentinelPay — 3NF PostgreSQL schema (development / synthetic data only)
-- All application amounts use BIGINT minor units (e.g., 150000 = LKR 1,500.00).
-- Base tables do not duplicate account balances or reservation amounts.
-- A derived view exposes balances; Spring Boot must lock the sender ACCOUNT row
-- and perform validation/posting in a short database transaction.

BEGIN;

CREATE TABLE users (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email           VARCHAR(320) NOT NULL,
    password_hash   VARCHAR(255) NOT NULL,
    role            VARCHAR(12) NOT NULL CHECK (role IN ('CUSTOMER', 'ANALYST', 'ADMIN')),
    status          VARCHAR(12) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_users_email_ci ON users (lower(email));

CREATE TABLE accounts (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id   UUID REFERENCES users(id) ON DELETE RESTRICT,
    account_type    VARCHAR(12) NOT NULL CHECK (account_type IN ('CUSTOMER', 'SYSTEM')),
    currency_code   CHAR(3) NOT NULL CHECK (currency_code ~ '^[A-Z]{3}$'),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_account_owner CHECK (
        (account_type = 'CUSTOMER' AND owner_user_id IS NOT NULL)
        OR (account_type = 'SYSTEM' AND owner_user_id IS NULL)
    )
);
CREATE UNIQUE INDEX uq_customer_account_currency
    ON accounts(owner_user_id, currency_code) WHERE account_type = 'CUSTOMER';
CREATE UNIQUE INDEX uq_system_account_currency
    ON accounts(currency_code) WHERE account_type = 'SYSTEM';

-- Account ownership, type and denomination are fixed after creation.  Without
-- this guard a later account edit could invalidate older ledger transactions.
CREATE FUNCTION prevent_account_identity_changes() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Account ownership, type and currency cannot be changed after creation';
END;
$$;
CREATE TRIGGER trg_account_identity_immutable
    BEFORE UPDATE OF owner_user_id, account_type, currency_code ON accounts
    FOR EACH ROW EXECUTE FUNCTION prevent_account_identity_changes();

CREATE TABLE transfers (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    sender_account_id     UUID NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    recipient_account_id  UUID NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    amount_minor          BIGINT NOT NULL CHECK (amount_minor > 0),
    transfer_kind         VARCHAR(20) NOT NULL
                          CHECK (transfer_kind IN ('WALLET_TRANSFER', 'SIMULATED_DEPOSIT')),
    status                VARCHAR(24) NOT NULL DEFAULT 'REQUESTED'
                          CHECK (status IN ('REQUESTED', 'PENDING_VERIFICATION',
                              'PENDING_REVIEW', 'COMPLETED', 'REJECTED', 'BLOCKED', 'REVERSED')),
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at          TIMESTAMPTZ,
    CONSTRAINT ck_distinct_transfer_accounts CHECK (sender_account_id <> recipient_account_id),
    CONSTRAINT ck_transfer_completion CHECK (
        (status IN ('COMPLETED', 'REVERSED') AND completed_at IS NOT NULL)
        OR (status NOT IN ('COMPLETED', 'REVERSED') AND completed_at IS NULL)
    )
);
CREATE INDEX idx_transfers_sender_created ON transfers(sender_account_id, created_at DESC);
CREATE INDEX idx_transfers_recipient_created ON transfers(recipient_account_id, created_at DESC);
CREATE INDEX idx_transfers_status_created ON transfers(status, created_at DESC);

-- Once accepted, the financial terms of a transfer cannot be rewritten.
CREATE FUNCTION prevent_transfer_terms_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Transfer sender, recipient, amount and kind are immutable';
END;
$$;
CREATE TRIGGER trg_transfer_terms_immutable
    BEFORE UPDATE OF sender_account_id, recipient_account_id, amount_minor, transfer_kind
    ON transfers FOR EACH ROW EXECUTE FUNCTION prevent_transfer_terms_change();

-- Reject cross-currency transfers; the wallet account is the sole source of currency.
CREATE FUNCTION validate_transfer_accounts() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    sender_currency    CHAR(3);
    recipient_currency CHAR(3);
    sender_type        VARCHAR(12);
    recipient_type     VARCHAR(12);
BEGIN
    SELECT currency_code, account_type INTO sender_currency, sender_type
      FROM accounts WHERE id = NEW.sender_account_id;
    SELECT currency_code, account_type INTO recipient_currency, recipient_type
      FROM accounts WHERE id = NEW.recipient_account_id;
    IF sender_currency IS NULL OR recipient_currency IS NULL OR sender_currency <> recipient_currency THEN
        RAISE EXCEPTION 'Transfer accounts must exist and use the same currency';
    END IF;
    IF NEW.transfer_kind = 'SIMULATED_DEPOSIT'
       AND (sender_type <> 'SYSTEM' OR recipient_type <> 'CUSTOMER') THEN
        RAISE EXCEPTION 'Simulated deposits must originate from a system account';
    END IF;
    IF NEW.transfer_kind = 'WALLET_TRANSFER'
       AND (sender_type <> 'CUSTOMER' OR recipient_type <> 'CUSTOMER') THEN
        RAISE EXCEPTION 'Wallet transfers must be between customer accounts';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_validate_transfer_accounts
    BEFORE INSERT OR UPDATE OF sender_account_id, recipient_account_id, transfer_kind
    ON transfers FOR EACH ROW EXECUTE FUNCTION validate_transfer_accounts();

CREATE TABLE ledger_transactions (
    id                              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transfer_id                     UUID NOT NULL REFERENCES transfers(id) ON DELETE RESTRICT,
    posting_type                    VARCHAR(12) NOT NULL CHECK (posting_type IN ('ORIGINAL', 'REVERSAL')),
    reverses_ledger_transaction_id  UUID UNIQUE REFERENCES ledger_transactions(id) ON DELETE RESTRICT,
    creation_xid                    BIGINT NOT NULL DEFAULT txid_current(),
    created_at                      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (transfer_id, posting_type),
    CONSTRAINT ck_reversal_reference CHECK (
        (posting_type = 'ORIGINAL' AND reverses_ledger_transaction_id IS NULL)
        OR (posting_type = 'REVERSAL' AND reverses_ledger_transaction_id IS NOT NULL)
    )
);

CREATE TABLE ledger_entries (
    id                       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    ledger_transaction_id    UUID NOT NULL REFERENCES ledger_transactions(id) ON DELETE RESTRICT,
    account_id               UUID NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    amount_delta_minor       BIGINT NOT NULL CHECK (amount_delta_minor <> 0),
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (ledger_transaction_id, account_id)
);
CREATE INDEX idx_ledger_entries_account ON ledger_entries(account_id, created_at);

-- Ledger entries may only be inserted during the SAME DB transaction that creates
-- their ledger group; once committed, history cannot be extended or modified.
CREATE FUNCTION validate_ledger_entry_insert() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    group_xid BIGINT;
BEGIN
    SELECT creation_xid INTO group_xid FROM ledger_transactions
    WHERE id = NEW.ledger_transaction_id;
    IF group_xid IS NULL OR group_xid <> txid_current() THEN
        RAISE EXCEPTION 'Entries must be posted in the ledger group creation transaction';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_ledger_entry_insert
    BEFORE INSERT ON ledger_entries FOR EACH ROW EXECUTE FUNCTION validate_ledger_entry_insert();

-- Deferred validation allows the group to be inserted before its two entries.
-- Both entries must exactly match the originating transfer; reversal inverts them.
CREATE FUNCTION validate_balanced_ledger_group() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    grp ledger_transactions%ROWTYPE;
    source_account UUID;
    dest_account UUID;
    transfer_amount BIGINT;
    num_entries INTEGER;
    source_delta NUMERIC;
    dest_delta NUMERIC;
BEGIN
    IF TG_TABLE_NAME = 'ledger_entries' THEN
        SELECT * INTO STRICT grp FROM ledger_transactions
         WHERE id = NEW.ledger_transaction_id;
    ELSE
        grp := NEW;
    END IF;

    SELECT sender_account_id, recipient_account_id, amount_minor
       INTO STRICT source_account, dest_account, transfer_amount
       FROM transfers WHERE id = grp.transfer_id;
    SELECT count(*),
           coalesce(sum(amount_delta_minor) FILTER (WHERE account_id = source_account), 0),
           coalesce(sum(amount_delta_minor) FILTER (WHERE account_id = dest_account), 0)
       INTO num_entries, source_delta, dest_delta
       FROM ledger_entries WHERE ledger_transaction_id = grp.id;
    IF num_entries <> 2 THEN
        RAISE EXCEPTION 'Ledger group % must have exactly two entries', grp.id;
    END IF;
    IF grp.posting_type = 'ORIGINAL'
       AND (source_delta <> -transfer_amount OR dest_delta <> transfer_amount) THEN
        RAISE EXCEPTION 'Original postings do not match transfer %', grp.transfer_id;
    ELSIF grp.posting_type = 'REVERSAL' THEN
        IF NOT EXISTS (SELECT 1 FROM ledger_transactions prior
            WHERE prior.id = grp.reverses_ledger_transaction_id
              AND prior.transfer_id = grp.transfer_id AND prior.posting_type = 'ORIGINAL') THEN
            RAISE EXCEPTION 'Reversal must reference original posting for the same transfer';
        END IF;
        IF source_delta <> transfer_amount OR dest_delta <> -transfer_amount THEN
            RAISE EXCEPTION 'Reversal postings do not invert transfer %', grp.transfer_id;
        END IF;
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER trg_ledger_group_balanced
    AFTER INSERT ON ledger_transactions DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION validate_balanced_ledger_group();
-- Re-check on every inserted entry.  This protects against SET CONSTRAINTS
-- IMMEDIATE followed by additional postings in the same transaction.
CREATE CONSTRAINT TRIGGER trg_ledger_entry_balanced
    AFTER INSERT ON ledger_entries DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION validate_balanced_ledger_group();

-- Transfer state and ledger postings must agree at commit time.
CREATE FUNCTION validate_transfer_posting_state() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    transfer_ref UUID;
    current_status VARCHAR(24);
    orig_count INTEGER;
    reverse_count INTEGER;
BEGIN
    IF TG_TABLE_NAME = 'transfers' THEN
        transfer_ref := NEW.id;
    ELSE
        transfer_ref := NEW.transfer_id;
    END IF;
    SELECT status INTO STRICT current_status FROM transfers WHERE id = transfer_ref;
    SELECT count(*) FILTER (WHERE posting_type = 'ORIGINAL'),
           count(*) FILTER (WHERE posting_type = 'REVERSAL')
       INTO orig_count, reverse_count
       FROM ledger_transactions WHERE transfer_id = transfer_ref;

    IF current_status = 'COMPLETED' AND (orig_count <> 1 OR reverse_count <> 0) THEN
        RAISE EXCEPTION 'COMPLETED transfer % needs exactly one original posting', transfer_ref;
    ELSIF current_status = 'REVERSED' AND (orig_count <> 1 OR reverse_count <> 1) THEN
        RAISE EXCEPTION 'REVERSED transfer % needs original and reversal postings', transfer_ref;
    ELSIF current_status NOT IN ('COMPLETED', 'REVERSED')
         AND (orig_count <> 0 OR reverse_count <> 0) THEN
        RAISE EXCEPTION 'Unsettled transfer % cannot have ledger postings', transfer_ref;
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER trg_transfer_posting_state
    AFTER INSERT OR UPDATE ON transfers DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION validate_transfer_posting_state();
CREATE CONSTRAINT TRIGGER trg_posting_transfer_state
    AFTER INSERT ON ledger_transactions DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION validate_transfer_posting_state();

CREATE TABLE idempotency_keys (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id   UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    operation       VARCHAR(80) NOT NULL,
    idempotency_key VARCHAR(180) NOT NULL,
    request_hash    CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    state           VARCHAR(16) NOT NULL DEFAULT 'PROCESSING'
                    CHECK (state IN ('PROCESSING', 'COMPLETED', 'FAILED')),
    transfer_id     UUID UNIQUE REFERENCES transfers(id) ON DELETE RESTRICT,
    http_status     SMALLINT CHECK (http_status BETWEEN 100 AND 599),
    response_body   TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (actor_user_id, operation, idempotency_key)
);

CREATE TABLE risk_assessments (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transfer_id     UUID NOT NULL REFERENCES transfers(id) ON DELETE RESTRICT,
    score           NUMERIC(5,4) CHECK (score BETWEEN 0 AND 1),
    scoring_source  VARCHAR(20) NOT NULL CHECK (scoring_source IN ('RULES_ONLY', 'MODEL_AND_RULES')),
    model_version   VARCHAR(100),
    decision        VARCHAR(10) NOT NULL CHECK (decision IN ('ALLOW', 'STEP_UP', 'HOLD', 'BLOCK')),
    assessed_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_risk_assessments_transfer ON risk_assessments(transfer_id, assessed_at DESC);

CREATE TABLE risk_factors (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    risk_assessment_id  UUID NOT NULL REFERENCES risk_assessments(id) ON DELETE RESTRICT,
    factor_rank         SMALLINT NOT NULL CHECK (factor_rank > 0),
    factor_type         VARCHAR(8) NOT NULL CHECK (factor_type IN ('RULE', 'MODEL')),
    factor_code         VARCHAR(100) NOT NULL,
    explanation         VARCHAR(500) NOT NULL,
    importance          NUMERIC(12,6),
    UNIQUE (risk_assessment_id, factor_rank)
);

CREATE TABLE account_holds (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transfer_id  UUID NOT NULL UNIQUE REFERENCES transfers(id) ON DELETE RESTRICT,
    status       VARCHAR(10) NOT NULL CHECK (status IN ('ACTIVE', 'CAPTURED', 'RELEASED')),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_at    TIMESTAMPTZ,
    CONSTRAINT ck_hold_close CHECK (
        (status = 'ACTIVE' AND closed_at IS NULL)
        OR (status <> 'ACTIVE' AND closed_at IS NOT NULL)
    )
);

CREATE TABLE cases (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transfer_id        UUID NOT NULL UNIQUE REFERENCES transfers(id) ON DELETE RESTRICT,
    assigned_user_id   UUID REFERENCES users(id) ON DELETE RESTRICT,
    status             VARCHAR(10) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'APPROVED', 'REJECTED')),
    resolution_note    TEXT,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at        TIMESTAMPTZ,
    CONSTRAINT ck_case_resolution CHECK (
        (status = 'OPEN' AND resolved_at IS NULL)
        OR (status <> 'OPEN' AND resolved_at IS NOT NULL)
    )
);
CREATE INDEX idx_cases_queue ON cases(status, created_at);
CREATE INDEX idx_cases_analyst ON cases(assigned_user_id, status);

CREATE TABLE audit_events (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id   UUID REFERENCES users(id) ON DELETE RESTRICT,
    transfer_id     UUID REFERENCES transfers(id) ON DELETE RESTRICT,
    case_id         UUID REFERENCES cases(id) ON DELETE RESTRICT,
    event_type      VARCHAR(100) NOT NULL,
    correlation_id  UUID NOT NULL,
    details         TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- For strict 3NF, do not store case_id and its implied transfer_id together.
    CONSTRAINT ck_audit_subject_xor CHECK (case_id IS NULL OR transfer_id IS NULL)
);
CREATE INDEX idx_audit_events_correlation ON audit_events(correlation_id);
CREATE INDEX idx_audit_events_transfer ON audit_events(transfer_id, created_at);
CREATE INDEX idx_audit_events_case ON audit_events(case_id, created_at);

-- Restrict UPDATE/DELETE of immutable financial history and audit events.
CREATE FUNCTION reject_immutable_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only; updates and deletes are forbidden', TG_TABLE_NAME;
END;
$$;
CREATE TRIGGER trg_no_change_ledger_entries
    BEFORE UPDATE OR DELETE ON ledger_entries FOR EACH ROW EXECUTE FUNCTION reject_immutable_mutation();
CREATE TRIGGER trg_no_change_ledger_transactions
    BEFORE UPDATE OR DELETE ON ledger_transactions FOR EACH ROW EXECUTE FUNCTION reject_immutable_mutation();
CREATE TRIGGER trg_no_change_audit_events
    BEFORE UPDATE OR DELETE ON audit_events FOR EACH ROW EXECUTE FUNCTION reject_immutable_mutation();

-- Operational view: derived from normalized base data; not a mutable balance column.
CREATE VIEW account_balances AS
SELECT
    a.id AS account_id,
    a.currency_code,
    coalesce(posted.posted_minor, 0)::BIGINT AS posted_balance_minor,
    coalesce(held.reserved_minor, 0)::BIGINT AS reserved_minor,
    (coalesce(posted.posted_minor, 0) - coalesce(held.reserved_minor, 0))::BIGINT AS available_minor
FROM accounts a
LEFT JOIN LATERAL (
    SELECT SUM(e.amount_delta_minor) AS posted_minor
      FROM ledger_entries e WHERE e.account_id = a.id
) posted ON true
LEFT JOIN LATERAL (
    SELECT SUM(t.amount_minor) AS reserved_minor
      FROM account_holds h
      JOIN transfers t ON t.id = h.transfer_id
      WHERE t.sender_account_id = a.id AND h.status = 'ACTIVE'
) held ON true;

-- Seed a synthetic internal account for LKR simulated top-ups.
-- System-account balances can be negative, representing issued demo funds.
INSERT INTO accounts(id, owner_user_id, account_type, currency_code)
VALUES ('00000000-0000-4000-8000-000000000001', NULL, 'SYSTEM', 'LKR')
ON CONFLICT (id) DO NOTHING;

COMMIT;
