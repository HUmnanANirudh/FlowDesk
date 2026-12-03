# API guide

Base URL: `http://localhost:8080`. Interactive docs: `/swagger-ui.html` (OpenAPI JSON at `/v3/api-docs`).

Every endpoint needs the header `Authorization: Bearer <token>`, except `POST /api/auth/register-tenant`, `/login` and `/refresh`, and `/actuator/health`.

Errors use `application/problem+json`:

```json
{ "status": 400, "detail": "Validation failed", "errors": { "slug": "must be 3-50 letters, digits or dashes" } }
```

| Status | Meaning |
|---|---|
| 400 | Invalid input, or a rejection without a comment |
| 401 | Missing, invalid, expired or revoked token (after logout or deactivation); wrong login; bad refresh token |
| 403 | Your role does not allow this, or you tried to decide your own request |
| 404 | Not found, **or it belongs to another tenant** |
| 409 | Slug or email already taken, request already decided, or two changes at once |
| 429 | The login is locked after repeated failures, or one IP sent too many `/api/auth/**` requests. The `Retry-After` header gives the wait in seconds. |

## Example: from tenant to audit trail

```bash
H='Content-Type: application/json'
API=localhost:8080/api

# Admin: create the tenant and two colleagues
ADMIN=$(curl -s $API/auth/register-tenant -H "$H" -d '{
  "tenantName":"Acme","slug":"acme","adminEmail":"admin@acme.com",
  "adminFullName":"Ada Admin","password":"password123"}' | jq -r .accessToken)

curl -s $API/users -H "$H" -H "Authorization: Bearer $ADMIN" -d '{
  "email":"mia@acme.com","fullName":"Mia Manager","password":"password123","role":"MANAGER"}'
curl -s $API/users -H "$H" -H "Authorization: Bearer $ADMIN" -d '{
  "email":"eve@acme.com","fullName":"Eve Employee","password":"password123","role":"EMPLOYEE"}'

# Log in as each of them
login() { curl -s $API/auth/login -H "$H" \
  -d "{\"tenantSlug\":\"acme\",\"email\":\"$1\",\"password\":\"password123\"}" | jq -r .accessToken; }
MGR=$(login mia@acme.com); EMP=$(login eve@acme.com)

# The employee submits a leave request
RID=$(curl -s $API/requests -H "$H" -H "Authorization: Bearer $EMP" -d '{
  "type":"LEAVE","title":"Summer break","startDate":"2030-07-01","endDate":"2030-07-10"}' | jq -r .id)

# The manager approves. To reject, call .../reject instead; a rejection needs a comment.
curl -s -X POST $API/requests/$RID/approve -H "$H" -H "Authorization: Bearer $MGR" \
  -d '{"comment":"Enjoy!"}'

# Read the audit trail
curl -s $API/requests/$RID/audit -H "Authorization: Bearer $EMP" | jq
```

The audit response:

```json
[
  { "fromStatus": null,        "toStatus": "SUBMITTED", "actorEmail": "eve@acme.com", "comment": null,      "createdAt": "..." },
  { "fromStatus": "SUBMITTED", "toStatus": "APPROVED",  "actorEmail": "mia@acme.com", "comment": "Enjoy!", "createdAt": "..." }
]
```

To check that the notification service got both events:

```bash
docker compose logs notification-service | grep NOTIFICATION
```

## Endpoint reference

### Auth

An access token lasts 15 minutes. Keep the `refreshToken` and call `/api/auth/refresh` to get a new pair. Each refresh token works **once**. A refresh returns a new one. If someone replays an old one, the service revokes the whole session.

| Method and path | Auth | Body | Result |
|---|---|---|---|
| `POST /api/auth/register-tenant` | none | `tenantName`, `slug` (3-50 characters of `a-z`, `0-9`, `-`), `adminEmail`, `adminFullName`, `password` (8-72 characters) | `201` with `{accessToken, tokenType, expiresInSeconds, refreshToken, tenantId, userId, role}` |
| `POST /api/auth/login` | none | `tenantSlug`, `email`, `password` | `200` with the same fields; `429` after 5 failed attempts |
| `POST /api/auth/refresh` | none | `refreshToken` | `200` with a new pair; `401` if the token is invalid, expired, revoked or already used |
| `POST /api/auth/logout` | bearer | none | `204`. All access and refresh tokens of the caller stop working at once. |

```bash
# Renew a session
curl -s $API/auth/refresh -H "$H" -d "{\"refreshToken\":\"$REFRESH\"}"
```

### Users (admin only)

| Method and path | Body | Result |
|---|---|---|
| `POST /api/users` | `email`, `fullName`, `password`, `role` (`EMPLOYEE`, `MANAGER` or `ADMIN`) | `201` with the user |
| `GET /api/users` | none | The users of the caller's tenant |
| `PATCH /api/users/{id}` | `role` and/or `active` | The updated user. It takes effect on that user's next request. The old token keeps working but carries the new role. `active: false` stops all their tokens and blocks login. You cannot change yourself (400). |

### Requests

| Method and path | Who | Notes |
|---|---|---|
| `POST /api/requests` | anyone | `type` is `LEAVE` (needs `startDate` and an `endDate` on or after it) or `EXPENSE` (needs `amount` above 0). `title` is required. `description` is optional. |
| `GET /api/requests?status=&page=&size=` | anyone | Employees see their own. Managers and admins see the whole tenant. Newest first. `size` is at most 100. |
| `GET /api/requests/{id}` | anyone | Employees see only their own (others get 404). |
| `POST /api/requests/{id}/approve` | manager, admin | Optional body `{"comment": "..."}`. Not your own request. |
| `POST /api/requests/{id}/reject` | manager, admin | Body `{"comment": "..."}` is **required**. Not your own request. |
| `GET /api/requests/{id}/audit` | anyone who can see the request | Oldest first. |

### Audit (admin only)

| Method and path | Result |
|---|---|
| `GET /api/audit-logs?page=&size=` | The audit log of the whole tenant, newest first. `size` is at most 200. |

### Health

`GET /actuator/health` (no token needed).
