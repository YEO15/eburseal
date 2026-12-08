#!/usr/bin/env bash
# template-check.sh — task 21: an institution's diploma template, filled in by EburSeal.
# Its administrator uploads the background and places the fields; its issuers see previews;
# no other institution sees it; nothing of a holder is stored or logged.
#
# Usage: API=... PASSWORD=... PGHOST=... PGUSER=... PGPASSWORD=... [INSECURE=1] deploy/ci/template-check.sh
#   Accounts expected (CI): ci-issuer (ISSUER, supcom), ci-esatic (ISSUER, esatic), with $PASSWORD.
#   Creates ci-template (INSTITUTION_ADMIN, supcom) with the same password.
set -uo pipefail

: "${API:?API base URL required}"
: "${PASSWORD:?PASSWORD required}"
cd "$(dirname "$0")/../.."
CURL=(curl -sS --max-time 30)
[ "${INSECURE:-0}" = "1" ] && CURL+=(-k)
PSQL=(psql -v ON_ERROR_STOP=1 -qtAX)
FIX=deploy/ci/fixtures

failures=0
pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }
expect() { [ "$3" = "$2" ] && pass "$1 ($3)" || fail "$1: expected $2, got $3"; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
hash=$(printf '%s' "$PASSWORD" | openssl dgst -sha3-224 | awk '{print $NF}')
token_of() {
    "${CURL[@]}" -X POST "$API/auth/login" -H 'Content-Type: application/json' \
        -d "{\"login\":\"$1\",\"password\":\"$hash\"}" | jq -r .access_token
}
call() {   # METHOD path token [curl args...] -> status; body in $TMP/out, headers in $TMP/headers
    local method=$1 path=$2 token=$3; shift 3
    "${CURL[@]}" -X "$method" "$API$path" -H "Authorization: Bearer $token" -o "$TMP/out" -D "$TMP/headers" \
        -w '%{http_code}' "$@"
}
json() { call "$1" "$2" "$3" -H 'Content-Type: application/json' --data-binary "$4"; }

# The institution's administrator, created like every CI account (same tool, same import script).
BCPROV=$(ls ~/.m2/repository/org/bouncycastle/bcprov-jdk18on/*/bcprov-jdk18on-*.jar | head -1)
printf '%s\n' "$PASSWORD" | java -cp "backend/iam/target/classes:$BCPROV" tn.supcom.eburseal.iam.AccountTool \
    --password-stdin ci-template INSTITUTION_ADMIN supcom --append "$TMP/accounts.txt" >/dev/null
bash deploy/db/import-accounts.sh "$TMP/accounts.txt" >/dev/null
ADMIN=$(token_of ci-template); ISSUER=$(token_of ci-issuer); OTHER=$(token_of ci-esatic)
for t in "$ADMIN" "$ISSUER" "$OTHER"; do [ -n "$t" ] && [ "$t" != null ] || { echo "FAIL  login"; exit 1; }; done
"${PSQL[@]}" -c "DELETE FROM diploma_template WHERE institution_id = 'supcom'" >/dev/null

LAYOUT='{"title":{"x":0.5,"y":0.43,"shown":true},"name":{"x":0.5,"y":0.53,"shown":true},"mention":{"x":0.5,"y":0.595,"shown":true},"date":{"x":0.5,"y":0.7,"shown":true},"holder":{"x":0.5,"y":0.735,"shown":true}}'
TEXT='{"name":"KONÉ Aminata Ciercheck","title":"Master Cybersécurité","mention":"Très bien","issuedOn":"2026-12-09","holderId":"etu-2026-0412"}'

echo "== Before any template"
expect "read by the administrator" 200 "$(call GET /institution/template "$ADMIN")"
[ "$(jq -r .configured "$TMP/out")" = false ] && pass "no template yet, standard layout proposed" || fail "unexpected: $(cat "$TMP/out")"
expect "layout before a background" 409 "$(json PUT /institution/template/layout "$ADMIN" "$LAYOUT")"

echo "== Background: the administrator only, validated files only"
expect "issuer uploads a background" 403 "$(call PUT /institution/template/background "$ISSUER" -H 'Content-Type: image/png' --data-binary @"$FIX/diploma-template.png")"
expect "PNG template" 200 "$(call PUT /institution/template/background "$ADMIN" -H 'Content-Type: image/png' --data-binary @"$FIX/diploma-template.png")"
[ "$(jq -r .width "$TMP/out")" -ge 3508 ] && pass "150 dpi image enlarged to an A4 page at 300 dpi ($(jq -r .width "$TMP/out") px)" || fail "PNG size: $(cat "$TMP/out")"
expect "PDF template (drawn at 300 dpi)" 200 "$(call PUT /institution/template/background "$ADMIN" -H 'Content-Type: application/pdf' --data-binary @"$FIX/diploma-template.pdf")"
[ "$(jq -r .width "$TMP/out")" -ge 3000 ] && pass "PDF drawn at full resolution ($(jq -r .width "$TMP/out") px)" || fail "PDF resolution: $(cat "$TMP/out")"
printf 'MZ\x90\x00 not an image at all' > "$TMP/fake.png"
expect "file that is not an image" 400 "$(call PUT /institution/template/background "$ADMIN" -H 'Content-Type: image/png' --data-binary @"$TMP/fake.png")"
expect "background shown to the editor" 200 "$(call GET /institution/template/background "$ISSUER")"
grep -qi '^content-type: image/jpeg' "$TMP/headers" && pass "small JPEG, not the stored page" || fail "background type"

echo "== Layout: placed by the administrator, read strictly"
expect "layout saved" 204 "$(json PUT /institution/template/layout "$ADMIN" "$LAYOUT")"
expect "layout with the name hidden" 400 "$(json PUT /institution/template/layout "$ADMIN" "${LAYOUT/\"name\":{\"x\":0.5,\"y\":0.53,\"shown\":true\}/\"name\":{\"x\":0.5,\"y\":0.53,\"shown\":false\}}")"
expect "layout with a font chosen by the user" 400 "$(json PUT /institution/template/layout "$ADMIN" "${LAYOUT%\}},\"font\":\"Comic\"}")"
expect "issuer changes the layout" 403 "$(json PUT /institution/template/layout "$ISSUER" "$LAYOUT")"
call GET /institution/template "$ISSUER" >/dev/null
[ "$(jq -c .layout.name "$TMP/out")" = '{"x":0.5,"y":0.53,"shown":true}' ] && pass "issuer reads the saved layout" || fail "layout: $(cat "$TMP/out")"

echo "== Previews of filled-in diplomas"
expect "preview for an issuer" 200 "$(json POST /institution/template/preview "$ISSUER" "{\"text\":$TEXT}")"
[ "$(stat -c%s "$TMP/out")" -gt 20000 ] && pass "a real page ($(stat -c%s "$TMP/out") bytes)" || fail "preview too small"
expect "preview of a layout being edited" 200 "$(json POST /institution/template/preview "$ADMIN" "{\"text\":$TEXT,\"layout\":$LAYOUT}")"
expect "name with markup" 400 "$(json POST /institution/template/preview "$ISSUER" "{\"text\":${TEXT/KONÉ Aminata Ciercheck/<b>KONÉ</b>}}")"
expect "character the font cannot draw" 400 "$(json POST /institution/template/preview "$ISSUER" "{\"text\":${TEXT/KONÉ Aminata Ciercheck/王小明 Li}}")"
expect "unknown field in the text" 400 "$(json POST /institution/template/preview "$ISSUER" "{\"text\":${TEXT%\}},\"x\":\"y\"}}")"

echo "== Isolation and privacy"
expect "another institution reads its own (empty) template" 200 "$(call GET /institution/template "$OTHER")"
[ "$(jq -r .configured "$TMP/out")" = false ] && pass "it never sees supcom's" || fail "template of another institution visible"
expect "another institution asks a preview" 409 "$(json POST /institution/template/preview "$OTHER" "{\"text\":$TEXT}")"
n=$("${PSQL[@]}" -c "SELECT count(*) FROM template_version WHERE institution_id = 'supcom' AND changed_by = 'ci-template' AND changed_at > now() - interval '5 minutes'")
[ "$n" -ge 3 ] && pass "every version kept in the history ($n)" || fail "history incomplete ($n)"
v=$("${PSQL[@]}" -c "SELECT encode(background_sha256, 'hex') FROM diploma_template WHERE institution_id = 'supcom'")
[ "$("${PSQL[@]}" -c "SELECT encode(background_sha256, 'hex') FROM template_version WHERE institution_id = 'supcom' ORDER BY id DESC LIMIT 1")" = "$v" ] \
    && pass "history names the exact background in use (SHA-256)" || fail "history and template disagree"
for statement in "UPDATE template_version SET layout = '{}'" "DELETE FROM template_version"; do
    if "${PSQL[@]}" -c "SET ROLE eburseal_app; $statement" >/dev/null 2>&1 || "${PSQL[@]}" -c "$statement" >/dev/null 2>&1; then
        fail "history changed: $statement"
    else
        pass "history is append-only, even for the owner: ${statement%% *} refused"
    fi
done
n=$("${PSQL[@]}" -c "SELECT count(*) FROM audit_event WHERE event_type = 'TEMPLATE_CHANGE' AND actor = 'ci-template'")
[ "$n" -ge 3 ] && pass "every change audited ($n)" || fail "changes not audited ($n)"
n=$("${PSQL[@]}" -c "SELECT count(*) FROM audit_event WHERE target ILIKE '%ciercheck%' OR actor ILIKE '%ciercheck%'")
expect "the holder's name is nowhere in the audit log" 0 "$n"
if [ -n "${SERVER_LOG:-}" ]; then
    grep -qi ciercheck "$SERVER_LOG" && fail "the holder's name is in the server log" || pass "the holder's name is not in the server log"
fi

echo
if [ "$failures" -eq 0 ]; then echo "All template checks passed."; else echo "$failures check(s) failed."; exit 1; fi
