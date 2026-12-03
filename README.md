# FlowDesk

[![CI](https://github.com/HUmnanANirudh/FlowDesk/actions/workflows/ci.yml/badge.svg)](https://github.com/HUmnanANirudh/FlowDesk/actions/workflows/ci.yml)

A multi-tenant approval workflow backend. Companies (tenants) manage **leave** and **expense** requests; employees submit, managers and admins approve or reject, and every status change is written to an **audit trail**. Notifications are handled by a separate service that the main service calls over **gRPC**.

**Stack:** Java 21 · Spring Boot 3.4 · PostgreSQL · Spring Security (JWT) · Flyway · gRPC · Docker Compose

```
 clients ──HTTP + JWT──► main-service ──JDBC──► PostgreSQL
                              │
                              └── gRPC SendNotification (after commit, async) ──► notification-service
```

All three run together under Docker Compose.

## Quick start

Requires Docker with the Compose plugin.

```bash
docker compose up --build
```

This starts PostgreSQL, the notification service and the main service. Flyway creates the schema on first start.

- API: <http://localhost:8080> · Swagger UI: <http://localhost:8080/swagger-ui.html> · health: `/actuator/health`
- Optional: copy `.env.example` to `.env` to set your own `JWT_SECRET` / `POSTGRES_PASSWORD` (Compose reads it automatically).

Try it (needs `jq`):

```bash
# 1. Create a tenant + its first admin
TOKEN=$(curl -s localhost:8080/api/auth/register-tenant -H 'Content-Type: application/json' -d '{
  "tenantName":"Acme","slug":"acme","adminEmail":"admin@acme.com",
  "adminFullName":"Ada Admin","password":"password123"}' | jq -r .accessToken)

# 2. Submit a request. (You can't approve your own request — see docs/api.md for the
#    full employee -> manager approval flow and the audit trail.)
curl -s localhost:8080/api/requests -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"type":"EXPENSE","title":"Conference ticket","amount":450.00}'
```

A complete walkthrough with every endpoint is in **[docs/api.md](docs/api.md)**. Design decisions and trade-offs are in **[docs/architecture.md](docs/architecture.md)**.

## Features

| Area | What it does |
|---|---|
| **Multi-tenancy** | Every row carries a `tenant_id`. The tenant comes **only from the verified JWT** — never from the URL or body — and every query is filtered by it. Another tenant's data is "404 Not Found", even for that tenant's admin. |
| **Auth** | `POST /api/auth/register-tenant` creates a tenant + admin; `POST /api/auth/login` (tenant slug + email + password) returns a short-lived (15 min) HS256 access JWT (`sub`, `tenant_id`, `role`, `email`, `tv` claims) and an opaque **refresh token**. `POST /api/auth/refresh` rotates it; `POST /api/auth/logout` signs the user out everywhere. Passwords are BCrypt-hashed. |
| **Revocation** | Every request is checked against the live user row. Deactivating a user, logging out, or changing a role takes effect **on the very next request** — the role comes from the database, not the token. Refresh tokens are stored only as hashes, rotate on every use, and replaying a used one revokes the whole token family. |
| **Brute-force protection** | 5 failed logins for one (tenant, e-mail) lock that login for 15 min (`429` + `Retry-After`); keyed by a hash so unknown accounts behave identically (no enumeration). `POST /api/auth/**` is also rate-limited per client IP (30/min). |
| **Roles** | `EMPLOYEE` submits and sees only their own requests. `MANAGER` additionally sees all tenant requests and approves/rejects. `ADMIN` additionally manages users and reads the tenant-wide audit log. |
| **Workflow** | `SUBMITTED → APPROVED \| REJECTED`. Terminal states can't change (409). You can't decide your own request (403). Rejecting requires a comment (400). Concurrent decisions are guarded by optimistic locking (409). |
| **Audit trail** | One append-only `audit_logs` row per status change (including creation): who (`actorId`, `actorEmail`), from → to status, comment, timestamp. Written in the **same transaction** as the change, so they can't diverge. |
| **Notifications** | Each status change writes a row to a **transactional outbox** in the same DB transaction, so it can't be lost if the process crashes after commit. A background relay delivers it to the notification service over gRPC (2 s deadline), retrying with exponential backoff (up to 10 attempts, then parked as `FAILED`). Delivery is at-least-once; every call carries an idempotency key and the notification service suppresses duplicates. An outage never fails or slows an approval. |

## Roles at a glance

| Endpoint | Employee | Manager | Admin |
|---|:-:|:-:|:-:|
| `POST /api/requests` (submit) | ✅ | ✅ | ✅ |
| `GET /api/requests`, `/{id}`, `/{id}/audit` | own only | whole tenant | whole tenant |
| `POST /api/requests/{id}/approve` · `/reject` | ❌ | ✅ (not own) | ✅ (not own) |
| `GET/POST/PATCH /api/users` (create, change role, deactivate) | ❌ | ❌ | ✅ |
| `GET /api/audit-logs` | ❌ | ❌ | ✅ |

## The gRPC contract

[`proto/src/main/proto/notification.proto`](proto/src/main/proto/notification.proto) — one RPC, shared by both services as the `flowdesk-proto` Maven module (stubs are generated at build time):

```proto
service NotificationService {
  rpc SendNotification(SendNotificationRequest) returns (SendNotificationResponse);
}
```

The notification service validates the request and "delivers" it by logging a structured line (`NOTIFICATION id=… tenant=… request=… to=… subject=…`); replacing `deliver()` with an e-mail/SMS provider is a one-method change.

## Project layout

```
proto/                  gRPC contract (.proto) + generated stubs
main-service/           REST API, JPA, Flyway migrations, security, workflow, audit, gRPC client
notification-service/   gRPC server with the single SendNotification method
docs/                   architecture notes + API walkthrough
docker-compose.yml      postgres + notification-service + main-service
```

## Testing

```bash
./mvnw verify            # all unit + integration tests (needs only a JDK 21; no Docker)
```

| Layer | Tests | How |
|---|---|---|
| Unit | state machine, role rules | plain JUnit |
| Integration (main) | auth, JWT forgery/expiry, RBAC, full workflow, audit rows, validation, **tenant isolation**, **outbox** (durability, retries with one idempotency key, dead-letter, atomicity), **token lifecycle** (rotation, reuse detection, instant role change / deactivation / logout), **login lockout and rate limiting** | `@SpringBootTest` + MockMvc on in-memory H2 (PostgreSQL mode) running the real Flyway migrations |
| gRPC | client against a real server over TCP: success, service down, deadline exceeded; server over in-process and TCP channels | grpc-java |

CI (`.github/workflows/ci.yml`) runs `./mvnw verify` on every push.

### Running without Docker

You need a JDK 21 and either a PostgreSQL instance or nothing at all (in-memory H2).

```bash
./mvnw -q package -DskipTests

# terminal 1 — notification service (gRPC on :9090)
java -jar notification-service/target/notification-service-*.jar

# terminal 2 — main service on :8080, in-memory H2 (data is lost on exit)
java -jar main-service/target/main-service-*.jar --spring.profiles.active=h2

# ... or against your own PostgreSQL (defaults: localhost:5432, db/user/password "flowdesk")
DB_URL=jdbc:postgresql://localhost:5432/flowdesk DB_USER=flowdesk DB_PASSWORD=flowdesk \
  java -jar main-service/target/main-service-*.jar
```

### What has been verified

- `./mvnw verify` — all unit/integration tests pass (67), on in-memory H2 (PostgreSQL mode) with the real Flyway migrations.
- The full flow with both services running as separate processes: tenant registration, users, login, RBAC, submit → approve, 409 on a second decision, audit rows, cross-tenant 404s, and both notifications arriving at the notification service over gRPC.
- With the two services as real processes: a request submitted while the notification service was **down** was delivered after it came up (outbox + retry); refresh-token replay → 401; a deactivated user's existing token → 401; the sixth login after five failures → 429 with `Retry-After`.
- The Flyway migration and Hibernate schema validation were also confirmed once against a real PostgreSQL 18 server.
- The Docker images and Compose file are validated with `docker compose config`, but the containers themselves have not been built or run by the author — report any problem with `docker compose up --build`.

## Configuration

| Variable | Service | Default | Purpose |
|---|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | main | local Postgres | database connection |
| `JWT_SECRET` | main | dev-only value | HS256 key, **≥ 32 bytes** — always override outside local dev |
| `JWT_TTL` | main | `15m` | access token lifetime |
| `REFRESH_TTL` | main | `7d` | refresh token lifetime |
| `LOGIN_MAX_FAILURES` | main | `5` | failed logins before a (tenant, e-mail) is locked for 15 min |
| `AUTH_RATE_LIMIT` | main | `30` | POSTs to `/api/auth/**` per client IP per minute (`<= 0` disables) |
| `NOTIFICATION_HOST`, `NOTIFICATION_PORT` | main | `localhost:9090` | where to reach the notification service |
| `GRPC_PORT` | notification | `9090` | gRPC listen port |

Outbox retry policy lives under `notification.outbox.*` in `main-service/src/main/resources/application.yml` (`poll-interval`, `base-backoff`, `max-backoff`, `max-attempts`, `batch-size`).

## Known limitations

Deliberate scope cuts, documented rather than hidden (details in [docs/architecture.md](docs/architecture.md)):

- Tenant isolation is enforced in the application layer, not by Postgres row-level security.
- Notification delivery is at-least-once; de-duplication in the notification service is in memory, so a notification-service restart can in rare cases re-deliver a notification that was already sent. Rows that exhaust their retries stay `FAILED` in `outbox_notifications` until someone re-queues them (no admin endpoint yet).
- The per-IP rate limiter is in memory per instance; with several instances put a shared limiter (gateway/Redis) in front. Behind a reverse proxy, configure `server.forward-headers-strategy` so the real client IP is used.
- Each authenticated request does one primary-key user lookup (that is what makes revocation instant); add a short-TTL cache if that ever matters.
- HS256 with a shared secret; use RS256/JWKS if other services must verify tokens independently.
