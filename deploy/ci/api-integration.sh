#!/usr/bin/env bash
# api-integration.sh — end-to-end tests of the deployed API (C3), run by the CI job
# "integration" against a real WildFly, and usable by hand against any environment.
#
# Usage: API=https://host:port/<context>/api PASSWORD=<test password> deploy/ci/api-integration.sh
#   Accounts expected (created by the CI job): issuer "ci-issuer" (ISSUER, supcom),
#   user "ci-user" (UTILISATEUR) and issuer "ci-esatic" (ISSUER, esatic), all with $PASSWORD.
#   Since B2 the API needs its PostgreSQL datasource (EburSealDS): issued diplomas are stored.
#   Since task 9 issuing needs supcom's signing key and template: ci-setup.sh runs first.
#   INSECURE=1 accepts a self-signed certificate (local WildFly in CI only).
#
# Each check prints PASS/FAIL; the script exits with 1 if any check failed.
set -uo pipefail

: "${API:?API base URL required}"
: "${PASSWORD:?PASSWORD required}"
CURL=(curl -sS --max-time 20)
[ "${INSECURE:-0}" = "1" ] && CURL+=(-k)

failures=0
pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }

# call METHOD PATH [BODY] [TOKEN] -> sets STATUS, BODY_OUT, HEADERS_OUT
call() {
    local method=$1 path=$2 body=${3-} token=${4-}
    local args=(-X "$method" -D "$tmp/headers" -o "$tmp/body" -w '%{http_code}')
    [ -n "$body" ] && args+=(-H 'Content-Type: application/json' --data-binary "$body")
    [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
    STATUS=$("${CURL[@]}" "${args[@]}" "$API$path" || echo 000)
    BODY_OUT=$(cat "$tmp/body" 2>/dev/null || true)
    HEADERS_OUT=$(cat "$tmp/headers" 2>/dev/null || true)
}

expect() {   # expect NAME STATUS
    if [ "$STATUS" = "$2" ]; then pass "$1 ($STATUS)"; else fail "$1: expected $2, got $STATUS"; fi
}

no_leak() {  # the body must never reveal internals
    if grep -qiE 'exception|resteasy|at [a-z]+\.[a-z]+\.|\.java:|org\.jboss|stack' <<<"$BODY_OUT"; then
        fail "$1: internal details leaked"
    else
        pass "$1: no internal details"
    fi
}

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

HASH=$(printf '%s' "$PASSWORD" | openssl dgst -sha3-224 | awk '{print $NF}')
WRONG=$(printf 'b%.0s' $(seq 56))
# Contract v5.2, section 1: the name is only drawn on the page, the student number becomes holderRef.
ISSUE='{"name":"Awa Koné","title":"Licence","year":2026,"issuedOn":"2026-07-15","holderId":"CI-API-0001"}'
OLD_ISSUE="{\"holderRef\":\"$(printf 'ab%.0s' $(seq 32))\",\"title\":\"Licence\",\"year\":2026}"
header() { grep -i "^$1:" <<<"$HEADERS_OUT" | tr -d '\r' | awk '{print $2}'; }

echo "== Availability"
call GET /info;                                             expect "GET /info" 200

echo "== Correlation id (C1): one server-generated id per request, on every response"
UUID_RE='[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}'
cid() { grep -i '^x-correlation-id:' <<<"$HEADERS_OUT" | tr -d '\r' | awk '{print $2}'; }
C1=$(cid); [[ $C1 =~ ^$UUID_RE$ ]] && pass "200 carries X-Correlation-Id" || fail "200 without correlation id"
call GET /info;                                             C2=$(cid)
[ -n "$C2" ] && [ "$C1" != "$C2" ] && pass "a new id for each request" || fail "correlation id reused"
STATUS=$("${CURL[@]}" -H 'X-Correlation-Id: attacker-chosen' -D "$tmp/headers" -o /dev/null -w '%{http_code}' "$API/info")
HEADERS_OUT=$(cat "$tmp/headers")
[[ $(cid) =~ ^$UUID_RE$ ]] && pass "id sent by the client ignored" || fail "client-chosen correlation id accepted"

echo "== Authentication"
call POST /diplomas "$ISSUE";                               expect "issue without token" 401
grep -qi '^www-authenticate: bearer' <<<"$HEADERS_OUT" && pass "401 announces Bearer" || fail "401 without WWW-Authenticate"
[[ $(cid) =~ ^$UUID_RE$ ]] && pass "error responses carry the correlation id too" || fail "401 without correlation id"
call POST /auth/login "{\"login\":\"ci-issuer\",\"password\":\"$WRONG\"}"; expect "login, wrong password" 401
WRONG_BODY=$BODY_OUT
call POST /auth/login "{\"login\":\"nobody\",\"password\":\"$HASH\"}";     expect "login, unknown account" 401
[ "$BODY_OUT" = "$WRONG_BODY" ] && pass "unknown account and wrong password look the same" \
                                 || fail "responses differ: account enumeration possible"
call POST /auth/login '{"login":"ci-issuer"';                expect "login, malformed JSON" 400
no_leak "login, malformed JSON"
call POST /auth/login "{\"login\":\"x' OR '1'='1\",\"password\":\"$HASH\"}"; expect "login, injection attempt" 400
call POST /auth/login "{\"login\":\"ci-issuer\",\"password\":\"clear-text\"}"; expect "login, clear-text password refused" 400

call POST /auth/login "{\"login\":\"ci-issuer\",\"password\":\"$HASH\"}";  expect "login issuer" 200
grep -qi '^cache-control: .*no-store' <<<"$HEADERS_OUT" && pass "token response not cached" || fail "token response cacheable"
ISSUER_TOKEN=$(jq -r .access_token <<<"$BODY_OUT")
call POST /auth/login "{\"login\":\"ci-user\",\"password\":\"$HASH\"}";    expect "login user" 200
USER_TOKEN=$(jq -r .access_token <<<"$BODY_OUT")

echo "== Authorization"
call POST /diplomas "$ISSUE" "$USER_TOKEN";                 expect "issue with UTILISATEUR role" 403
call POST /diplomas "$ISSUE" "${ISSUER_TOKEN%?}A";          expect "issue with tampered token" 401
call POST /diplomas "$ISSUE" "v4.local.AAAA";               expect "issue with v4.local token" 401
call POST /diplomas "$ISSUE" "eyJhbGciOiJub25lIn0.e30.";    expect "issue with JWT alg=none" 401
call POST /auth/login "{\"login\":\"ci-esatic\",\"password\":\"$HASH\"}"; expect "login issuer of another institution" 200
ESATIC_TOKEN=$(jq -r .access_token <<<"$BODY_OUT")
# The institution comes from the token, never from the body: esatic's issuer can only issue for
# esatic, which has no signing key yet (imported account, no POST /platform/institutions/esatic/key).
call POST /diplomas "$ISSUE" "$ESATIC_TOKEN";               expect "issue for an institution without a signing key" 409
[ -z "$(header diploma-id)" ] && pass "that 409 has no Diploma-Id (not a duplicate)" || fail "409 without key names a diploma"

echo "== Vertical flow: issue (sealed PDF) -> duplicate -> verify -> tamper -> verify"
call POST /diplomas "$ISSUE" "$ISSUER_TOKEN";               expect "issue with ISSUER role" 201
ID=$(header diploma-id)
[[ $ID =~ ^$UUID_RE$ ]] && pass "201 gives the Diploma-Id" || fail "201 without Diploma-Id"
[[ $(header copy-id) =~ ^[0-9a-f]{16}$ ]] && pass "201 gives a 64-bit Copy-Id" || fail "201 without a valid Copy-Id"
grep -qiE "^location: .*/diplomas/$ID" <<<"$HEADERS_OUT" && pass "201 gives the Location of the stored diploma" || fail "201 without Location"
grep -qi '^content-type: application/pdf' <<<"$HEADERS_OUT" && [ "$(head -c 5 "$tmp/body")" = "%PDF-" ] \
    && pass "the sealed diploma is a PDF" || fail "201 is not a PDF"
grep -qa "Awa Kon" "$tmp/body" && fail "the holder's name is in the PDF as text" || pass "the name is only in the pixels"
cp "$tmp/body" "$tmp/issued.pdf"
call POST /diplomas "$ISSUE" "$ISSUER_TOKEN";               expect "same holder, title and year again (duplicate)" 409
[ "$(header diploma-id)" = "$ID" ] && pass "the duplicate 409 names the diploma already issued" \
                                   || fail "duplicate 409 without the right Diploma-Id"
call GET "/diplomas/$ID" "" "$ISSUER_TOKEN";                expect "read the issued diploma" 200
DIPLOMA=$(jq -c .diploma <<<"$BODY_OUT")
[[ $(jq -r .kid <<<"$DIPLOMA") == supcom-* ]] && pass "signed with supcom's key from the vault" || fail "unexpected kid: $DIPLOMA"
call POST /verify "$DIPLOMA";                               expect "verify genuine diploma" 200
[ "$(jq -r .verdict <<<"$BODY_OUT")" = "AUTHENTIC" ] && pass "genuine diploma is AUTHENTIC" || fail "genuine diploma not AUTHENTIC: $BODY_OUT"
[ "$(jq -r 'keys|join(",")' <<<"$BODY_OUT")" = "verdict" ] && pass "verify answers the verdict only" || fail "verify leaks data: $BODY_OUT"
TAMPERED=$(jq -c '.year = 2025' <<<"$DIPLOMA")
call POST /verify "$TAMPERED";                              expect "verify tampered diploma" 200
[ "$(jq -r .verdict <<<"$BODY_OUT")" = "FORGED" ] && pass "tampered diploma is FORGED" || fail "tampered diploma not FORGED: $BODY_OUT"

echo "== Verify a file (task 10): multipart/form-data, part \"file\""
# upload FIELD=@PATH;type=MIME -> sets STATUS, BODY_OUT, HEADERS_OUT
upload() {
    STATUS=$("${CURL[@]}" -X POST -F "$1" -D "$tmp/headers" -o "$tmp/body" -w '%{http_code}' "$API/verify" || echo 000)
    BODY_OUT=$(cat "$tmp/body" 2>/dev/null || true)
    HEADERS_OUT=$(cat "$tmp/headers" 2>/dev/null || true)
}
upload "file=@$tmp/issued.pdf;type=application/pdf";        expect "verify the issued PDF" 200
[ "$(jq -r .verdict <<<"$BODY_OUT")" = "AUTHENTIC" ] && pass "the issued PDF is AUTHENTIC" || fail "issued PDF not AUTHENTIC: $BODY_OUT"
[ "$(jq -r 'keys|join(",")' <<<"$BODY_OUT")" = "diploma,verdict" ] && pass "the answer has the verdict and the diploma only" \
                                                              || fail "unexpected fields: $BODY_OUT"
[ "$(jq -r '.diploma|keys|join(",")' <<<"$BODY_OUT")" = "institution,issuedAt,title,year" ] \
    && pass "the diploma part is institution, title, year, issue date" || fail "diploma part leaks: $BODY_OUT"
grep -qiE 'holder|CI-API|Awa|copy|kid|signature|score' <<<"$BODY_OUT" && fail "the answer reveals the holder, the copy or a score" \
                                                              || pass "no holder, copy or score in the answer (SR-DIM-08/09)"
printf 'not a diploma' > "$tmp/note.txt"
upload "file=@$tmp/note.txt;type=text/plain";               expect "verify a text file" 400
no_leak "verify a text file"
upload "photo=@$tmp/issued.pdf;type=application/pdf";       expect "verify without a \"file\" part" 400
no_leak "verify without a file part"

echo "== Stored diplomas (B2): anti-IDOR / BOLA"
call GET "/diplomas/$ID" "" "$ISSUER_TOKEN";                expect "read own institution's diploma" 200
[ "$(jq -r .revoked <<<"$BODY_OUT")" = "false" ] && pass "new diploma is not revoked" || fail "revoked flag wrong: $BODY_OUT"
call GET "/diplomas/$ID" "" "$ESATIC_TOKEN";                expect "read another institution's diploma (IDOR)" 404
FOREIGN_BODY=$BODY_OUT
call GET "/diplomas/$(cat /proc/sys/kernel/random/uuid)" "" "$ISSUER_TOKEN"; expect "read unknown diploma" 404
[ "$BODY_OUT" = "$FOREIGN_BODY" ] && pass "foreign and unknown diplomas look the same (no existence oracle)" \
                                  || fail "foreign and unknown differ: existence oracle"
call GET "/diplomas/1" "" "$ISSUER_TOKEN";                  expect "read with a guessable id" 404
call GET "/diplomas/$ID" "" "$USER_TOKEN";                  expect "read with UTILISATEUR role" 403
call GET "/diplomas/$ID";                                   expect "read without token" 401

echo "== Revocation (task 11): only by the issuing institution, final, dated, idempotent"
call POST "/diplomas/$ID/revocation" "" "$ESATIC_TOKEN";    expect "revoke another institution's diploma (IDOR)" 404
FOREIGN_BODY=$BODY_OUT
call POST "/diplomas/$(cat /proc/sys/kernel/random/uuid)/revocation" "" "$ISSUER_TOKEN"; expect "revoke an unknown diploma" 404
[ "$BODY_OUT" = "$FOREIGN_BODY" ] && pass "foreign and unknown look the same on revocation" \
                                  || fail "revocation is an existence oracle"
call POST "/diplomas/$ID/revocation" "" "$USER_TOKEN";      expect "revoke with UTILISATEUR role" 403
call POST "/diplomas/$ID/revocation";                       expect "revoke without token" 401
call GET "/diplomas/$ID" "" "$ISSUER_TOKEN"
[ "$(jq -r .revoked <<<"$BODY_OUT")" = "false" ] && pass "refused revocations changed nothing" || fail "revoked by a refused request"
call POST "/diplomas/$ID/revocation" "" "$ISSUER_TOKEN";    expect "revoke own institution's diploma" 204
call POST "/diplomas/$ID/revocation" "" "$ISSUER_TOKEN";    expect "revoke it again (idempotent)" 204
call GET "/diplomas/$ID" "" "$ISSUER_TOKEN"
[ "$(jq -r .revoked <<<"$BODY_OUT")" = "true" ] && pass "the diploma is now revoked" || fail "not revoked: $BODY_OUT"
upload "file=@$tmp/issued.pdf;type=application/pdf";        expect "verify the revoked PDF" 200
[ "$(jq -r .verdict <<<"$BODY_OUT")" = "REVOKED" ] && pass "the revoked PDF is REVOKED" || fail "revoked PDF: $BODY_OUT"
[ "$(jq -r 'keys|join(",")' <<<"$BODY_OUT")" = "diploma,revokedAt,verdict" ] && pass "REVOKED gives the date of the revocation" \
                                                              || fail "unexpected fields: $BODY_OUT"
call POST /diplomas "$ISSUE" "$ISSUER_TOKEN";               expect "same holder, title and year after revocation (re-issue)" 201
[ "$(header diploma-id)" != "$ID" ] && pass "the re-issued diploma is a new one" || fail "re-issue reused the revoked id"
echo "== List of diplomas (task 26): own institution only, strict filters, never the holder"
call GET "/diplomas" "" "$ISSUER_TOKEN";                    expect "list own institution's diplomas" 200
jq -e '(keys == ["counts","items","page","size","total"]) and .page == 0 and .size == 20
       and (.counts.issued == .counts.valid + .counts.revoked)' <<<"$BODY_OUT" >/dev/null \
    && pass "page, size, total and counts as in the contract" || fail "unexpected list: $BODY_OUT"
jq -e '[.items[] | keys == ["copies","diplomaId","issuedAt","revokedAt","title","year"]] | all' <<<"$BODY_OUT" >/dev/null \
    && pass "items carry the contract fields only" || fail "unexpected item fields: $BODY_OUT"
grep -qiE 'holder|signature|kid|CI-API' <<<"$BODY_OUT" && fail "the list reveals the holder or the key" \
                                                     || pass "no holder, kid or signature in the list"
call GET "/diplomas?q=ci-api-0001" "" "$ISSUER_TOKEN";      expect "search by student number" 200
jq -e --arg id "$ID" '[.items[].diplomaId] | index($id) != null' <<<"$BODY_OUT" >/dev/null \
    && pass "the student number finds its diplomas (through holderRef)" || fail "student number not found: $BODY_OUT"
call GET "/diplomas?q=${ID:0:8}" "" "$ISSUER_TOKEN";        expect "search by reference" 200
jq -e --arg id "$ID" '[.items[].diplomaId] | index($id) != null' <<<"$BODY_OUT" >/dev/null \
    && pass "the reference (8 first characters) finds the diploma" || fail "reference not found: $BODY_OUT"
call GET "/diplomas?state=revoked" "" "$ISSUER_TOKEN";      expect "filter revoked diplomas" 200
jq -e '(.items | length) > 0 and ([.items[].revokedAt | . != null] | all)' <<<"$BODY_OUT" >/dev/null \
    && pass "state=revoked gives revoked diplomas only, with their date" || fail "revoked filter: $BODY_OUT"
call GET "/diplomas?q=100%25" "" "$ISSUER_TOKEN";           expect "search with a LIKE wildcard" 200
[ "$(jq -r .total <<<"$BODY_OUT")" = 0 ] && pass "% is searched as a character, not as a wildcard" || fail "wildcard not escaped: $BODY_OUT"
call GET "/diplomas" "" "$ESATIC_TOKEN";                    expect "list of another institution" 200
jq -e --arg id "$ID" '[.items[].diplomaId] | index($id) == null' <<<"$BODY_OUT" >/dev/null \
    && pass "another institution never sees supcom's diplomas" || fail "cross-institution leak: $BODY_OUT"
call GET "/diplomas?size=101" "" "$ISSUER_TOKEN";           expect "size above 100" 400
call GET "/diplomas?state=all" "" "$ISSUER_TOKEN";          expect "unknown state" 400
no_leak "list, unknown state"
call GET "/diplomas" "" "$USER_TOKEN";                      expect "list with UTILISATEUR role" 403
call GET "/diplomas";                                       expect "list without token" 401

echo "== Malformed bodies (C2): generic 400, no internal details"
call POST /verify '{"diplomaId":';                          expect "verify, malformed JSON" 400
no_leak "verify, malformed JSON"
grep -qi '^content-type: application/problem+json' <<<"$HEADERS_OUT" && pass "400 is an RFC 9457 problem" || fail "400 is not application/problem+json"
call POST /verify "$DIPLOMA x";                             expect "verify, trailing data after the object" 400
call POST /verify "$(jq -c '. + {admin: true}' <<<"$DIPLOMA")"; expect "verify, unknown field" 400
call POST /diplomas '{"holderRef":"x"' "$ISSUER_TOKEN";     expect "issue, malformed JSON" 400
no_leak "issue, malformed JSON"
call POST /diplomas "$OLD_ISSUE" "$ISSUER_TOKEN";           expect "issue, phase-1 body (holderRef chosen by the client)" 400
call POST /diplomas "${ISSUE%\}},\"institution\":\"esatic\"}" "$ISSUER_TOKEN"; expect "issue, institution in the body (mass assignment)" 400

echo "== Error handling (C2 global): RFC 9457 everywhere, framework text never shown"
call GET /does-not-exist;                                   expect "unknown path" 404
no_leak "unknown path"
grep -qi '^content-type: application/problem+json' <<<"$HEADERS_OUT" && pass "404 is an RFC 9457 problem" || fail "404 is not application/problem+json"
call PUT /verify '{}';                                      expect "method not allowed" 405
no_leak "method not allowed"
grep -qi '^allow:' <<<"$HEADERS_OUT" && pass "405 tells the allowed methods (Allow)" || fail "405 without Allow header"
STATUS=$("${CURL[@]}" -X POST -H 'Content-Type: text/plain' --data-binary 'x' \
         -D "$tmp/headers" -o "$tmp/body" -w '%{http_code}' "$API/verify" || echo 000)
BODY_OUT=$(cat "$tmp/body" 2>/dev/null || true); HEADERS_OUT=$(cat "$tmp/headers" 2>/dev/null || true)
expect "unsupported media type" 415
no_leak "unsupported media type"
grep -qi '^content-type: application/problem+json' <<<"$HEADERS_OUT" && pass "415 is an RFC 9457 problem" || fail "415 is not application/problem+json"

echo "== Brute force"
for _ in 1 2 3 4 5; do call POST /auth/login "{\"login\":\"ci-target\",\"password\":\"$WRONG\"}"; done
call POST /auth/login "{\"login\":\"ci-target\",\"password\":\"$WRONG\"}"; expect "6th failure on one account" 429
grep -qi '^retry-after:' <<<"$HEADERS_OUT" && pass "429 gives Retry-After" || fail "429 without Retry-After"

echo
if [ "$failures" -eq 0 ]; then echo "All checks passed."; else echo "$failures check(s) failed."; exit 1; fi