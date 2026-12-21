-- Where a merchant wants to be called, and the secret used to sign what we send there.
CREATE TABLE webhook_endpoints (
    id          UUID PRIMARY KEY,
    merchant_id UUID         NOT NULL,
    url         VARCHAR(500) NOT NULL,
    secret      VARCHAR(100) NOT NULL,
    active      BOOLEAN      NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_endpoints_merchant ON webhook_endpoints (merchant_id, active);

-- One row per (event, endpoint): the unit of delivery, retry and audit.
CREATE TABLE webhook_deliveries (
    id               UUID PRIMARY KEY,
    endpoint_id      UUID          NOT NULL REFERENCES webhook_endpoints (id),
    merchant_id      UUID          NOT NULL,
    event_id         UUID          NOT NULL,
    event_type       VARCHAR(50)   NOT NULL,
    payload          VARCHAR(4000) NOT NULL,
    status           VARCHAR(12)   NOT NULL,
    attempts         INT           NOT NULL,
    next_attempt_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    locked_until     TIMESTAMP WITH TIME ZONE,
    last_status_code INT,
    last_error       VARCHAR(500),
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    delivered_at     TIMESTAMP WITH TIME ZONE,
    -- Kafka delivers at least once; this makes a replayed event a no-op instead of a second callback
    CONSTRAINT uq_delivery_event UNIQUE (endpoint_id, event_id)
);

CREATE INDEX idx_deliveries_due ON webhook_deliveries (status, next_attempt_at);
CREATE INDEX idx_deliveries_merchant ON webhook_deliveries (merchant_id, created_at DESC);
