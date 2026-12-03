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

## Notifications over gRPC

```
RequestService ──publish──► RequestStatusChanged (Spring event)
                                   │  AFTER_COMMIT, @Async
                                   ▼
                         NotificationListener ──► GrpcNotificationClient ──gRPC──► notification-service
```

Why this shape:

- **After commit:** never tell someone about a change that then rolls back.
- **Async + 2 s deadline:** a slow or dead notification service can't slow down or fail an approval; the client logs and swallows `StatusRuntimeException`.
- **Lazy channel:** the main service starts even if the notification service is down.
- **Why a separate service / gRPC at all:** notifications scale and fail independently of approvals, and the `.proto` is a typed, versioned contract (package `flowdesk.notification.v1`) rather than an ad-hoc JSON call.

Plain `grpc-java` is used instead of a Spring starter: the server is a ~40-line `SmartLifecycle` bean and the client a `ManagedChannel` bean — little magic, easy to explain. (gRPC server threads are daemons, so the lifecycle bean also starts one non-daemon thread to keep the JVM alive.)

**Limitation:** delivery is best-effort. A durable version would write an *outbox* row in the approval transaction and have a relay retry the gRPC call.

## Security notes

- Stateless; CSRF disabled (no cookies; bearer tokens only).
- HS256 with a shared secret (≥ 32 bytes, enforced at startup). For multiple independent verifiers, move to RS256/JWKS.
- Login returns the same 401 for unknown tenant, unknown user and wrong password.
- No token revocation / refresh tokens; keep `JWT_TTL` short.
- Passwords: BCrypt; request validation via Jakarta Bean Validation; errors are RFC 7807 `problem+json` and never include stack traces.

## Testing strategy

See the README. The key design choice: integration tests run the **real Flyway migrations on H2 in PostgreSQL mode**, so they need no Docker and still catch schema/entity drift (`ddl-auto: validate`). What H2 can't cover (real PostgreSQL, container wiring) is verified by running the Compose stack.

## Possible next steps

Postgres RLS · outbox + retries for notifications · refresh tokens / revocation · request cancellation and multi-step approvals · Testcontainers for a Postgres-backed integration suite · metrics/tracing (the actuator is already on the classpath).

## Database: local Postgres or Neon

`main-service` only needs a JDBC URL (`DB_URL`, `DB_USER`, `DB_PASSWORD`), so it runs against the bundled Postgres container or a managed database such as [Neon](https://neon.tech). Flyway creates the schema on first start either way. Use Neon's **direct** (non-pooled) connection for the service: Flyway takes a session-level lock that PgBouncer's transaction pooling doesn't support.
