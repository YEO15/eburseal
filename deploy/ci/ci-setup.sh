#!/usr/bin/env bash
# ci-setup.sh — what an institution needs before it issues: its digital seal (signing key) and
# its diploma template. supcom comes from import-accounts.sh, which cannot create a key (keys
# are sealed with the master key, inside the application): the platform administrator creates
# it through POST /platform/institutions/{id}/key (task 16), as in production. The route's
# refusals and the audit are checked on the way; then supcom's administrator uploads the
# template fixture. Runs right after deployment, before the issuance tests.
#
# Usage: API=... PASSWORD=... PGHOST=... PGUSER=... PGPASSWORD=... [INSECURE=1] deploy/ci/ci-setup.sh
#   Accounts expected (CI): ci-admin (ADMINISTRATEUR), ci-auditor (AUDITEUR), with $PASSWORD.
#   Creates ci-template (INSTITUTION_ADMIN, supcom) with the same password.
set -uo pipefail

: "${API:?API base URL required}"
: "${PASSWORD:?PASSWORD required}"
cd "$(dirname "$0")/../.."
CURL=(curl -sS --max-time 30)
[ "${INSECURE:-0}" = "1" ] && CURL+=(-k)
PSQL=(psql -v ON_ERROR_STOP=1 -qtAX)

failures=0
pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }
expect() { [ "$3" = "$2" ] && pass "$1 ($3)" || fail "$1: expected $2, got $3"; }
sql() { "${PSQL[@]}" -c "$1"; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
hash=$(printf '%s' "$PASSWORD" | openssl dgst -sha3-224 | awk '{print $NF}')
token_of() {
    "${CURL[@]}" -X POST "$API/auth/login" -H 'Content-Type: application/json' \
        -d "{\"login\":\"$1\",\"password\":\"$hash\"}" | jq -r .access_token
}
call() {   # METHOD path token [curl args...] -> status; body in $TMP/out
    local method=$1 path=$2 token=$3; shift 3
    "${CURL[@]}" -X "$method" "$API$path" -H "Authorization: Bearer $token" -o "$TMP/out" -w '%{http_code}' "$@"
}

ADMIN=$(token_of ci-admin); AUDITOR=$(token_of ci-auditor)
for t in "$ADMIN" "$AUDITOR"; do [ -n "$t" ] && [ "$t" != null ] || { echo "FAIL  login"; exit 1; }; done
active() { sql "SELECT count(*) FROM institution_key WHERE institution_id = 'supcom' AND status = '$1'"; }
before_retired=$(active RETIRED)

echo "== Digital seal (signing key) of supcom"
expect "auditor cannot create a key" 403 "$(call POST /platform/institutions/supcom/key "$AUDITOR")"
expect "unknown institution" 404 "$(call POST /platform/institutions/nowhere/key "$ADMIN")"
expect "malformed institution id" 400 "$(call POST '/platform/institutions/Bad%20Id/key' "$ADMIN")"
[ "$(active ACTIVE)" = 0 ] && pass "imported institution starts without a key" \
    || pass "supcom already had a key (rerun): it is renewed below"
expect "administrator creates the key" 200 "$(call POST /platform/institutions/supcom/key "$ADMIN")"
first=$(jq -r .kid "$TMP/out")
[[ $first =~ ^supcom-[0-9]{8}(-[0-9]{1,3})?$ ]] && pass "key id $first" || fail "key id: $(cat "$TMP/out")"
[ "$(jq -c 'keys' "$TMP/out")" = '["institutionId","kid"]' ] && pass "answer holds only the key id, no key material" \
    || fail "answer fields: $(jq -c 'keys' "$TMP/out")"
expect "renewal" 200 "$(call POST /platform/institutions/supcom/key "$ADMIN")"
second=$(jq -r .kid "$TMP/out")
[ "$(jq -r .retired "$TMP/out")" = "$first" ] && [ "$second" != "$first" ] \
    && pass "previous key $first retired, new key $second" || fail "renewal: $(cat "$TMP/out")"
[ "$(active ACTIVE)" = 1 ] && pass "one ACTIVE key" || fail "ACTIVE keys: $(active ACTIVE)"
[ "$(active RETIRED)" -ge $((before_retired + 1)) ] && pass "retired keys kept (still verify old diplomas)" \
    || fail "RETIRED keys: $(active RETIRED)"
[ "$(sql "SELECT count(*) FROM audit_event WHERE event_type = 'KEY_ROTATION' AND outcome = 'SUCCESS' AND target IN ('$first', '$second')")" = 2 ] \
    && pass "both rotations audited with their key id" || fail "KEY_ROTATION audit"
expect "list shows the active key" "$second" \
    "$(call GET /platform/institutions "$ADMIN" >/dev/null; jq -r '.institutions[] | select(.institutionId=="supcom") | .kid' "$TMP/out")"

echo "== Template of supcom"
BCPROV=$(ls ~/.m2/repository/org/bouncycastle/bcprov-jdk18on/*/bcprov-jdk18on-*.jar | head -1)
printf '%s\n' "$PASSWORD" | java -cp "backend/iam/target/classes:$BCPROV" tn.supcom.eburseal.iam.AccountTool \
    --password-stdin ci-template INSTITUTION_ADMIN supcom --append "$TMP/accounts.txt" >/dev/null
bash deploy/db/import-accounts.sh "$TMP/accounts.txt" >/dev/null
TEMPLATE_ADMIN=$(token_of ci-template)
expect "template uploaded" 200 "$(call PUT /institution/template/background "$TEMPLATE_ADMIN" \
    -H 'Content-Type: image/png' --data-binary @deploy/ci/fixtures/diploma-template.png)"

echo
[ "$failures" -eq 0 ] && { echo "ci-setup: all checks passed"; exit 0; }
echo "ci-setup: $failures failure(s)"; exit 1
