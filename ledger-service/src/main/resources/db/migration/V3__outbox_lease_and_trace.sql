-- Several copies of this service may run. Only the holder of this lease publishes outbox events (see RelayLease).
ALTER TABLE outbox_events ADD COLUMN traceparent VARCHAR(100);

CREATE TABLE outbox_relay_lease (
    id         INT PRIMARY KEY,
    owner      VARCHAR(100) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);

INSERT INTO outbox_relay_lease (id, owner, expires_at) VALUES (1, 'none', TIMESTAMP WITH TIME ZONE '1970-01-01 00:00:00+00');
