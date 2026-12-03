-- Portable SQL: runs on PostgreSQL (production) and H2 in PostgreSQL mode (tests / "h2" profile).

CREATE TABLE tenants (
    id         UUID                     PRIMARY KEY,
    name       VARCHAR(200)             NOT NULL,
    slug       VARCHAR(100)             NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE users (
    id            UUID                     PRIMARY KEY,
    tenant_id     UUID                     NOT NULL REFERENCES tenants (id),
    email         VARCHAR(255)             NOT NULL,
    password_hash VARCHAR(100)             NOT NULL,
    full_name     VARCHAR(200)             NOT NULL,
    role          VARCHAR(20)              NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_users_tenant_email UNIQUE (tenant_id, email)
);

CREATE TABLE approval_requests (
    id               UUID                     PRIMARY KEY,
    tenant_id        UUID                     NOT NULL REFERENCES tenants (id),
    requester_id     UUID                     NOT NULL REFERENCES users (id),
    type             VARCHAR(20)              NOT NULL,
    title            VARCHAR(200)             NOT NULL,
    description      VARCHAR(2000),
    amount           NUMERIC(12, 2),
    start_date       DATE,
    end_date         DATE,
    status           VARCHAR(20)              NOT NULL,
    decided_by       UUID REFERENCES users (id),
    decided_at       TIMESTAMP WITH TIME ZONE,
    decision_comment VARCHAR(1000),
    version          BIGINT                   NOT NULL,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_requests_tenant_status ON approval_requests (tenant_id, status);
CREATE INDEX idx_requests_tenant_requester ON approval_requests (tenant_id, requester_id);

-- Append-only: rows are only ever inserted. Actor e-mail is denormalised so the
-- trail stays readable even if the user is later renamed.
CREATE TABLE audit_logs (
    id          UUID                     PRIMARY KEY,
    tenant_id   UUID                     NOT NULL REFERENCES tenants (id),
    request_id  UUID                     NOT NULL REFERENCES approval_requests (id),
    actor_id    UUID                     NOT NULL REFERENCES users (id),
    actor_email VARCHAR(255)             NOT NULL,
    from_status VARCHAR(20),
    to_status   VARCHAR(20)              NOT NULL,
    comment     VARCHAR(1000),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_audit_request ON audit_logs (request_id, created_at);
CREATE INDEX idx_audit_tenant ON audit_logs (tenant_id, created_at);
