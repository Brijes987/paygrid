CREATE TABLE merchants (
    id                 UUID PRIMARY KEY,
    name               VARCHAR(255) NOT NULL,
    email              VARCHAR(255) NOT NULL UNIQUE,
    api_key_hash       VARCHAR(64)  NOT NULL UNIQUE,
    api_key_prefix     VARCHAR(12)  NOT NULL,
    webhook_url        VARCHAR(512),
    rate_limit_per_sec INT          NOT NULL DEFAULT 50,
    status             VARCHAR(20)  NOT NULL,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    version            BIGINT
);
