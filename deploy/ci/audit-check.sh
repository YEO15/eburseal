#!/usr/bin/env bash
# audit-check.sh — C1: proves on the deployed API that the audit log is complete, clean,
# append-only and tamper-evident. Run by the CI job "integration" AFTER api-integration.sh
# (which produces every kind of event) and after the restart test (the chain must survive it).
#
# Usage: API=... PASSWORD=... PGHOST=... PGUSER=<owner> PGPASSWORD=... [PGDATABASE=...]
#        [SERVER_LOG=<wildfly log>] [INSECURE=1] deploy/ci/audit-check.sh
#   Account expected: auditor "ci-auditor" (AUDITEUR) with $PASSWORD.
#   The database owner is used ONLY to play the attacker (modify / delete a row) and to read
#   the table; the application itself has no right to do either.
set -uo pipefail

: "${API:?API base URL required}"
: "${PASSWORD:?PASSWORD required}"
CURL=(curl -sS --max-time 20)
[ "${INSECURE:-0}" = "1" ] && CURL+=(-k)
PSQL=(psql -v ON_ERROR_STOP=1 -qtAX)

failures=0
pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }
sql() { "${PSQL[@]}" -c "$1"; }

hash=$(printf '%s' "$PASSWORD" | openssl dgst -sha3-224 | awk '{print $NF}')
login() {
    "${CURL[@]}" -X POST "$API/auth/login" -H 'Content-Type: application/json' \
        -d "{\"login\":\"$1\",\"password\":\"$hash\"}" | jq -r .access_token
}
integrity() {   # integrity TOKEN -> "status firstInvalidSeq"
    "${CURL[@]}" "$API/audit/integrity" -H "Authorization: Bearer $1" | jq -r '"\(.status) \(.firstInvalidSeq // 0)"'
}

AUDITOR=$(login ci-auditor)
ISSUER=$(login ci-issuer)

echo "== Access to the integrity check"
code=$("${CURL[@]}" -o /dev/null -w '%{http_code}' "$API/audit/integrity")
[ "$code" = 401 ] && pass "anonymous: 401" || fail "anonymous: $code"
code=$("${CURL[@]}" -o /dev/null -w '%{http_code}' "$API/audit/integrity" -H "Authorization: Bearer $ISSUER")
[ "$code" = 403 ] && pass "issuer (not auditor): 403" || fail "issuer: $code"
read -r status _ <<<"$(integrity "$AUDITOR")"
[ "$status" = INTACT ] && pass "chain INTACT after the whole test run and a restart" || fail "chain: $status"

echo "== Completeness: every security event of the run is recorded"
for t in LOGIN_SUCCESS LOGIN_FAILURE LOGIN_THROTTLED TOKEN_REJECTED ACCESS_DENIED \
         DIPLOMA_ISSUED DIPLOMA_READ DIPLOMA_VERIFIED AUDIT_CHECKED; do
    n=$(sql "SELECT count(*) FROM audit_event WHERE event_type = '$t'")
    [ "${n:-0}" -gt 0 ] && pass "$t ($n)" || fail "$t missing"
done
n=$(sql "SELECT count(*) FROM audit_event WHERE event_type='DIPLOMA_READ' AND outcome='DENIED' AND actor='ci-esatic'")
[ "${n:-0}" -gt 0 ] && pass "IDOR attempt recorded with its author" || fail "IDOR attempt not attributed"
n=$(sql "SELECT count(*) FROM audit_event WHERE actor = '' OR correlation_id IS NULL OR occurred_at IS NULL")
[ "$n" = 0 ] && pass "every entry has author, time and correlation id" || fail "$n incomplete entries"

echo "== Hygiene: no secret, no clear personal data"
dump=$(sql "SELECT concat_ws('|', actor, client_ref, target) FROM audit_event")
grep -qF "$hash" <<<"$dump" && fail "client password hash found in the log" || pass "no password (hash) in the log"
grep -qF "$PASSWORD" <<<"$dump" && fail "password found in the log" || pass "no password in the log"
grep -qE '(^|\|)(nobody|ci-target)(\||$)' <<<"$dump" && fail "unknown login stored in clear" \
                                                       || pass "unknown logins pseudonymised (h:...)"
grep -qE '127\.0\.0\.1|::1|0:0:0:0' <<<"$dump" && fail "IP address in clear" || pass "no IP address in clear"
grep -qE 'v4\.public\.|eyJ' <<<"$dump" && fail "token in the log" || pass "no token in the log"
if [ -n "${SERVER_LOG:-}" ]; then
    grep -q 'AUDIT {"seq":' "$SERVER_LOG" && pass "entries copied to the server log (JSON)" || fail "no AUDIT line in server log"
    grep -qF "$hash" "$SERVER_LOG" && fail "password hash in server log" || pass "no password hash in server log"
fi

echo "== Append-only: the application account cannot rewrite history"
for stmt in "UPDATE audit_event SET outcome='SUCCESS'" "DELETE FROM audit_event" "TRUNCATE audit_event"; do
    if sql "SET ROLE eburseal_app; $stmt" >/dev/null 2>&1; then fail "eburseal_app can run: $stmt"
    else pass "eburseal_app refused: ${stmt%% *}"; fi
done

echo "== Append-only even for the table owner (C1-5 triggers)"
for stmt in "UPDATE audit_event SET outcome='SUCCESS'" "DELETE FROM audit_event" "TRUNCATE audit_event"; do
    if out=$(sql "$stmt" 2>&1); then
        fail "table owner can run: $stmt"
    elif grep -q "append-only" <<<"$out"; then
        pass "trigger refused the owner: ${stmt%% *}"
    else
        fail "owner refused for another reason: $(head -1 <<<"$out")"
    fi
done

echo "== Tamper evidence (the database owner plays the attacker)"
target=$(sql "SELECT min(seq) FROM audit_event WHERE event_type='LOGIN_FAILURE'")
sql "CREATE TABLE IF NOT EXISTS audit_backup AS SELECT * FROM audit_event WHERE false" >/dev/null
sql "INSERT INTO audit_backup SELECT * FROM audit_event WHERE seq=$target" >/dev/null
# Some setups protect the table with triggers even against the owner: disable them for the attack.
sql "ALTER TABLE audit_event DISABLE TRIGGER USER" >/dev/null
sql "UPDATE audit_event SET outcome='SUCCESS' WHERE seq=$target" >/dev/null   # a failure turned into a success
read -r status bad <<<"$(integrity "$AUDITOR")"
[ "$status" = BROKEN ] && [ "$bad" = "$target" ] && pass "modified entry detected at seq $target" \
                                                 || fail "modification not detected: $status $bad"
sql "DELETE FROM audit_event WHERE seq=$target" >/dev/null
sql "INSERT INTO audit_event SELECT * FROM audit_backup" >/dev/null           # genuine row restored
read -r status _ <<<"$(integrity "$AUDITOR")"
[ "$status" = INTACT ] && pass "genuine entry restored: chain INTACT again" || fail "after restore: $status"
sql "DELETE FROM audit_backup" >/dev/null
sql "INSERT INTO audit_backup SELECT * FROM audit_event WHERE seq=$target" >/dev/null
sql "DELETE FROM audit_event WHERE seq=$target" >/dev/null                    # an entry erased
read -r status bad <<<"$(integrity "$AUDITOR")"
[ "$status" = BROKEN ] && [ "$bad" = "$target" ] && pass "deleted entry detected at seq $target" \
                                                 || fail "deletion not detected: $status $bad"
sql "INSERT INTO audit_event SELECT * FROM audit_backup" >/dev/null
sql "ALTER TABLE audit_event ENABLE TRIGGER USER; DROP TABLE audit_backup" >/dev/null
read -r status _ <<<"$(integrity "$AUDITOR")"
[ "$status" = INTACT ] && pass "chain INTACT at the end" || fail "at the end: $status"

echo
if [ "$failures" -eq 0 ]; then echo "All audit checks passed."; else echo "$failures audit check(s) failed."; exit 1; fi
