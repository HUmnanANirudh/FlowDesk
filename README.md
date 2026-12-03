# FlowDesk

[![CI](https://github.com/HUmnanANirudh/FlowDesk/actions/workflows/ci.yml/badge.svg)](https://github.com/HUmnanANirudh/FlowDesk/actions/workflows/ci.yml)

FlowDesk is a backend for approval workflows. Companies (called tenants) handle **leave** and **expense** requests. Employees submit them. Managers and admins approve or reject them. The system records every status change in an **audit trail**. A separate service sends notifications. The main service calls it over **gRPC**.

**Stack:** Java 21, Spring Boot 3.4, PostgreSQL, Spring Security (JWT), Flyway, gRPC, Docker Compose.

```
 clients --HTTP + JWT--> main-service --JDBC--> PostgreSQL
                              |
                              +-- gRPC SendNotification (outbox, retried) --> notification-service
```

## Quick start

You need Docker with the Compose plugin.

```bash
docker compose up --build
```

This starts PostgreSQL, the notification service and the main service. Flyway creates the database tables on the first start.

- API: <http://localhost:8080>
- Swagger UI: <http://localhost:8080/swagger-ui.html>
- Health check: `/actuator/health`
- To set your own `JWT_SECRET` or `POSTGRES_PASSWORD`, copy `.env.example` to `.env`. Compose reads it.

Try it (you need `jq`):

```bash
# 1. Create a tenant and its first admin
TOKEN=$(curl -s localhost:8080/api/auth/register-tenant -H 'Content-Type: application/json' -d '{
  "tenantName":"Acme","slug":"acme","adminEmail":"admin@acme.com",
  "adminFullName":"Ada Admin","password":"password123"}' | jq -r .accessToken)

# 2. Submit a request. Nobody can approve their own request.
#    docs/api.md shows the full employee-to-manager flow.
curl -s localhost:8080/api/requests -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"type":"EXPENSE","title":"Conference ticket","amount":450.00}'
```

- [docs/api.md](docs/api.md) has a full walkthrough of every endpoint.
- [docs/architecture.md](docs/architecture.md) explains the design and its trade-offs.

## Features

| Area | What it does |
|---|---|
| **Multi-tenancy** | Every row has a `tenant_id`. The tenant comes only from the verified JWT, never from the URL or body. Every query filters by it. Another tenant's data returns "404 Not Found", even for that tenant's admin. |
| **Login** | `POST /api/auth/register-tenant` creates a tenant and its admin. `POST /api/auth/login` takes a tenant slug, an email and a password. It returns an access token and a refresh token. The access token is an HS256 JWT that lasts 15 minutes. It holds the claims `sub`, `tenant_id`, `role`, `email` and `tv`. `POST /api/auth/refresh` swaps a refresh token for a new pair. `POST /api/auth/logout` ends all of the user's sessions. Passwords use BCrypt. |
| **Revocation** | Each request is checked against the user's row in the database. If an admin deactivates a user, changes a role, or the user logs out, it takes effect on the next request. The role comes from the database, not the token. The database stores refresh tokens only as hashes. Each refresh token works once. If someone reuses a spent token, the system revokes the whole session. |
| **Brute-force protection** | Five failed logins for one tenant and email lock that login for 15 minutes (`429` with `Retry-After`). The lock uses a hash of the tenant and email, so unknown accounts behave the same as real ones. The API also limits `POST /api/auth/**` to 30 requests per minute for each client IP. |
| **Roles** | An `EMPLOYEE` submits requests and sees only their own. A `MANAGER` also sees every request in the tenant and approves or rejects them. An `ADMIN` also manages users and reads the audit log of the whole tenant. |
| **Workflow** | `SUBMITTED` becomes `APPROVED` or `REJECTED`. A decided request cannot change again (409). You cannot decide your own request (403). A rejection needs a comment (400). Optimistic locking stops two people from deciding the same request at once (409). |
| **Audit trail** | Each status change, including creation, adds one row to the append-only `audit_logs` table. It records who made the change, the old and new status, the comment and the time. It uses the same transaction as the change, so the two always agree. |
| **Notifications** | A status change writes a row to a transactional outbox in the same transaction. A crash after the commit cannot lose it. A background relay sends each row to the notification service over gRPC with a 2 second deadline. If a send fails, it retries with exponential backoff, up to 10 attempts. Then it marks the row `FAILED`. Delivery happens at least once. Each call carries an idempotency key, and the notification service ignores repeats. A notification failure never fails or slows an approval. |

## Who can do what

| Endpoint | Employee | Manager | Admin |
|---|:-:|:-:|:-:|
| `POST /api/requests` (submit) | yes | yes | yes |
| `GET /api/requests`, `/{id}`, `/{id}/audit` | own only | whole tenant | whole tenant |
| `POST /api/requests/{id}/approve` and `/reject` | no | yes (not own) | yes (not own) |
| `GET`, `POST`, `PATCH /api/users` (create, change role, deactivate) | no | no | yes |
| `GET /api/audit-logs` | no | no | yes |

## The gRPC contract

[`proto/src/main/proto/notification.proto`](proto/src/main/proto/notification.proto) defines one call. Both services share it through the `flowdesk-proto` Maven module. Maven generates the stubs at build time.

```proto
service NotificationService {
  rpc SendNotification(SendNotificationRequest) returns (SendNotificationResponse);
}
```

The notification service checks the request and logs one line: `NOTIFICATION id=... tenant=... request=... to=... subject=...`. To send real email or SMS, change the `deliver()` method.

## Project layout

```
proto/                  gRPC contract (.proto) and generated stubs
main-service/           REST API, JPA, Flyway migrations, security, workflow, audit, gRPC client
notification-service/   gRPC server with the single SendNotification method
docs/                   architecture notes and API walkthrough
docker-compose.yml      postgres, notification-service and main-service
```

## Testing

```bash
./mvnw verify    # runs all tests; needs only JDK 21, no Docker
```

| Layer | What it covers | How |
|---|---|---|
| Unit | The status rules and role rules | Plain JUnit |
| Integration (main service) | Login, forged and expired JWTs, roles, the full workflow, audit rows, input checks, **tenant isolation**, the **outbox** (durability, retries with one idempotency key, dead letters, atomicity), **tokens** (rotation, reuse detection, instant role change, deactivation and logout), **login lockout and rate limits** | `@SpringBootTest` and MockMvc on in-memory H2 (PostgreSQL mode) with the real Flyway migrations |
| gRPC | The client against a real server over TCP (success, service down, deadline exceeded). The server over in-process and TCP channels. | grpc-java |

CI (`.github/workflows/ci.yml`) runs `./mvnw verify` on every push.

### Run without Docker

You need JDK 21. You can use your own PostgreSQL or the in-memory H2 database.

```bash
./mvnw -q package -DskipTests

# Terminal 1: notification service (gRPC on port 9090)
java -jar notification-service/target/notification-service-*.jar

# Terminal 2: main service on port 8080 with in-memory H2 (data is lost on exit)
java -jar main-service/target/main-service-*.jar --spring.profiles.active=h2

# Or use your own PostgreSQL (defaults: localhost:5432, database, user and password "flowdesk")
DB_URL=jdbc:postgresql://localhost:5432/flowdesk DB_USER=flowdesk DB_PASSWORD=flowdesk \
  java -jar main-service/target/main-service-*.jar
```

### What was checked

- All 67 unit and integration tests pass. They run on in-memory H2 (PostgreSQL mode) with the real Flyway migrations.
- Both services ran as separate processes. The full flow worked: tenant registration, users, login, roles, submit and approve, a 409 on a second decision, audit rows, 404s across tenants, and both notifications reaching the notification service over gRPC.
- With both services running, a request submitted while the notification service was **down** arrived after the service came back (outbox and retry). Replaying a refresh token gave 401. A deactivated user's old token gave 401. The sixth login after five failures gave 429 with `Retry-After`.
- Flyway and the Hibernate schema check also passed once on a real PostgreSQL 18 server.
- `docker compose config` accepts the Docker images and the Compose file. Nobody has built or run the containers yet. If `docker compose up --build` fails, please report it.

## Configuration

| Variable | Service | Default | Purpose |
|---|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | main | local PostgreSQL | Database connection |
| `JWT_SECRET` | main | a development value | HS256 key, at least 32 bytes. Always change it outside local development. |
| `JWT_TTL` | main | `15m` | Access token lifetime |
| `REFRESH_TTL` | main | `7d` | Refresh token lifetime |
| `LOGIN_MAX_FAILURES` | main | `5` | Failed logins before a tenant and email lock for 15 minutes |
| `AUTH_RATE_LIMIT` | main | `30` | `POST /api/auth/**` requests per client IP per minute (`0` or less turns it off) |
| `NOTIFICATION_HOST`, `NOTIFICATION_PORT` | main | `localhost:9090` | Address of the notification service |
| `GRPC_PORT` | notification | `9090` | gRPC port |

The outbox retry settings are under `notification.outbox.*` in `main-service/src/main/resources/application.yml`. They are `poll-interval`, `base-backoff`, `max-backoff`, `max-attempts` and `batch-size`.

## Known limits

We left these out on purpose. [docs/architecture.md](docs/architecture.md) has more detail.

- The application code enforces tenant isolation. PostgreSQL row-level security does not.
- Notifications arrive at least once. The notification service remembers idempotency keys in memory only. If it restarts, it may send a notification twice. Rows that use up all their retries stay `FAILED` in `outbox_notifications` until someone queues them again. No admin endpoint does this yet.
- The IP rate limiter keeps its counts in memory in each instance. With several instances, put a shared limiter (a gateway or Redis) in front. Behind a reverse proxy, set `server.forward-headers-strategy` so the limiter sees the real client IP.
- Each authenticated request reads one user row by primary key. This is what makes revocation instant. Add a short cache if it ever becomes slow.
- Tokens use HS256 with a shared secret. If other services must verify tokens on their own, switch to RS256 and JWKS.
