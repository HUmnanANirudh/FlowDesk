-- Failed-login tracking, keyed by SHA-256(tenantSlug|email) rather than by user id, so unknown
-- accounts are throttled exactly like real ones (no account enumeration through lockout behaviour).
CREATE TABLE login_attempts (
    key_hash       VARCHAR(64)              PRIMARY KEY,
    failed_count   INT                      NOT NULL,
    last_failed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    locked_until   TIMESTAMP WITH TIME ZONE
);
