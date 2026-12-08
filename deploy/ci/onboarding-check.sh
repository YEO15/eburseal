#!/usr/bin/env bash
# onboarding-check.sh — task 15: a new institution joins EburSeal end to end.
# The platform administrator creates it (institution + first key + activation link), the
# institution's administrator activates the link once, logs in; suspension takes effect at once.
#
# Usage: API=... PASSWORD=... PGHOST=... PGUSER=... PGPASSWORD=... [INSECURE=1] deploy/ci/onboarding-check.sh
#   Accounts expected (CI): ci-admin (ADMINISTRATEUR), ci-auditor (AUDITEUR), both with $PASSWORD.
#   Costs 1 refused login and 3 rejected tokens: run it before the restart that empties the
#   in-memory login throttle, and far below the intrusion detector's thresholds.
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
json() { python3 -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"; }

token_of() {   # login password -> access token (empty if refused)
    "${CURL[@]}" -X POST "$API/auth/login" -H 'Content-Type: application/json' \
        -d "{\"login\":\"$1\",\"password\":\"$(sha3 "$2")\"}" | json access_token 2>/dev/null
}
login_status() {   # login password -> HTTP status
    "${CURL[@]}" -o /dev/null -w '%{http_code}' -X POST "$API/auth/login" -H 'Content-Type: application/json' \
        -d "{\"login\":\"$1\",\"password\":\"$(sha3 "$2")\"}"
}
call() {   # METHOD path body token -> body in $OUT, status in $STATUS
    local args=(-X "$1" "$API$2" -H 'Content-Type: application/json' -o "$TMP/out" -w '%{http_code}')
    [ -n "$3" ] && args+=(-d "$3")
    [ -n "$4" ] && args+=(-H "Authorization: Bearer $4")
    STATUS=$("${CURL[@]}" "${args[@]}")
    OUT=$(cat "$TMP/out")
}
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT

ID="ci-inst-$(date +%s)"
ADMIN_LOGIN="dir.$ID"
NEW_PASSWORD=$(openssl rand -hex 16)
ADMIN=$(token_of ci-admin "$PASSWORD")
AUDITOR=$(token_of ci-auditor "$PASSWORD")
[ -n "$ADMIN" ] && [ -n "$AUDITOR" ] || { echo "FAIL  CI accounts cannot log in"; exit 1; }

echo "== Only the platform administrator manages institutions"
call POST /platform/institutions "{\"institutionId\":\"$ID\",\"name\":\"Institut CI\",\"adminLogin\":\"$ADMIN_LOGIN\"}" "$AUDITOR"
expect "creation by an auditor" 403 "$STATUS"
call GET /platform/institutions "" ""
expect "list without token" 401 "$STATUS"

echo "== Creation: institution, first key, single-use activation link"
call POST /platform/institutions "{\"institutionId\":\"$ID\",\"name\":\"Institut CI\",\"adminLogin\":\"$ADMIN_LOGIN\"}" "$ADMIN"
expect "creation by the platform administrator" 201 "$STATUS"
LINK=$(python3 -c 'import json,sys; print(json.load(sys.stdin)["activation"]["token"])' <<<"$OUT")
KID=$(json kid <<<"$OUT")
[[ "$KID" =~ ^$ID-[0-9]{8}$ ]] && pass "first key created ($KID)" || fail "unexpected kid: $KID"
[ "$(sql "SELECT count(*) FROM institution_key WHERE institution_id = '$ID' AND status = 'ACTIVE'")" = 1 ] \
    && pass "one ACTIVE key in the database" || fail "no ACTIVE key"
[ "$(sql "SELECT count(*) FROM audit_event WHERE event_type = 'KEY_ROTATION' AND outcome = 'SUCCESS' AND target = '$KID'")" = 1 ] \
    && pass "first key audited (KEY_ROTATION $KID)" || fail "first key has no KEY_ROTATION entry"
[ "$(sql "SELECT count(*) FROM account_activation WHERE login = '$ADMIN_LOGIN' AND token_hash = sha256(convert_to('$LINK', 'UTF8'))")" = 1 ] \
    && pass "only the SHA-256 of the link is stored" || fail "stored link does not match its hash"
call GET /platform/institutions "" "$ADMIN"
grep -q "\"$KID\"" <<<"$OUT" && pass "listed with its key" || fail "not listed"

call POST /platform/institutions "{\"institutionId\":\"$ID\",\"name\":\"Doublon\",\"adminLogin\":\"other.$ID\"}" "$ADMIN"
expect "same institution twice" 409 "$STATUS"
call POST /platform/institutions "{\"institutionId\":\"x-$ID\",\"name\":\"Leurre\",\"adminLogin\":\"Admin\"}" "$ADMIN"
expect "decoy login as administrator" 400 "$STATUS"
call POST /platform/institutions "{\"institutionId\":\"x-$ID\",\"name\":\"<script>\",\"adminLogin\":\"a.$ID\"}" "$ADMIN"
expect "name with markup" 400 "$STATUS"
call POST /platform/institutions "{\"institutionId\":\"x-$ID\",\"name\":\"Institut\",\"adminLogin\":\"CI-ADMIN\"}" "$ADMIN"
expect "look-alike of an existing login" 409 "$STATUS"
[ "$(sql "SELECT count(*) FROM institution WHERE institution_id = 'x-$ID'")" = 0 ] \
    && pass "refused creation left nothing behind (one transaction)" || fail "half-created institution"

echo "== Activation: once, then the new administrator logs in"
call POST /activation "{\"token\":\"$LINK\",\"password\":\"$(sha3 "$NEW_PASSWORD")\"}" ""
expect "activation" 201 "$STATUS"
call POST /activation "{\"token\":\"$LINK\",\"password\":\"$(sha3 "$NEW_PASSWORD")\"}" ""
expect "same link a second time" 404 "$STATUS"
call POST /activation "{\"token\":\"$(openssl rand 32 | basenc --base64url | tr -d '=')\",\"password\":\"$(sha3 x)\"}" ""
expect "invented link" 404 "$STATUS"
expect "new administrator logs in" 200 "$(login_status "$ADMIN_LOGIN" "$NEW_PASSWORD")"
[ "$(sql "SELECT role || ':' || institution_id FROM account WHERE login = '$ADMIN_LOGIN'")" = "INSTITUTION_ADMIN:$ID" ] \
    && pass "account bound to its institution, role INSTITUTION_ADMIN" || fail "wrong role or institution"

echo "== Suspension takes effect at once"
call POST "/platform/institutions/$ID/status" '{"status":"SUSPENDED"}' "$ADMIN"
expect "suspension" 200 "$STATUS"
expect "staff of the suspended institution refused" 401 "$(login_status "$ADMIN_LOGIN" "$NEW_PASSWORD")"
call POST "/platform/institutions/$ID/admins" "{\"login\":\"second.$ID\"}" "$ADMIN"
expect "no new administrator while suspended" 409 "$STATUS"
call POST "/platform/institutions/$ID/status" '{"status":"ACTIVE"}' "$ADMIN"
expect "reactivation" 200 "$STATUS"
expect "staff logs in again" 200 "$(login_status "$ADMIN_LOGIN" "$NEW_PASSWORD")"

echo "== A link sent to the wrong person can be withdrawn"
call POST "/platform/institutions/$ID/admins" "{\"login\":\"second.$ID\"}" "$ADMIN"
expect "second administrator invited" 201 "$STATUS"
LINK2=$(python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])' <<<"$OUT")
call GET /platform/institutions "" "$ADMIN"
python3 -c 'import json,sys; d=json.load(sys.stdin); i=[x for x in d["institutions"] if x["institutionId"]==sys.argv[1]][0]
sys.exit(0 if [p["login"] for p in i["pendingAdmins"]]==["second."+sys.argv[1]] and "token" not in json.dumps(d) else 1)' "$ID" <<<"$OUT" \
    && pass "pending invitation listed, never its link" || fail "pending invitation not listed as expected"
call POST "/platform/institutions/$ID/invitations/second.$ID/renew" "" "$ADMIN"
expect "new link for a pending administrator invitation" 201 "$STATUS"
OLD2=$LINK2
LINK2=$(python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])' <<<"$OUT")
[ "$OLD2" != "$LINK2" ] && pass "a different link" || fail "same link"
call DELETE "/platform/institutions/$ID/invitations/second.$ID" "" "$AUDITOR"
expect "withdrawal by an auditor" 403 "$STATUS"
call DELETE "/platform/institutions/$ID/invitations/second.$ID" "" "$ADMIN"
expect "withdrawal by the platform administrator" 204 "$STATUS"
call POST /activation "{\"token\":\"$LINK2\",\"password\":\"$(sha3 x)\"}" ""
expect "withdrawn link no longer works" 404 "$STATUS"
call DELETE "/platform/institutions/$ID/invitations/second.$ID" "" "$ADMIN"
expect "withdrawing twice" 404 "$STATUS"
call POST "/platform/institutions/unknown-$ID/status" '{"status":"ACTIVE"}' "$ADMIN"
expect "unknown institution" 404 "$STATUS"

echo "== Every change is in the audit log"
n=$(sql "SELECT count(*) FROM audit_event WHERE event_type = 'PRIVILEGE_CHANGE' AND outcome = 'SUCCESS' AND target = 'inst:$ID'")
expect "creation, activation, suspension, reactivation, new administrator audited" 5 "$n"
n=$(sql "SELECT count(*) FROM audit_event WHERE event_type = 'PRIVILEGE_CHANGE' AND outcome = 'SUCCESS' AND target = 'second.$ID'")
expect "renewal and withdrawal audited" 2 "$n"

echo
if [ "$failures" -eq 0 ]; then echo "All onboarding checks passed."; else echo "$failures check(s) failed."; exit 1; fi
