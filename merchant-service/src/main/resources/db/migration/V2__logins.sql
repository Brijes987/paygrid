-- A person who can sign in to the dashboard. Today one per merchant (the owner); the table allows more later.
CREATE TABLE merchant_users (
    id              UUID PRIMARY KEY,
    merchant_id     UUID         NOT NULL REFERENCES merchants (id),
    email           VARCHAR(255) NOT NULL UNIQUE,   -- stored in lower case
    password_hash   VARCHAR(255) NOT NULL,          -- pbkdf2-sha256$iterations$salt$hash
    failed_attempts INT          NOT NULL DEFAULT 0,
    locked_until    TIMESTAMP WITH TIME ZONE,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    version         BIGINT
);

CREATE INDEX idx_merchant_users_merchant ON merchant_users (merchant_id);

-- A signed-in browser. The cookie holds a random token; only its SHA-256 is stored here.
CREATE TABLE login_sessions (
    token_hash  VARCHAR(64) PRIMARY KEY,
    user_id     UUID        NOT NULL REFERENCES merchant_users (id),
    merchant_id UUID        NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_login_sessions_user ON login_sessions (user_id);
