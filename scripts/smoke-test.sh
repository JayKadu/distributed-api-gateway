#!/usr/bin/env bash
# End-to-end smoke test against a running stack (docker compose up).
# Checks auth, routing, distributed rate limiting across replicas, RBAC, and metrics scraping.
# Usage: scripts/smoke-test.sh [base_url]   (default http://localhost:8080)
set -euo pipefail

BASE="${1:-http://localhost:8080}"
PROM="${PROM_URL:-http://localhost:9090}"
FAILURES=0

pass() { echo "  ✅ $1"; }
fail() { echo "  ❌ $1"; FAILURES=$((FAILURES + 1)); }
check() { # check <description> <expected> <actual>
  if [ "$2" = "$3" ]; then pass "$1"; else fail "$1 (expected $2, got $3)"; fi
}
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
login() { # login <username> <password> [tier] -> prints access token
  curl -sf -X POST "$BASE/auth/login" -H 'Content-Type: application/json' \
    -d "{\"username\":\"$1\",\"password\":\"$2\",\"tier\":\"${3:-free}\"}" |
    python3 -c 'import json,sys; print(json.load(sys.stdin)["accessToken"])'
}

echo "Waiting for gateway at $BASE ..."
for _ in $(seq 1 60); do
  [ "$(status -X POST "$BASE/auth/login" -H 'Content-Type: application/json' -d '{}')" != "000" ] && break
  sleep 2
done

echo "Authentication"
check "request without token is rejected" 401 "$(status "$BASE/api/users/items")"
check "garbage token is rejected" 401 "$(status "$BASE/api/users/items" -H 'Authorization: Bearer nope')"
check "wrong password is rejected" 401 "$(status -X POST "$BASE/auth/login" -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"wrong"}')"

echo "Routing"
BOB=$(login bob bob123)
for svc in users orders products; do
  check "/api/$svc is routed to the $svc service" 200 "$(status "$BASE/api/$svc/items" -H "Authorization: Bearer $BOB")"
done

echo "Authorization"
ALICE=$(login alice alice123)
ADMIN=$(login admin admin123)
check "non-admin cannot read /admin/config" 403 "$(status "$BASE/admin/config" -H "Authorization: Bearer $ALICE")"
check "admin can read /admin/config" 200 "$(status "$BASE/admin/config" -H "Authorization: Bearer $ADMIN")"

echo "Distributed rate limiting (free tier: burst 10)"
USER_TOKEN=$(login "smoke-$RANDOM$RANDOM" demo free)
OK=0; LIMITED=0; INSTANCES=""
for _ in $(seq 1 25); do
  HEADERS=$(curl -s -o /dev/null -D - "$BASE/api/orders/items" -H "Authorization: Bearer $USER_TOKEN" | tr -d '\r')
  CODE=$(echo "$HEADERS" | awk 'NR==1{print $2}')
  INSTANCES="$INSTANCES $(echo "$HEADERS" | awk 'tolower($1)=="x-gateway-instance:"{print $2}')"
  [ "$CODE" = 200 ] && OK=$((OK + 1))
  [ "$CODE" = 429 ] && LIMITED=$((LIMITED + 1))
done
DISTINCT=$(echo "$INSTANCES" | tr ' ' '\n' | grep -v '^$' | sort -u | wc -l | tr -d ' ')
# Burst of 10 plus at most a token or two refilled during the loop.
if [ "$OK" -ge 10 ] && [ "$OK" -le 13 ]; then pass "allowed $OK of 25 (limit enforced)"; else fail "allowed $OK of 25, expected 10-13"; fi
if [ "$LIMITED" -ge 12 ]; then pass "$LIMITED requests got 429"; else fail "only $LIMITED requests got 429"; fi
if [ "$DISTINCT" -ge 2 ]; then pass "traffic spread over $DISTINCT gateway instances, limit still shared"; else fail "only $DISTINCT gateway instance seen"; fi

echo "Observability"
UP=""
for _ in $(seq 1 15); do
  UP=$(curl -s "$PROM/api/v1/query" --data-urlencode 'query=count(up{job="gateway"} == 1)' |
    python3 -c 'import json,sys; r=json.load(sys.stdin)["data"]["result"]; print(r[0]["value"][1] if r else 0)' || echo 0)
  [ "$UP" -ge 3 ] 2>/dev/null && break
  sleep 2
done
if [ "${UP:-0}" -ge 3 ] 2>/dev/null; then pass "Prometheus scrapes $UP gateway instances"; else fail "Prometheus sees ${UP:-0} gateway instances"; fi

echo
if [ "$FAILURES" -eq 0 ]; then echo "Smoke test passed"; else echo "Smoke test FAILED ($FAILURES checks)"; exit 1; fi
