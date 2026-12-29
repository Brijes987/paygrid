CREATE TABLE disputes (
    id                   UUID PRIMARY KEY,
    payment_id           UUID         NOT NULL,
    merchant_id          UUID         NOT NULL,
    currency             VARCHAR(3)   NOT NULL,
    amount               BIGINT       NOT NULL CHECK (amount > 0),
    reason               VARCHAR(30)  NOT NULL,
    status               VARCHAR(20)  NOT NULL,
    evidence             VARCHAR(2000),
    held_from_payable    BIGINT       NOT NULL,   -- part of the hold taken from what the merchant was owed
    held_from_receivable BIGINT       NOT NULL,   -- part the merchant did not have: it now owes this to the platform
    open_key             VARCHAR(40) UNIQUE,      -- the payment id while the dispute is open, NULL once closed
    hold_transaction_id  UUID,
    close_transaction_id UUID,
    opened_at            TIMESTAMP WITH TIME ZONE NOT NULL,
    evidence_at          TIMESTAMP WITH TIME ZONE,
    closed_at            TIMESTAMP WITH TIME ZONE,
    version              BIGINT
);

CREATE INDEX idx_disputes_merchant ON disputes (merchant_id, opened_at);
CREATE INDEX idx_disputes_payment ON disputes (payment_id);
