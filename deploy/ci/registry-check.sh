#!/usr/bin/env bash
# registry-check.sh — task 21: the public page of a diploma (opened from its QR code) reveals
# the minimum, shows a revocation at once, and stops a client that tries ids.
#
# Usage: API=... PASSWORD=... PGHOST=... PGUSER=... PGPASSWORD=... [INSECURE=1] deploy/ci/registry-check.sh
#   Account expected (CI): ci-issuer (ISSUER, supcom) with $PASSWORD.
#   Uses the whole per-client budget of the registry (30 lookups): run it before the restart.
set -uo pipefail

: "${API:?API base URL required}"
: "${PASSWORD:?PASSWORD required}"
CURL=(curl -sS --max-time 20)
[ "${INSECURE:-0}" = "1" ] && CURL+=(-k)
PSQL=(psql -v ON_ERROR_STOP=1 -qtAX)

failures=0
pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }
expect() { [ "$3" = "$2" ] && pass "$1 ($3)" || fail "$1: expected $2, got $3"; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
lookup() {   # id -> body in $TMP/out, headers in $TMP/headers, prints the status
    "${CURL[@]}" -o "$TMP/out" -D "$TMP/headers" -w '%{http_code}' "$API/registry/$1"
}

hash=$(printf '%s' "$PASSWORD" | openssl dgst -sha3-224 | awk '{print $NF}')
token=$("${CURL[@]}" -X POST "$API/auth/login" -H 'Content-Type: application/json' \
        -d "{\"login\":\"ci-issuer\",\"password\":\"$hash\"}" | jq -r .access_token)
[ -n "$token" ] && [ "$token" != null ] || { echo "FAIL  login"; exit 1; }
holder=CI-REG-0001
# Task 9: the answer is the sealed PDF; the diploma id comes in the Diploma-Id header.
id=$("${CURL[@]}" -X POST "$API/diplomas" -H 'Content-Type: application/json' -H "Authorization: Bearer $token" \
     -d "{\"name\":\"Awa Koné\",\"title\":\"Master\",\"year\":2026,\"issuedOn\":\"2026-07-15\",\"holderId\":\"$holder\"}" \
     -D - -o /dev/null | grep -i '^diploma-id:' | tr -d '\r' | awk '{print $2}')
[[ "$id" =~ ^[0-9a-f-]{36}$ ]] || { echo "FAIL  issuance"; exit 1; }

echo "== Public page of a diploma: the minimum, no account needed"
expect "known diploma" 200 "$(lookup "$id")"
jq -e '(keys == ["institution","state","title","year"]) and .state == "VALID" and .title == "Master" and .year == 2026' \
    "$TMP/out" >/dev/null && pass "institution, title, year and state only" || fail "unexpected answer: $(cat "$TMP/out")"
grep -q "$holder" "$TMP/out" && fail "the holder is revealed" || pass "the holder is never revealed"
grep -qi '^cache-control: no-store' "$TMP/headers" && pass "never cached" || fail "cacheable answer"

echo "== Revocation shows at once"
# Task 11: through the route, as an institution does it (the database also dates it).
expect "revoked by its institution" 204 "$("${CURL[@]}" -X POST -o /dev/null -w '%{http_code}' \
        -H "Authorization: Bearer $token" "$API/diplomas/$id/revocation")"
lookup "$id" >/dev/null
[ "$(jq -r .state "$TMP/out")" = REVOKED ] && pass "revoked diploma says so" || fail "revocation not shown"

echo "== Unknown or malformed ids: one bare 404, recorded"
expect "unknown id" 404 "$(lookup "$(cat /proc/sys/kernel/random/uuid)")"
expect "malformed id" 404 "$(lookup "not-a-diploma-id")"
n=$("${PSQL[@]}" -c "SELECT count(*) FROM audit_event WHERE event_type = 'REGISTRY_LOOKUP' AND outcome = 'FAILURE' AND occurred_at > now() - interval '1 minute'")
[ "$n" -ge 2 ] && pass "misses recorded for the intrusion detector ($n)" || fail "misses not recorded"

echo "== A script is stopped"
# 4 lookups done; the limit is 30 per client in 5 minutes: the 31st must be refused.
statuses=""
for _ in $(seq 27); do statuses+="$(lookup "$id") "; done
[ "$(tr ' ' '\n' <<<"$statuses" | grep -c 200)" = 26 ] && pass "honest use up to the limit" || fail "refused too early: $statuses"
expect "beyond the per-client limit" 429 "$(lookup "$id")"
grep -qi '^retry-after: [0-9]' "$TMP/headers" && pass "Retry-After given" || fail "no Retry-After"

echo
if [ "$failures" -eq 0 ]; then echo "All registry checks passed."; else echo "$failures check(s) failed."; exit 1; fi
