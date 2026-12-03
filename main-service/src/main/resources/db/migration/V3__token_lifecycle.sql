-- active / token_version let an admin disable a user or force re-login immediately.
ALTER TABLE users ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE users ADD COLUMN token_version INT NOT NULL DEFAULT 0;

-- Opaque refresh tokens, stored only as a SHA-256 hash. Each login starts a "family";
-- every refresh rotates the token within it, and re-use of a rotated token kills the family.
CREATE TABLE refresh_tokens (
    id         UUID                     PRIMARY KEY,
    user_id    UUID                     NOT NULL REFERENCES users (id),
    tenant_id  UUID                     NOT NULL REFERENCES tenants (id),
    family_id  UUID                     NOT NULL,
    token_hash VARCHAR(64)              NOT NULL UNIQUE,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_refresh_user ON refresh_tokens (user_id);
CREATE INDEX idx_refresh_family ON refresh_tokens (family_id);
