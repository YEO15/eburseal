#!/usr/bin/env bash
# ids-check.sh — application-level intrusion detection: every detection point is attacked on
# the deployed API and must (1) be detected, (2) be recorded in the audit log, (3) block the
# attacker, (4) expire, while honest traffic below the thresholds is never blocked.
# Run by the CI job "integration" LAST (it blocks the runner's own address on purpose).
#
# Usage: API=... PASSWORD=... JBOSS_CLI=<jboss-cli.sh> PGHOST=... PGUSER=... PGPASSWORD=...
#        [INSECURE=1] deploy/ci/ids-check.sh
#   The earlier CI steps ran with eburseal.ids.mode=monitor (detect, never block); this
#   script switches to enforce with a 5 s block so that each scenario can follow the previous.
set -uo pipefail

: "${API:?API base URL required}"
: "${PASSWORD:?PASSWORD required}"
: "${JBOSS_CLI:?JBOSS_CLI (path of jboss-cli.sh) required}"
CURL=(curl -sS --max-time 20)
[ "${INSECURE:-0}" = "1" ] && CURL+=(-k)
PSQL=(psql -v ON_ERROR_STOP=1 -qtAX)
BLOCK=5

failures=0
pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }
sql() { "${PSQL[@]}" -c "$1"; }
status() { "${CURL[@]}" -o /dev/null -w '%{http_code}' "$@"; }
info() { status "$API/info"; }
property() {   # name value
    "$JBOSS_CLI" --connect --command="/system-property=$1:read-resource" 2>/dev/null | grep -q success \
        && "$JBOSS_CLI" --connect --command="/system-property=$1:write-attribute(name=value,value=$2)" >/dev/null \
        || "$JBOSS_CLI" --connect --command="/system-property=$1:add(value=$2)" >/dev/null
}
alerts() { sql "SELECT count(*) FROM audit_event WHERE event_type='INTRUSION_DETECTED' AND target='$1' AND outcome='$2'"; }
expect_blocked() {   # point
    local code; code=$(info)
    [ "$code" = 403 ] && pass "$1: attacker blocked (403)" || fail "$1: not blocked ($code)"
    [ "$(alerts "$1" DENIED)" -ge 1 ] && pass "$1: INTRUSION_DETECTED in the audit log" || fail "$1: no audit entry"
    sleep $((BLOCK + 1))
    code=$(info)
    [ "$code" = 200 ] && pass "$1: block expired" || fail "$1: still blocked after ${BLOCK}s ($code)"
}
hash=$(printf '%s' "$PASSWORD" | openssl dgst -sha3-224 | awk '{print $NF}')
login() {   # login [password-hash] -> token or empty
    "${CURL[@]}" -X POST "$API/auth/login" -H 'Content-Type: application/json' \
        -d "{\"login\":\"$1\",\"password\":\"${2:-$hash}\"}" | jq -r '.access_token // empty'
}
uuid() { cat /proc/sys/kernel/random/uuid; }

echo "== Monitor mode (earlier steps): attacks of api-integration.sh were detected, nobody blocked"
n=$(sql "SELECT count(*) FROM audit_event WHERE event_type='INTRUSION_DETECTED' AND outcome='FAILURE'")
[ "${n:-0}" -ge 1 ] && pass "$n alert(s) recorded in monitor mode" || fail "no alert in monitor mode"

property eburseal.ids.block.seconds "$BLOCK"
property eburseal.ids.mode enforce
[ "$(info)" = 200 ] && pass "enforce mode on, counters reset, runner not blocked" || fail "runner blocked at start"

# Tokens first: the scenarios below fail many logins on purpose, which also (rightly)
# triggers the per-client login throttle (429) for the next minutes.
ISSUER=$(login ci-issuer)
ESATIC=$(login ci-esatic)
AUDITOR=$(login ci-auditor)
[ -n "$ISSUER" ] && [ -n "$ESATIC" ] && [ -n "$AUDITOR" ] || fail "test accounts cannot log in"

echo "== Honest traffic below the thresholds is never blocked"
# Task 9: the answer is the sealed PDF; the signed diploma is read back by its Diploma-Id.
issued=$("${CURL[@]}" -X POST "$API/diplomas" -H 'Content-Type: application/json' -H "Authorization: Bearer $ISSUER" \
         -d '{"name":"Awa Koné","title":"Master","year":2026,"issuedOn":"2026-07-15","holderId":"CI-IDS-0001"}' \
         -D - -o /dev/null | grep -i '^diploma-id:' | tr -d '\r' | awk '{print $2}')
diploma=$("${CURL[@]}" "$API/diplomas/$issued" -H "Authorization: Bearer $ISSUER" | jq -c .diploma)
ok=0
for _ in $(seq 20); do   # an employer checking 20 genuine diplomas
    [ "$(status -X POST "$API/verify" -H 'Content-Type: application/json' --data-binary "$diploma")" = 200 ] && ok=$((ok + 1))
done
[ "$ok" = 20 ] && pass "20 genuine verifications, never blocked" || fail "honest verifications blocked ($ok/20)"
for i in $(seq 9); do status -X POST "$API/auth/login" -H 'Content-Type: application/json' \
    -d "{\"login\":\"typo$i\",\"password\":\"$hash\"}" >/dev/null; done
[ "$(info)" = 200 ] && pass "9 failed logins (< 10): not blocked" || fail "blocked below the threshold"

echo "== HT_DECOY: decoy route /api/admin, every HTTP verb indistinguishable from an unknown route"
# Status + Allow header + body: OPTIONS must not list methods, PATCH must not say 405.
fingerprint() {   # verb path
    local h="$tmpdir/h" b="$tmpdir/b" code
    if [ "$1" = HEAD ]; then code=$("${CURL[@]}" -I -D "$h" -o /dev/null -w '%{http_code}' "$API/$2")
    else code=$("${CURL[@]}" -X "$1" -D "$h" -o "$b" -w '%{http_code}' "$API/$2"); fi
    printf '%s|%s|%s' "$code" "$(grep -i '^allow:' "$h" | tr -d '\r')" "$( [ "$1" = HEAD ] || sha256sum < "$b")"
}
tmpdir=$(mktemp -d); trap 'rm -rf "$tmpdir"' EXIT
for verb in GET HEAD OPTIONS PATCH; do
    unknown=$(fingerprint "$verb" no-such-route)
    decoy=$(fingerprint "$verb" admin/users)
    if [ "$decoy" = "$unknown" ] && [ "${decoy%%|*}" = 404 ]; then pass "$verb /api/admin: same 404 as an unknown route"
    else fail "$verb /api/admin distinguishable (decoy '$decoy' vs unknown '$unknown')"; fi
    expect_blocked HT_DECOY
done

echo "== HT_DECOY: decoy account 'admin'"
code=$(status -X POST "$API/auth/login" -H 'Content-Type: application/json' -d "{\"login\":\"admin\",\"password\":\"$hash\"}")
[ "$code" = 401 ] && pass "decoy login answers a normal 401" || fail "decoy login: $code"
[ "$(info)" = 403 ] && pass "decoy login: attacker blocked" || fail "decoy login: not blocked"
sleep $((BLOCK + 1))

echo "== AE2_BRUTE_FORCE: password spraying (one try per account: the per-login throttle never sees it)"
for i in $(seq 10); do status -X POST "$API/auth/login" -H 'Content-Type: application/json' \
    -d "{\"login\":\"spray$i\",\"password\":\"$hash\"}" >/dev/null; done
expect_blocked AE2_BRUTE_FORCE

echo "== SE_FORGED_TOKENS: forged bearer tokens"
for t in v4.public.AAAA v4.public.forged.token "$ISSUER"x; do
    status "$API/diplomas/$(uuid)" -H "Authorization: Bearer $t" >/dev/null
done
expect_blocked SE_FORGED_TOKENS

echo "== IE_MALFORMED_INPUT: fuzzing the verification"
for i in $(seq 10); do status -X POST "$API/verify" -H 'Content-Type: application/json' \
    -d "{\"x\":\"' OR 1=1 -- $i\"" >/dev/null; done
expect_blocked IE_MALFORMED_INPUT

echo "== ACE3_IDOR: an issuer of another institution enumerates diploma ids"
for _ in 1 2 3; do status "$API/diplomas/$(uuid)" -H "Authorization: Bearer $ESATIC" >/dev/null; done
expect_blocked ACE3_IDOR

echo "== FRAUD_FORGED_DIPLOMAS: forged diplomas in bulk"
forged=$(jq -c '.title = "Doctorat"' <<<"$diploma")
for _ in $(seq 5); do status -X POST "$API/verify" -H 'Content-Type: application/json' --data-binary "$forged" >/dev/null; done
expect_blocked FRAUD_FORGED_DIPLOMAS

echo "== The audit chain is still intact after all this"
st=$("${CURL[@]}" "$API/audit/integrity" -H "Authorization: Bearer $AUDITOR" | jq -r .status)
[ "$st" = INTACT ] && pass "audit chain INTACT" || fail "audit chain: $st"

echo
if [ "$failures" -eq 0 ]; then echo "All intrusion detection checks passed."; else echo "$failures check(s) failed."; exit 1; fi
