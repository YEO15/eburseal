#!/usr/bin/env bash
# staff-check.sh — task 16: an institution's administrator manages the issuers of HIS
# institution only, and a disabled issuer loses access at once (even with a valid token).
#
# Usage: API=... PASSWORD=... PGHOST=... PGUSER=... PGPASSWORD=... [INSECURE=1] deploy/ci/staff-check.sh
#   Account expected (CI): ci-admin (ADMINISTRATEUR) with $PASSWORD. Two institutions are
#   created through the API (task 15). Costs 1 refused login, 1 revoked-token use, 4
#   cross-institution attempts and 3 rejected links: run it before the restart, below the detector's thresholds.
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
sql() { "${PSQL[@]}" -c "$1"; }
sha3() { printf '%s' "$1" | openssl dgst -sha3-224 | awk '{print $NF}'; }
field() { python3 -c 'import json,sys; d=json.load(sys.stdin)
for k in sys.argv[1:]: d=d[k]
print(d)' "$@"; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT

call() {   # METHOD path body token -> $OUT, $STATUS
    local args=(-X "$1" "$API$2" -H 'Content-Type: application/json' -o "$TMP/out" -w '%{http_code}')
    [ -n "$3" ] && args+=(-d "$3")
    [ -n "$4" ] && args+=(-H "Authorization: Bearer $4")
    STATUS=$("${CURL[@]}" "${args[@]}")
    OUT=$(cat "$TMP/out")
}
token_of() {   # login password -> access token (empty if refused)
    call POST /auth/login "{\"login\":\"$1\",\"password\":\"$(sha3 "$2")\"}" ""
    [ "$STATUS" = 200 ] && field access_token <<<"$OUT"
}
activate() {   # link password -> HTTP status
    call POST /activation "{\"token\":\"$1\",\"password\":\"$(sha3 "$2")\"}" ""
    echo "$STATUS"
}
new_institution() {   # id admin-login password -> prints the administrator's token
    call POST /platform/institutions "{\"institutionId\":\"$1\",\"name\":\"Institut $1\",\"adminLogin\":\"$2\"}" "$PLATFORM"
    [ "$STATUS" = 201 ] || { echo "FAIL  cannot create $1 ($STATUS)" >&2; return; }
    [ "$(activate "$(field activation token <<<"$OUT")" "$3")" = 201 ] || { echo "FAIL  cannot activate $2" >&2; return; }
    token_of "$2" "$3"
}

RUN=$(date +%s)
A="ci-a-$RUN"; B="ci-b-$RUN"
PW=$(openssl rand -hex 16)
PLATFORM=$(token_of ci-admin "$PASSWORD")
[ -n "$PLATFORM" ] || { echo "FAIL  ci-admin cannot log in"; exit 1; }
ADMIN_A=$(new_institution "$A" "dir.$A" "$PW")
ADMIN_B=$(new_institution "$B" "dir.$B" "$PW")
[ -n "$ADMIN_A" ] && [ -n "$ADMIN_B" ] || { echo "FAIL  institutions not ready"; exit 1; }

echo "== Only an institution's administrator manages its staff"
call GET /institution/staff "" "$PLATFORM"
expect "platform administrator (not an institution's)" 403 "$STATUS"
call GET /institution/staff "" ""
expect "without token" 401 "$STATUS"

echo "== Invitation of an issuer, activation, login"
call POST /institution/staff/invitations "{\"login\":\"agent.$A\"}" "$ADMIN_A"
expect "invitation by the administrator of A" 201 "$STATUS"
LINK=$(field token <<<"$OUT")
call GET /institution/staff "" "$ADMIN_A"
grep -q "\"agent.$A\"" <<<"$OUT" && pass "pending invitation listed" || fail "invitation not listed"
grep -q '"token"' <<<"$OUT" && fail "listing reveals a link" || pass "listing never reveals a link"
expect "issuer activates his link" 201 "$(activate "$LINK" "$PW")"
ISSUER=$(token_of "agent.$A" "$PW")
[ -n "$ISSUER" ] && pass "issuer of A logs in" || fail "issuer of A cannot log in"
[ "$(sql "SELECT role || ':' || institution_id FROM account WHERE login = 'agent.$A'")" = "ISSUER:$A" ] \
    && pass "account bound to A with role ISSUER" || fail "wrong role or institution"
call GET /institution/staff "" "$ISSUER"
expect "an issuer cannot manage staff" 403 "$STATUS"

echo "== Isolation between institutions (IDOR)"
call GET /institution/staff "" "$ADMIN_B"
grep -q "agent.$A" <<<"$OUT" && fail "B sees the staff of A" || pass "B does not see the staff of A"
call POST "/institution/staff/accounts/agent.$A/status" '{"status":"DISABLED"}' "$ADMIN_B"
expect "B disables an issuer of A" 404 "$STATUS"
call POST "/institution/staff/accounts/nobody.$A/status" '{"status":"DISABLED"}' "$ADMIN_B"
expect "same answer for an unknown account" 404 "$STATUS"
call POST "/institution/staff/accounts/dir.$A/status" '{"status":"DISABLED"}' "$ADMIN_A"
expect "an administrator cannot disable an administrator" 404 "$STATUS"
call POST /institution/staff/invitations '{"login":"CI-ADMIN"}' "$ADMIN_A"
expect "look-alike of an existing login" 409 "$STATUS"
call POST /institution/staff/invitations '{"login":"root"}' "$ADMIN_A"
expect "decoy login" 400 "$STATUS"

echo "== Disabling takes effect at once, even on a token already issued"
call GET "/diplomas/$(cat /proc/sys/kernel/random/uuid)" "" "$ISSUER"
expect "issuer's token works before" 404 "$STATUS"
call POST "/institution/staff/accounts/agent.$A/status" '{"status":"DISABLED"}' "$ADMIN_A"
expect "A disables its issuer" 200 "$STATUS"
call GET "/diplomas/$(cat /proc/sys/kernel/random/uuid)" "" "$ISSUER"
expect "same token refused right after" 401 "$STATUS"
call POST /auth/login "{\"login\":\"agent.$A\",\"password\":\"$(sha3 "$PW")\"}" ""
expect "disabled issuer cannot log in" 401 "$STATUS"
call POST "/institution/staff/accounts/agent.$A/status" '{"status":"ACTIVE"}' "$ADMIN_A"
expect "A re-enables its issuer" 200 "$STATUS"
[ -n "$(token_of "agent.$A" "$PW")" ] && pass "re-enabled issuer logs in" || fail "re-enabled issuer refused"

echo "== Withdrawal of a link"
call POST /institution/staff/invitations "{\"login\":\"wrong.$A\"}" "$ADMIN_A"
LINK2=$(field token <<<"$OUT")
call DELETE "/institution/staff/invitations/wrong.$A" "" "$ADMIN_B"
expect "B withdraws a link of A" 404 "$STATUS"
call DELETE "/institution/staff/invitations/wrong.$A" "" "$ADMIN_A"
expect "A withdraws its link" 204 "$STATUS"
expect "withdrawn link no longer works" 404 "$(activate "$LINK2" "$PW")"

echo "== Life of an invitation: new link, expiry, renewal, clean-up"
call POST /institution/staff/invitations "{\"login\":\"late.$A\"}" "$ADMIN_A"
OLD=$(field token <<<"$OUT")
call POST "/institution/staff/invitations/late.$A/renew" "" "$ADMIN_A"
expect "new link for a pending invitation" 201 "$STATUS"
NEW=$(field token <<<"$OUT")
expect "the old link stops working at once" 404 "$(activate "$OLD" "$PW")"
call POST "/institution/staff/invitations/late.$A/renew" "" "$ADMIN_B"
expect "B renews an invitation of A" 404 "$STATUS"
# Time travel (database owner): the invitation expired an hour ago.
sql "UPDATE account_activation SET created_at = now() - interval '3 days', expires_at = now() - interval '1 hour' WHERE login = 'late.$A'"
call GET /institution/staff "" "$ADMIN_A"
python3 -c 'import json,sys; d=json.load(sys.stdin); i=[x for x in d["invitations"] if x["login"]==sys.argv[1]]
sys.exit(0 if len(i)==1 and i[0]["expired"] is True and i[0]["secondsLeft"]==0 else 1)' "late.$A" <<<"$OUT" \
    && pass "expired invitation still listed, marked expired" || fail "expired invitation not marked"
expect "expired link refused" 404 "$(activate "$NEW" "$PW")"
call POST "/institution/staff/invitations/late.$A/renew" "" "$ADMIN_A"
expect "expired invitation sent again" 201 "$STATUS"
expect "renewed link works" 201 "$(activate "$(field token <<<"$OUT")" "$PW")"
call POST /institution/staff/invitations "{\"login\":\"old.$A\"}" "$ADMIN_A"
sql "UPDATE account_activation SET created_at = now() - interval '40 days', expires_at = now() - interval '35 days' WHERE login = 'old.$A'"
call GET /institution/staff "" "$ADMIN_A"
[ "$(sql "SELECT count(*) FROM account_activation WHERE login = 'old.$A'")" = 0 ] \
    && pass "invitation expired for more than 30 days deleted" || fail "old invitation kept"

echo "== Suspension of the institution cuts its administrator too"
call POST "/platform/institutions/$A/status" '{"status":"SUSPENDED"}' "$PLATFORM"
call GET /institution/staff "" "$ADMIN_A"
expect "administrator's token refused once A is suspended" 401 "$STATUS"
call POST "/platform/institutions/$A/status" '{"status":"ACTIVE"}' "$PLATFORM"

echo "== Audit"
n=$(sql "SELECT count(*) FROM audit_event WHERE event_type = 'PRIVILEGE_CHANGE' AND outcome = 'SUCCESS' AND actor = 'dir.$A' AND target NOT LIKE 'inst:%'")
expect "invitations, renewals, disabling, re-enabling, withdrawal audited (actor dir.$A)" 9 "$n"
n=$(sql "SELECT count(*) FROM audit_event WHERE event_type = 'ACCESS_DENIED' AND actor = 'dir.$B'")
expect "cross-institution attempts audited (actor dir.$B)" 4 "$n"

echo
if [ "$failures" -eq 0 ]; then echo "All staff checks passed."; else echo "$failures check(s) failed."; exit 1; fi
