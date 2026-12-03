# API walkthrough

Base URL `http://localhost:8080`. Interactive docs: `/swagger-ui.html` (OpenAPI JSON at `/v3/api-docs`).
All endpoints except `/api/auth/**` and `/actuator/health` need `Authorization: Bearer <token>`.

Errors are `application/problem+json`:

```json
{ "status": 400, "detail": "Validation failed", "errors": { "slug": "must be 3-50 letters, digits or dashes" } }
```

| Status | Meaning |
|---|---|
| 400 | validation error / missing reject comment |
| 401 | missing, invalid, expired or revoked token (logged out / deactivated); bad login; bad refresh token |
| 403 | role not allowed, or deciding your own request |
| 404 | not found **or belongs to another tenant** |
| 409 | slug/e-mail taken, request already decided, concurrent modification |
| 429 | login locked after repeated failures, or too many `/api/auth/**` calls from one IP; see the `Retry-After` header (seconds) |

## End-to-end example

```bash
H='Content-Type: application/json'
API=localhost:8080/api

# --- Admin: create the tenant and two colleagues ---------------------------------------------
ADMIN=$(curl -s $API/auth/register-tenant -H "$H" -d '{
  "tenantName":"Acme","slug":"acme","adminEmail":"admin@acme.com",
  "adminFullName":"Ada Admin","password":"password123"}' | jq -r .accessToken)

curl -s $API/users -H "$H" -H "Authorization: Bearer $ADMIN" -d '{
  "email":"mia@acme.com","fullName":"Mia Manager","password":"password123","role":"MANAGER"}'
curl -s $API/users -H "$H" -H "Authorization: Bearer $ADMIN" -d '{
  "email":"eve@acme.com","fullName":"Eve Employee","password":"password123","role":"EMPLOYEE"}'

# --- Log in as each of them -------------------------------------------------------------------
login() { curl -s $API/auth/login -H "$H" \
  -d "{\"tenantSlug\":\"acme\",\"email\":\"$1\",\"password\":\"password123\"}" | jq -r .accessToken; }
MGR=$(login mia@acme.com); EMP=$(login eve@acme.com)

# --- Employee submits a leave request ---------------------------------------------------------
RID=$(curl -s $API/requests -H "$H" -H "Authorization: Bearer $EMP" -d '{
  "type":"LEAVE","title":"Summer break","startDate":"2030-07-01","endDate":"2030-07-10"}' | jq -r .id)

# --- Manager approves (or: POST .../reject with {"comment":"..."} — comment is required) -------
curl -s -X POST $API/requests/$RID/approve -H "$H" -H "Authorization: Bearer $MGR" \
  -d '{"comment":"Enjoy!"}'

# --- Audit trail --------------------------------------------------------------------------------
curl -s $API/requests/$RID/audit -H "Authorization: Bearer $EMP" | jq
```

The audit response:

```json
[
  { "fromStatus": null,        "toStatus": "SUBMITTED", "actorEmail": "eve@acme.com", "comment": null,      "createdAt": "…" },
  { "fromStatus": "SUBMITTED", "toStatus": "APPROVED",  "actorEmail": "mia@acme.com", "comment": "Enjoy!", "createdAt": "…" }
]
```

Check the notification service received both events:

```bash
docker compose logs notification-service | grep NOTIFICATION
```

## Endpoint reference

### Auth

Access tokens live 15 minutes. Keep the `refreshToken` and call `/api/auth/refresh` before/after the access token expires. Refresh tokens are **single-use**: each refresh returns a new one, and replaying an old one revokes the whole session family.

| Method & path | Auth | Body | Result |
|---|---|---|---|
| `POST /api/auth/register-tenant` | public | `tenantName, slug (3-50 [a-z0-9-]), adminEmail, adminFullName, password (8-72)` | `201` `{accessToken, tokenType, expiresInSeconds, refreshToken, tenantId, userId, role}` |
| `POST /api/auth/login` | public | `tenantSlug, email, password` | `200` same shape; `429` after 5 failed attempts |
| `POST /api/auth/refresh` | public | `refreshToken` | `200` same shape (new pair); `401` if invalid, expired, revoked or already used |
| `POST /api/auth/logout` | bearer | — | `204`; all of the caller's access and refresh tokens stop working immediately |

```bash
# renew a session
curl -s $API/auth/refresh -H "$H" -d "{\"refreshToken\":\"$REFRESH\"}"
```

### Users (ADMIN)

| Method & path | Body | Result |
|---|---|---|
| `POST /api/users` | `email, fullName, password, role (EMPLOYEE\|MANAGER\|ADMIN)` | `201` user |
| `GET /api/users` | — | users of the caller's tenant |
| `PATCH /api/users/{id}` | `role` and/or `active` | updated user. Takes effect on that user's next request (their existing token keeps working but with the new role; `active:false` kills all their tokens and blocks login). You can't change yourself (400). |

### Requests

| Method & path | Who | Notes |
|---|---|---|
| `POST /api/requests` | anyone | `type` = `LEAVE` (needs `startDate`, `endDate` ≥ start) or `EXPENSE` (needs `amount` > 0); `title` required; `description` optional |
| `GET /api/requests?status=&page=&size=` | anyone | employees: own; manager/admin: whole tenant; newest first; `size` ≤ 100 |
| `GET /api/requests/{id}` | anyone | employees: own only (else 404) |
| `POST /api/requests/{id}/approve` | MANAGER, ADMIN | body `{"comment": "..."}` optional; not own request |
| `POST /api/requests/{id}/reject` | MANAGER, ADMIN | body `{"comment": "..."}` **required**; not own request |
| `GET /api/requests/{id}/audit` | anyone who can see the request | oldest first |

### Audit (ADMIN)

| Method & path | Result |
|---|---|
| `GET /api/audit-logs?page=&size=` | tenant-wide, newest first (`size` ≤ 200) |

### Health

`GET /actuator/health` (public).
