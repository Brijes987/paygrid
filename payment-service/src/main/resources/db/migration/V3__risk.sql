-- One row per authorization attempt: what the fraud rules saw, and what they decided. Kept for audit.
CREATE TABLE risk_assessments (
    id          UUID PRIMARY KEY,
    payment_id  UUID          NOT NULL REFERENCES payments (id),
    merchant_id UUID          NOT NULL,
    score       INT           NOT NULL,
    decision    VARCHAR(10)   NOT NULL,
    hits        VARCHAR(1000) NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_risk_payment ON risk_assessments (payment_id);
