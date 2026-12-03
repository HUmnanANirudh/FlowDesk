#!/usr/bin/env bash
# End-to-end smoke test over real HTTP against a running FlowDesk stack.
#
#   BASE_URL                 main-service URL            (default http://localhost:8080)
#   NOTIFICATION_LOG_CMD     optional command that prints the notification service log;
#                            if set, the script also proves the gRPC hop delivered the
#                            notifications (e.g. "docker compose logs notification-service")
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
SLUG="e2e-$(date +%s)-$RANDOM"
PASS="password123"
FAILS=0

req() { # method url token [json-body] -> prints "<http_status> <body>"
  local method=$1 url=$2 token=$3 body=${4-}
  local args=(-s -o /tmp/e2e_body.$$ -w '%{http_code}' -X "$method" "$BASE_URL$url" -H 'Content-Type: application/json')
  [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
  [ -n "$body" ] && args+=(-d "$body")
  local code; code=$(curl "${args[@]}")
  echo "$code $(cat /tmp/e2e_body.$$)"
}
check() { # description expected actual
  if [ "$2" == "$3" ]; then echo "  ok   $1"; else echo "  FAIL $1 (expected $2, got $3)"; FAILS=$((FAILS+1)); fi
}
status() { echo "${1%% *}"; }
json()   { echo "${1#* }" | jq -r "$2"; }
trap 'rm -f /tmp/e2e_body.$$' EXIT

echo "Waiting for $BASE_URL ..."
for i in $(seq 1 90); do
  curl -sf "$BASE_URL/actuator/health" >/dev/null && break
  [ "$i" == 90 ] && { echo "main-service did not become healthy"; exit 1; }
  sleep 2
done

echo "1. Tenants, users and login"
A=$(req POST /api/auth/register-tenant "" "{\"tenantName\":\"Acme\",\"slug\":\"$SLUG-a\",\"adminEmail\":\"admin@a.com\",\"adminFullName\":\"Ada Admin\",\"password\":\"$PASS\"}")
check "register tenant A" 201 "$(status "$A")"
A_ADMIN=$(json "$A" .accessToken)
B=$(req POST /api/auth/register-tenant "" "{\"tenantName\":\"Globex\",\"slug\":\"$SLUG-b\",\"adminEmail\":\"admin@b.com\",\"adminFullName\":\"Bob Admin\",\"password\":\"$PASS\"}")
check "register tenant B" 201 "$(status "$B")"
B_ADMIN=$(json "$B" .accessToken)

check "create manager"  201 "$(status "$(req POST /api/users "$A_ADMIN" "{\"email\":\"mia@a.com\",\"fullName\":\"Mia Manager\",\"password\":\"$PASS\",\"role\":\"MANAGER\"}")")"
check "create employee" 201 "$(status "$(req POST /api/users "$A_ADMIN" "{\"email\":\"eve@a.com\",\"fullName\":\"Eve Employee\",\"password\":\"$PASS\",\"role\":\"EMPLOYEE\"}")")"
MGR=$(json "$(req POST /api/auth/login "" "{\"tenantSlug\":\"$SLUG-a\",\"email\":\"mia@a.com\",\"password\":\"$PASS\"}")" .accessToken)
EMP=$(json "$(req POST /api/auth/login "" "{\"tenantSlug\":\"$SLUG-a\",\"email\":\"eve@a.com\",\"password\":\"$PASS\"}")" .accessToken)
check "wrong password rejected" 401 "$(status "$(req POST /api/auth/login "" "{\"tenantSlug\":\"$SLUG-a\",\"email\":\"eve@a.com\",\"password\":\"nope-nope\"}")")"
check "no token rejected"       401 "$(status "$(req GET /api/requests "")")"
check "employee cannot add users" 403 "$(status "$(req POST /api/users "$EMP" "{\"email\":\"x@a.com\",\"fullName\":\"X\",\"password\":\"$PASS\",\"role\":\"ADMIN\"}")")"

echo "2. Approval workflow"
R=$(req POST /api/requests "$EMP" '{"type":"LEAVE","title":"Summer break","startDate":"2030-07-01","endDate":"2030-07-10"}')
check "employee submits leave" 201 "$(status "$R")"
RID=$(json "$R" .id)
check "status is SUBMITTED" SUBMITTED "$(json "$R" .status)"
check "employee cannot approve" 403 "$(status "$(req POST /api/requests/$RID/approve "$EMP" '{}')")"
check "reject needs a comment"  400 "$(status "$(req POST /api/requests/$RID/reject "$MGR" '{}')")"
D=$(req POST /api/requests/$RID/approve "$MGR" '{"comment":"Enjoy!"}')
check "manager approves" 200 "$(status "$D")"
check "status is APPROVED" APPROVED "$(json "$D" .status)"
check "second decision conflicts" 409 "$(status "$(req POST /api/requests/$RID/reject "$MGR" '{"comment":"too late"}')")"

echo "3. Audit trail"
AUD=$(req GET /api/requests/$RID/audit "$EMP")
check "audit has 2 rows" 2 "$(json "$AUD" 'length')"
check "row 1: null -> SUBMITTED" "null SUBMITTED eve@a.com" "$(json "$AUD" '.[0] | "\(.fromStatus) \(.toStatus) \(.actorEmail)"')"
check "row 2: SUBMITTED -> APPROVED by manager" "SUBMITTED APPROVED mia@a.com" "$(json "$AUD" '.[1] | "\(.fromStatus) \(.toStatus) \(.actorEmail)"')"
check "admin sees tenant audit log" 2 "$(json "$(req GET /api/audit-logs "$A_ADMIN")" .totalItems)"

echo "4. Tenant isolation"
check "tenant B cannot read A's request"    404 "$(status "$(req GET /api/requests/$RID "$B_ADMIN")")"
check "tenant B cannot approve A's request" 404 "$(status "$(req POST /api/requests/$RID/approve "$B_ADMIN" '{}')")"
check "tenant B sees no requests"             0 "$(json "$(req GET /api/requests "$B_ADMIN")" .totalItems)"

if [ -n "${NOTIFICATION_LOG_CMD:-}" ]; then
  echo "5. Notifications delivered over gRPC"
  sleep 2
  LOG=$(eval "$NOTIFICATION_LOG_CMD")
  check "'submitted' notification delivered" 1 "$(echo "$LOG" | grep -c "request=$RID.*to=eve@a.com.*Request submitted" || true)"
  check "'approved' notification delivered"  1 "$(echo "$LOG" | grep -c "request=$RID.*to=eve@a.com.*Request approved" || true)"
fi

echo
if [ "$FAILS" -eq 0 ]; then echo "E2E PASSED"; else echo "E2E FAILED ($FAILS checks)"; exit 1; fi
