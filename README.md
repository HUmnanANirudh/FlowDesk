# FlowDesk

[![CI](https://github.com/HUmnanANirudh/FlowDesk/actions/workflows/ci.yml/badge.svg)](https://github.com/HUmnanANirudh/FlowDesk/actions/workflows/ci.yml)

A multi-tenant approval workflow backend. Companies (tenants) manage **leave** and **expense** requests; employees submit, managers and admins approve or reject, and every status change is written to an **audit trail**. Notifications are handled by a separate service that the main service calls over **gRPC**.

**Stack:** Java 21 · Spring Boot 3.4 · PostgreSQL (local or Neon) · Spring Security (JWT) · Flyway · gRPC · Docker Compose

```
 clients ──HTTP + JWT──► main-service ──JDBC──► PostgreSQL (Neon or local container)
                              │
                              └── gRPC SendNotification (after commit, async) ──► notification-service
```

`main-service` and `notification-service` (plus an optional local Postgres) run together under Docker Compose.

## Quick start

Requires Docker with the Compose plugin (or just a JDK 21 — see [Running without Docker](#running-without-docker)).

### Option A — Neon (hosted Postgres)

1. In the Neon console, copy the **direct** (non-pooled) connection details. Flyway needs a direct connection; the `-pooler` endpoint can break migrations.
2. Create `.env` (see `.env.example`; it's gitignored) with the JDBC form of those details plus a JWT secret:

   ```bash
   DB_URL=jdbc:postgresql://ep-your-endpoint.region.aws.neon.tech/neondb?sslmode=require
   DB_USER=neondb_owner
   DB_PASSWORD=your-password
   JWT_SECRET=$(openssl rand -base64 48)   # paste the value; must be >= 32 bytes
   ```
3. Start the stack (the override file turns off the local Postgres container):

   ```bash
   docker compose -f docker-compose.yml -f docker-compose.neon.yml up --build
   ```

### Option B — local Postgres container

```bash
docker compose up --build
```

### Then

- API: <http://localhost:8080> · Swagger UI: <http://localhost:8080/swagger-ui.html> · health: `/actuator/health`
- Flyway creates the schema on first start (either option).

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
| **Auth** | `POST /api/auth/register-tenant` creates a tenant + admin; `POST /api/auth/login` (tenant slug + email + password) returns an HS256 JWT with `sub`, `tenant_id`, `role`, `email` claims. Passwords are BCrypt-hashed. |
| **Roles** | `EMPLOYEE` submits and sees only their own requests. `MANAGER` additionally sees all tenant requests and approves/rejects. `ADMIN` additionally manages users and reads the tenant-wide audit log. |
| **Workflow** | `SUBMITTED → APPROVED \| REJECTED`. Terminal states can't change (409). You can't decide your own request (403). Rejecting requires a comment (400). Concurrent decisions are guarded by optimistic locking (409). |
| **Audit trail** | One append-only `audit_logs` row per status change (including creation): who (`actorId`, `actorEmail`), from → to status, comment, timestamp. Written in the **same transaction** as the change, so they can't diverge. |
| **Notifications** | After a change commits, the main service calls `SendNotification` on the notification service over gRPC (2 s deadline, async). A notification outage never fails or slows an approval. |

## Roles at a glance

| Endpoint | Employee | Manager | Admin |
|---|:-:|:-:|:-:|
| `POST /api/requests` (submit) | ✅ | ✅ | ✅ |
| `GET /api/requests`, `/{id}`, `/{id}/audit` | own only | whole tenant | whole tenant |
| `POST /api/requests/{id}/approve` · `/reject` | ❌ | ✅ (not own) | ✅ (not own) |
| `GET/POST /api/users` | ❌ | ❌ | ✅ |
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
docker-compose.yml      notification-service + main-service + local postgres
docker-compose.neon.yml override: use Neon / any hosted Postgres instead of the local container
```

## Testing

```bash
./mvnw verify            # all unit + integration tests (needs only a JDK 21; no Docker)
```

| Layer | Tests | How |
|---|---|---|
| Unit | state machine, role rules | plain JUnit |
| Integration (main) | auth, JWT forgery/expiry, RBAC, full workflow, audit rows, validation, **tenant isolation**, notification side-effects | `@SpringBootTest` + MockMvc on in-memory H2 (PostgreSQL mode) running the real Flyway migrations |
| gRPC | client against a real server over TCP: success, service down, deadline exceeded; server over in-process and TCP channels | grpc-java |

CI (`.github/workflows/ci.yml`) runs `./mvnw verify` on every push.

### Running without Docker

```bash
./mvnw -q package -DskipTests

# terminal 1 — notification service (gRPC on :9090)
java -jar notification-service/target/notification-service-*.jar

# terminal 2 — main service on :8080, against Neon (reads the same .env as above) ...
set -a; . ./.env; set +a
java -jar main-service/target/main-service-*.jar

# ... or with no database at all (in-memory H2, data lost on exit):
java -jar main-service/target/main-service-*.jar --spring.profiles.active=h2
```

### What has been verified

- `./mvnw verify` — all unit/integration tests pass (39).
- The full flow against a **real Neon PostgreSQL** with both services running as separate processes: tenant registration, users, login, RBAC, submit → approve, 409 on a second decision, audit rows, cross-tenant 404s, and both notifications arriving at the notification service over gRPC.
- The Docker images / Compose files are validated with `docker compose config`; build and run them with the commands above.

## Configuration

| Variable | Service | Default | Purpose |
|---|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | main | local Postgres | database connection |
| `JWT_SECRET` | main | dev-only value | HS256 key, **≥ 32 bytes** — always override outside local dev |
| `JWT_TTL` | main | `1h` | token lifetime |
| `NOTIFICATION_HOST`, `NOTIFICATION_PORT` | main | `localhost:9090` | where to reach the notification service |
| `GRPC_PORT` | notification | `9090` | gRPC listen port |

## Known limitations

Deliberate scope cuts, documented rather than hidden (details in [docs/architecture.md](docs/architecture.md)):

- Tenant isolation is enforced in the application layer, not by Postgres row-level security.
- Notifications are best-effort: no outbox/retry, so one can be lost if the main service crashes right after commit or the notification service is down.
- JWTs are not revocable and there are no refresh tokens; a role change applies once the old token expires.
- No rate limiting or account lockout on login.
