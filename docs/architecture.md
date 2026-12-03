# Architecture and design decisions

## Parts

| Part | Job | Talks to |
|---|---|---|
| `main-service` | REST API, login and permissions, workflow, audit, storage | PostgreSQL, notification-service (gRPC client) |
| `notification-service` | Receives `SendNotification` and delivers it (today it writes a log line) | nothing |
| `proto` | The `.proto` contract and generated stubs, used by both services | nothing |
| PostgreSQL | The system of record | nothing |

## Data model

```
tenants 1---* users 1---* approval_requests 1---* audit_logs
   every table has a tenant_id
```

- `users (tenant_id, email)` is unique. The same email can exist in two tenants, so login takes a tenant slug.
- `approval_requests` has a `version` column (JPA `@Version`) for optimistic locking.
- `audit_logs` is append-only. The entity is `@Immutable`, and no code updates or deletes rows. The table keeps a copy of `actor_email`, so old rows stay readable if a user changes.
- Flyway owns the schema (`db/migration`). Hibernate only checks it (`ddl-auto: validate`). The SQL is portable, so the same migrations run on PostgreSQL and on H2 in the tests.

## Multi-tenancy

1. At login, the service puts a `tenant_id` claim in the JWT. The value comes from the user's row.
2. Spring Security checks the signature and expiry. Controllers build a `CurrentUser(userId, tenantId, role, email)` from the checked token.
3. Every repository method that returns tenant data takes the tenant id (`findByIdAndTenantId`, `findByTenantId`). No method reads tenant data without it.
4. A request for another tenant's id returns **404**, not 403, so the answer does not reveal that the id exists. An employee who asks for a colleague's request gets the same 404.

**Trade-off:** the application code enforces isolation. If a developer forgets the `tenantId` filter in new code, data leaks. The next step is PostgreSQL row-level security (`SET app.tenant_id` in each transaction) as a second barrier. `TenantIsolationTest` catches mistakes like this.

## Approval workflow

```
              approve
 SUBMITTED -------------> APPROVED   (final)
     |       reject
     +-------------------> REJECTED   (final; comment required)
```

`RequestService` and `RequestStatus` enforce these rules:

- Only a `MANAGER` or `ADMIN` can decide. Others get 403. The controller also checks with `@PreAuthorize`.
- Nobody can decide their own request (403).
- An illegal change returns 409. The `RequestStatus` enum holds the state machine, and unit tests cover every case.
- Two people may decide at once. The optimistic lock lets one win. The other gets 409 and writes no audit row. The code flushes the request row before it inserts the audit row, so the loser fails first.

## Audit log

`RequestService` writes the audit row in the same `@Transactional` method that changes the status. Both commit, or neither does. Creation appears as `null -> SUBMITTED`. You can read the log for one request (`/api/requests/{id}/audit`, visible to anyone who can see that request) or for the whole tenant (`/api/audit-logs`, admin only).

## Notifications: transactional outbox and gRPC

```
RequestService (one database transaction)
  +- UPDATE approval_requests      (status change)
  +- INSERT audit_logs
  +- INSERT outbox_notifications   (status PENDING)    commits with the two above
                      |
        OutboxRelay (@Scheduled, every second)
          SELECT ... WHERE status='PENDING' AND next_attempt_at <= now  FOR UPDATE SKIP LOCKED
                      | gRPC SendNotification (idempotency_key = outbox row id, 2 second deadline)
                      v
              notification-service
          success -> SENT      failure -> attempts++, next_attempt_at = now + base * 2^(n-1), at most 5 minutes
                               10th failure -> FAILED (dead letter, logged at ERROR)
```

Why it works this way:

- **No lost notifications.** The notification row commits in the same transaction as the change. `OutboxService` uses `Propagation.MANDATORY`, so it cannot run outside a transaction. If the main service crashes right after the commit, the row survives, and the relay sends it after the restart. A change that rolls back leaves no row.
- **Retries.** The relay retries failed or slow calls with exponential backoff. A long outage only delays delivery. If the notification service starts late, it still gets every notification. (We tested this by starting the main service first.)
- **At least once, with idempotency.** The process may die after a successful gRPC call but before the row becomes `SENT`. Then the relay sends the row again. Every call carries an `idempotency_key`, which is the outbox row id. The notification service keeps recent keys in a bounded in-memory LRU map. It acknowledges a repeat and does not deliver it again.
- **Many instances.** `FOR UPDATE SKIP LOCKED` lets several main-service instances run a relay without taking the same row.
- **Approvals never wait for notifications.** The relay runs in the background. The gRPC channel connects on first use, so the main service starts even when the notification service is down.
- **Why a separate service and gRPC.** Notifications can scale and fail on their own. The `.proto` file is a typed, versioned contract (package `flowdesk.notification.v1`), not an ad-hoc JSON call.

We use plain `grpc-java`, not a Spring starter. The server is a small `SmartLifecycle` bean. The client is a `ManagedChannel` bean. There is little hidden behavior. (gRPC server threads are daemon threads, so the lifecycle bean also starts one non-daemon thread to keep the JVM alive.)

**Remaining limits:** The notification service forgets its idempotency keys when it restarts. Someone must queue `FAILED` rows again by hand (set `status='PENDING'` and `attempts=0`). A durable store on the receiving side, or an idempotent email provider, would close the first gap.

## Authentication and sessions

| Token | Format | Lifetime | Storage |
|---|---|---|---|
| Access | HS256 JWT with `sub`, `tenant_id`, `role`, `email`, `tv` | 15 minutes | none |
| Refresh | 32 random bytes, base64url | 7 days | only its SHA-256 hash, in `refresh_tokens` |

**Refresh rotation with reuse detection.** Each login starts a token *family*. `POST /api/auth/refresh` revokes the token you send in one atomic step (`UPDATE ... WHERE revoked_at IS NULL`), so two requests cannot both succeed with it. Then it issues the next token in the family. If someone sends a token that was already rotated, the token probably leaked. The service then revokes the **whole family** and returns 401. (`noRollbackFor` makes sure the revocation commits.)

**Instant revocation.** After the JWT signature and expiry pass, `UserBackedJwtConverter` loads the user row (one primary-key lookup). It rejects the request if the user is missing or deactivated, or if the token's `tv` claim differs from `users.token_version`. So:

- **Logout** raises `token_version` and revokes all refresh tokens. Every access token of that user stops working at once.
- **Deactivation** (`PATCH /api/users/{id}` with `{"active": false}`) does the same and also blocks new logins.
- **Role changes** need no token invalidation. The converter replaces the `role` claim with the value from the database. A promotion or demotion applies on the next request with the *same* token. An admin cannot change their own role or status, so a tenant cannot lock out its last admin.

## Brute-force protection

- **Account lockout.** After five failed logins for the same tenant slug and email within 15 minutes, that login returns `429` with `Retry-After` for 15 minutes, even with the correct password. The counter uses the key `SHA-256(slug|email)` in the `login_attempts` table. Unknown accounts get the same treatment as real ones, so the lockout cannot reveal which emails exist. The service writes each failure in a `REQUIRES_NEW` transaction, so it persists even though the request ends in an error. A successful login clears the counter. A lock blocks only *new logins*. Existing sessions and other users keep working.
- **Per-IP rate limit.** A servlet filter limits `POST /api/auth/**` to 30 requests per minute for each client IP (fixed window). It runs before any password hashing. Each instance keeps the counts in memory. The client IP is `getRemoteAddr()` unless you configure a trusted proxy.
- **Trade-off:** someone can lock a colleague's login for 15 minutes on purpose. That is the usual cost of lockout. The short lock time and the unaffected sessions limit the harm, and the IP limit slows the attacker.

## Other security notes

- The API is stateless. CSRF protection is off because there are no cookies, only bearer tokens.
- Tokens use HS256 with a shared secret of at least 32 bytes. The service checks this at startup. If several services must verify tokens on their own, move to RS256 and JWKS.
- Login returns the same 401 for an unknown tenant, an unknown user, a wrong password and a deactivated user.
- Passwords use BCrypt. Jakarta Bean Validation checks request bodies. Errors use RFC 7807 `problem+json` and never include stack traces.

## Testing approach

See the README. The integration tests run the **real Flyway migrations on H2 in PostgreSQL mode**. They need no Docker, and they still catch differences between the schema and the entities (`ddl-auto: validate`). H2 cannot cover real PostgreSQL or the container setup. Running the Compose stack covers those.

## Database

`main-service` needs only a JDBC URL (`DB_URL`, `DB_USER`, `DB_PASSWORD`). Under Docker Compose it uses the `postgres:16` container, with data in the `pgdata` volume. Flyway creates the schema on the first start. Any other PostgreSQL server works if you set those variables.

## Possible next steps

- PostgreSQL row-level security.
- An admin endpoint to queue `FAILED` notifications again.
- A shared rate limiter (Redis).
- Request cancellation and multi-step approvals.
- Testcontainers, for integration tests on real PostgreSQL.
- Metrics and tracing. The actuator is already on the classpath.
