# Architecture & design decisions

## Components

| Component | Responsibility | Talks to |
|---|---|---|
| `main-service` | REST API, authn/authz, workflow, audit, persistence | PostgreSQL, notification-service (gRPC client) |
| `notification-service` | Receives `SendNotification`, delivers (currently: logs) | — |
| `proto` | `.proto` contract + generated stubs, shared by both | — |
| PostgreSQL | System of record | — |

## Data model

```
tenants 1───* users 1───* approval_requests 1───* audit_logs
   │              │                 │                   │
   └──────────────┴── tenant_id on every table ─────────┘
```

- `users (tenant_id, email)` is unique, so the same e-mail can exist in different tenants. Login therefore takes a tenant slug.
- `approval_requests` has a `version` column (JPA `@Version`) for optimistic locking.
- `audit_logs` is append-only: the entity is `@Immutable`, nothing updates or deletes it, and it denormalises `actor_email` so history stays readable if a user changes.
- Schema is owned by **Flyway** (`db/migration`); Hibernate runs with `ddl-auto: validate`. The SQL is portable so the same migrations run on PostgreSQL and on H2 (tests).

## Multi-tenancy

1. At login the JWT is minted with a `tenant_id` claim from the user's row.
2. Spring Security validates the signature/expiry; controllers build a `CurrentUser(userId, tenantId, role, email)` from the verified token.
3. Every repository method that returns tenant data takes the tenant id (`findByIdAndTenantId`, `findByTenantId…`); there is no unscoped lookup for tenant data.
4. Cross-tenant ids return **404**, not 403, so existence isn't leaked. The same applies to an employee looking up a colleague's request.

**Trade-off:** this is application-level isolation. A missed `tenantId` filter in new code would leak data. The next hardening step is Postgres row-level security (`SET app.tenant_id` per transaction) as defence in depth. `TenantIsolationTest` exists to catch regressions.

## Approval workflow

```
              approve
 SUBMITTED ───────────► APPROVED   (terminal)
     │       reject
     └──────────────────► REJECTED   (terminal; comment required)
```

Rules enforced in `RequestService` / `RequestStatus`:

- only `MANAGER`/`ADMIN` decide (403 otherwise; also `@PreAuthorize` at the controller);
- nobody decides their own request (403);
- illegal transition → 409; the state machine lives in the `RequestStatus` enum and is unit-tested exhaustively;
- two concurrent decisions: the optimistic lock makes exactly one win, the other gets 409 and writes no audit row. The request row is flushed *before* the audit insert so the loser fails first.

## Audit log

`RequestService` writes the audit row in the same `@Transactional` method that changes the status — either both commit or neither does. Creation is recorded as `null → SUBMITTED`. Read access: per request (`/api/requests/{id}/audit`, same visibility as the request) and tenant-wide (`/api/audit-logs`, admin only).

## Notifications: transactional outbox + gRPC

```
RequestService (one DB transaction)
  ├─ UPDATE approval_requests      (status change)
  ├─ INSERT audit_logs
  └─ INSERT outbox_notifications   (status PENDING)      ← commits atomically with the above
                      │
        OutboxRelay (@Scheduled, every 1 s)
          SELECT … WHERE status='PENDING' AND next_attempt_at <= now  FOR UPDATE SKIP LOCKED
                      │ gRPC SendNotification(idempotency_key = outbox row id, 2 s deadline)
                      ▼
              notification-service
          ok → SENT        failure → attempts++, next_attempt_at = now + base·2^(n-1) (≤ 5 min)
                           attempts == 10 → FAILED (dead letter, logged at ERROR)
```

Why this shape:

- **No lost notifications.** The notification is persisted in the same transaction as the change (`OutboxService` is `Propagation.MANDATORY`, so it can't run outside one). If the main service crashes right after commit, the row is still there and the relay sends it after restart. A rolled-back change leaves no row.
- **Retries.** Failed or timed-out calls are retried with exponential backoff; a long notification-service outage just delays delivery. The service starting later still receives everything (verified by running the main service first).
- **At-least-once + idempotency.** If the process dies after the gRPC call succeeded but before the row is marked `SENT`, the row is re-sent. Every call carries `idempotency_key` (the outbox row id) and the notification service remembers recent keys (bounded in-memory LRU) and acknowledges a repeat without delivering it again.
- **Multiple instances.** `FOR UPDATE SKIP LOCKED` lets several main-service instances run relays without claiming the same row.
- **Approvals never wait on notifications.** The relay runs in the background; the lazy gRPC channel means the main service starts even if the notification service is down.
- **Why a separate service / gRPC at all:** notifications scale and fail independently of approvals, and the `.proto` is a typed, versioned contract (package `flowdesk.notification.v1`) rather than an ad-hoc JSON call.

Plain `grpc-java` is used instead of a Spring starter: the server is a small `SmartLifecycle` bean and the client a `ManagedChannel` bean — little magic, easy to explain. (gRPC server threads are daemons, so the lifecycle bean also starts one non-daemon thread to keep the JVM alive.)

**Remaining limits:** the server-side de-duplication window is in memory (a notification-service restart forgets it), and `FAILED` rows need manual re-queueing (set `status='PENDING'`, `attempts=0`). Making the receiver durable (or the e-mail provider idempotent) would close the first gap.

## Authentication & session lifecycle

| Token | Format | Lifetime | Stored |
|---|---|---|---|
| Access | HS256 JWT: `sub`, `tenant_id`, `role`, `email`, `tv` | 15 min | not stored |
| Refresh | 32 random bytes, base64url | 7 days | only its SHA-256 hash, in `refresh_tokens` |

**Refresh rotation with reuse detection.** Each login starts a token *family*. `POST /api/auth/refresh` atomically revokes the presented token (`UPDATE … WHERE revoked_at IS NULL`, so concurrent use can't succeed twice) and issues the next one in the family. Presenting an already-rotated token means it leaked, so the **entire family is revoked** and the call returns 401 (the revocation is committed via `noRollbackFor`).

**Instant revocation.** After the JWT signature and expiry are verified, `UserBackedJwtConverter` loads the user row (one PK lookup) and rejects the request if the user is missing or deactivated, or if the token's `tv` claim differs from `users.token_version`. Therefore:

- **logout** bumps `token_version` and revokes all refresh tokens → every access token of that user dies immediately ("sign out everywhere");
- **deactivation** (`PATCH /api/users/{id}` `{"active": false}`) does the same and also blocks new logins;
- **role changes** need no token invalidation at all: the converter replaces the `role` claim with the database value, so a promotion or demotion applies on the next request with the *same* token. Admins can't change their own role/status, so a tenant can't lock out its last admin.

## Brute-force protection

- **Account lockout.** After 5 failed logins for the same (tenant slug, e-mail) within 15 minutes, that login answers `429` + `Retry-After` for 15 minutes — even for the correct password. The counter is keyed by `SHA-256(slug|email)` and kept in `login_attempts`, so **unknown accounts are throttled exactly like real ones** and the lockout can't be used to discover which e-mails exist. Failures are written in a `REQUIRES_NEW` transaction so they persist although the request ends in an error; a successful login clears the counter. Lockout only blocks *new logins* — existing sessions and other users keep working.
- **Per-IP rate limit.** A servlet filter limits `POST /api/auth/**` to 30 requests/minute per client IP (fixed window), before any password hashing happens. State is in memory per instance (see README limitations); the client IP is `getRemoteAddr()` unless a trusted proxy is configured.
- Trade-off: lockout lets someone deliberately lock a known colleague's login for 15 minutes (a denial of service on that account). That is the usual price of lockout; the short duration and the unaffected existing sessions limit the damage, and the IP rate limit slows down the attacker.

## Other security notes

- Stateless; CSRF disabled (no cookies; bearer tokens only).
- HS256 with a shared secret (≥ 32 bytes, enforced at startup). For multiple independent verifiers, move to RS256/JWKS.
- Login returns the same 401 for unknown tenant, unknown user, wrong password and deactivated user.
- Passwords: BCrypt; request validation via Jakarta Bean Validation; errors are RFC 7807 `problem+json` and never include stack traces.

## Testing strategy

See the README. The key design choice: integration tests run the **real Flyway migrations on H2 in PostgreSQL mode**, so they need no Docker and still catch schema/entity drift (`ddl-auto: validate`). What H2 can't cover (real PostgreSQL, container wiring) is verified by running the Compose stack.

## Possible next steps

Postgres RLS · admin endpoint to re-queue `FAILED` notifications · shared (Redis) rate limiter · request cancellation and multi-step approvals · Testcontainers for a Postgres-backed integration suite · metrics/tracing (the actuator is already on the classpath).

## Database

`main-service` only needs a JDBC URL (`DB_URL`, `DB_USER`, `DB_PASSWORD`). Under Docker Compose it uses the bundled `postgres:16` container (data in the `pgdata` volume); Flyway creates the schema on first start. Any other PostgreSQL works by setting those variables.
