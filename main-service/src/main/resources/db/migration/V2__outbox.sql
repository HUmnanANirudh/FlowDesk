-- Transactional outbox: a row is inserted in the same transaction as the status change,
-- then delivered (with retries) by a background relay.
CREATE TABLE outbox_notifications (
    id              UUID                     PRIMARY KEY,
    tenant_id       UUID                     NOT NULL REFERENCES tenants (id),
    request_id      UUID                     NOT NULL REFERENCES approval_requests (id),
    recipient       VARCHAR(255)             NOT NULL,
    subject         VARCHAR(300)             NOT NULL,
    body            VARCHAR(2000)            NOT NULL,
    status          VARCHAR(20)              NOT NULL,
    attempts        INT                      NOT NULL,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error      VARCHAR(500),
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    sent_at         TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_outbox_due ON outbox_notifications (status, next_attempt_at);
CREATE INDEX idx_outbox_request ON outbox_notifications (request_id);
