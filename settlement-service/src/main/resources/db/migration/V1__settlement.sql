-- One payout per merchant, currency and settlement date. The unique constraint is what makes a settlement run
-- safe to repeat: the second run cannot create a second payout for the same day.
CREATE TABLE payouts (
    id                    UUID PRIMARY KEY,
    merchant_id           UUID         NOT NULL,
    currency              VARCHAR(3)   NOT NULL,
    settlement_date       DATE         NOT NULL,
    amount                BIGINT       NOT NULL CHECK (amount > 0),
    status                VARCHAR(10)  NOT NULL,
    ledger_transaction_id UUID,
    failure_reason        VARCHAR(255),
    created_at            TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at            TIMESTAMP WITH TIME ZONE NOT NULL,
    sent_at               TIMESTAMP WITH TIME ZONE,
    settled_at            TIMESTAMP WITH TIME ZONE,
    version               BIGINT,
    CONSTRAINT uq_payout_merchant_day UNIQUE (merchant_id, currency, settlement_date)
);

CREATE INDEX idx_payouts_day_status ON payouts (settlement_date, currency, status);
CREATE INDEX idx_payouts_status ON payouts (status);

CREATE TABLE reconciliation_runs (
    id                UUID PRIMARY KEY,
    statement_file    VARCHAR(255) NOT NULL,
    status            VARCHAR(10)  NOT NULL,
    started_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at       TIMESTAMP WITH TIME ZONE,
    lines_read        INT NOT NULL,
    lines_skipped     INT NOT NULL,
    matched           INT NOT NULL,
    amount_mismatch   INT NOT NULL,
    missing_in_bank   INT NOT NULL,
    unknown_in_bank   INT NOT NULL,
    duplicate_in_bank INT NOT NULL
);

CREATE TABLE bank_statement_lines (
    id        UUID PRIMARY KEY,
    run_id    UUID         NOT NULL REFERENCES reconciliation_runs (id),
    line_no   INT          NOT NULL,
    reference VARCHAR(100) NOT NULL,
    amount    BIGINT       NOT NULL,
    currency  VARCHAR(3)   NOT NULL
);

CREATE INDEX idx_statement_run ON bank_statement_lines (run_id);

CREATE TABLE reconciliation_items (
    id              UUID PRIMARY KEY,
    run_id          UUID         NOT NULL REFERENCES reconciliation_runs (id),
    type            VARCHAR(20)  NOT NULL,
    reference       VARCHAR(100) NOT NULL,
    payout_id       UUID,
    expected_amount BIGINT,
    actual_amount   BIGINT,
    currency        VARCHAR(3),
    detail          VARCHAR(255)
);

CREATE INDEX idx_recon_items_run ON reconciliation_items (run_id, type);
