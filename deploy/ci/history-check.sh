#!/usr/bin/env bash
# history-check.sh — Envers: proves on the real database, after the integration run, that the
# history of diplomas is complete, faithful, attributed, linked to the C1 audit log and append-only.
# Run by the CI job "integration" AFTER api-integration.sh (which issues diplomas).
#
# Usage: PGHOST=... PGUSER=<owner> PGPASSWORD=... [PGDATABASE=...] deploy/ci/history-check.sh
#   The database owner only reads, and plays the attacker (every attack must be refused).
set -uo pipefail

PSQL=(psql -v ON_ERROR_STOP=1 -qtAX)
failures=0
pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; failures=$((failures + 1)); }
sql() { "${PSQL[@]}" -c "$1"; }

echo "== Completeness: every diploma has its creation revision"
n=$(sql "SELECT count(*) FROM diploma")
[ "${n:-0}" -gt 0 ] && pass "$n diploma(s) issued during the run" || fail "no diploma issued: nothing to check"
n=$(sql "SELECT count(*) FROM diploma d WHERE NOT EXISTS
         (SELECT 1 FROM diploma_aud a WHERE a.diploma_id = d.diploma_id AND a.revtype = 0)")
[ "$n" = 0 ] && pass "every diploma has a creation revision (revtype 0)" || fail "$n diploma(s) without history"

echo "== Fidelity: the history holds exactly the issued data"
n=$(sql "SELECT count(*) FROM diploma d JOIN diploma_aud a ON a.diploma_id = d.diploma_id AND a.revtype = 0
         WHERE (a.institution, a.holder_ref, a.title, a.issue_year, a.kid, a.signature, a.issued_at)
               IS DISTINCT FROM (d.institution, d.holder_ref, d.title, d.issue_year, d.kid, d.signature, d.issued_at)")
[ "$n" = 0 ] && pass "creation snapshots identical to the diplomas (signature included)" || fail "$n snapshot(s) differ"

echo "== Attribution: same actor and same request as the C1 audit entry"
n=$(sql "SELECT count(*) FROM revinfo WHERE actor = 'system' OR actor = 'anonymous'")
[ "$n" = 0 ] && pass "no revision without an authenticated author" || fail "$n revision(s) not attributed"
n=$(sql "SELECT count(*) FROM diploma_aud a JOIN revinfo r ON r.rev = a.rev WHERE a.revtype = 0
         AND NOT EXISTS (SELECT 1 FROM audit_event e WHERE e.event_type = 'DIPLOMA_ISSUED'
                         AND e.correlation_id = r.correlation_id AND e.actor = r.actor)")
[ "$n" = 0 ] && pass "each creation revision matches a DIPLOMA_ISSUED audit entry (actor + correlation id)" \
             || fail "$n revision(s) with no matching audit entry"
echo "== Revocation (task 11): dated in the history and linked to its audit entry"
n=$(sql "SELECT count(*) FROM diploma_aud WHERE revtype = 1 AND revoked")
[ "${n:-0}" -gt 0 ] && pass "$n revocation(s) in the history" || fail "no revocation in the history"
n=$(sql "SELECT count(*) FROM diploma_aud a JOIN revinfo r ON r.rev = a.rev WHERE a.revtype = 1 AND a.revoked
         AND (a.revoked_at IS NULL OR NOT EXISTS (SELECT 1 FROM audit_event e WHERE e.event_type = 'DIPLOMA_REVOKED'
              AND e.correlation_id = r.correlation_id AND e.actor = r.actor))")
[ "$n" = 0 ] && pass "each revocation is dated and matches a DIPLOMA_REVOKED audit entry" \
             || fail "$n revocation(s) undated or without audit entry"
# A plain "TRUNCATE revinfo" is already refused by the foreign key of diploma_aud, before any
# trigger: the stronger attack "TRUNCATE revinfo CASCADE" (empties both tables) is tested instead.
echo "== Append-only: the application account cannot rewrite history"
for stmt in "UPDATE revinfo SET actor='x'" "DELETE FROM revinfo" "TRUNCATE revinfo CASCADE" \
            "UPDATE diploma_aud SET revoked=true" "DELETE FROM diploma_aud" "TRUNCATE diploma_aud"; do
    if sql "SET ROLE eburseal_app; $stmt" >/dev/null 2>&1; then fail "eburseal_app can run: $stmt"
    else pass "eburseal_app refused: $stmt"; fi
done

echo "== Append-only even for the table owner (triggers)"
for stmt in "UPDATE revinfo SET actor='x'" "DELETE FROM revinfo" "TRUNCATE revinfo CASCADE" \
            "UPDATE diploma_aud SET revoked=true" "DELETE FROM diploma_aud" "TRUNCATE diploma_aud"; do
    if out=$(sql "$stmt" 2>&1); then
        fail "table owner can run: $stmt"
    elif grep -q "append-only" <<<"$out"; then
        pass "trigger refused the owner: $stmt"
    else
        fail "owner refused for another reason: $(head -1 <<<"$out")"
    fi
done

echo "== Revision numbers cannot be chosen"
if sql "INSERT INTO revinfo (rev, rev_timestamp, actor, correlation_id)
        VALUES (999999, 1, 'forger', gen_random_uuid())" >/dev/null 2>&1; then
    fail "a revision number could be forged"
else
    pass "explicit revision number refused (GENERATED ALWAYS AS IDENTITY)"
fi

echo
if [ "$failures" -eq 0 ]; then echo "All history checks passed."; else echo "$failures history check(s) failed."; exit 1; fi