#!/usr/bin/env bash
# accounts-check.sh — task 14: accounts live in PostgreSQL and every change takes effect at
# the next login, without restarting WildFly; the database enforces its own rules.
#
# Usage: API=... PASSWORD=... PGHOST=... PGUSER=... PGPASSWORD=... [INSECURE=1] deploy/ci/accounts-check.sh
#   Accounts expected (CI): ci-user (UTILISATEUR), ci-esatic (ISSUER, esatic), all with $PASSWORD.
#   Every change made here is undone before the end (the next CI steps use these accounts).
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
login() {   # login -> HTTP status
    "${CURL[@]}" -o /dev/null -w '%{http_code}' -X POST "$API/auth/login" \
        -H 'Content-Type: application/json' -d "{\"login\":\"$1\",\"password\":\"$hash\"}"
}
expect() {   # label expected actual
    [ "$3" = "$2" ] && pass "$1 ($3)" || fail "$1: expected $2, got $3"
}

echo "== Accounts are read from the database at each login"
expect "active account logs in" 200 "$(login ci-user)"

sql "UPDATE account SET status = 'DISABLED' WHERE login = 'ci-user'"
expect "disabled account refused at once, no restart" 401 "$(login ci-user)"
sql "UPDATE account SET status = 'ACTIVE' WHERE login = 'ci-user'"
expect "re-enabled account logs in again" 200 "$(login ci-user)"

sql "UPDATE institution SET status = 'SUSPENDED' WHERE institution_id = 'esatic'"
expect "staff of a suspended institution refused" 401 "$(login ci-esatic)"
sql "UPDATE institution SET status = 'ACTIVE' WHERE institution_id = 'esatic'"
expect "staff of a re-activated institution logs in" 200 "$(login ci-esatic)"

echo "== The database refuses what the application must never do (role eburseal_app)"
refused() {   # label statement
    if "${PSQL[@]}" -c "SET ROLE eburseal_app; $2" >/dev/null 2>&1; then
        fail "$1: accepted"
    else
        pass "$1: refused"
    fi
}
H='$argon2id$v=19$m=19456,t=2,p=1$c2FsdA$aGFzaA'
refused "delete an account" "DELETE FROM account WHERE login = 'ci-user'"
refused "change a role" "UPDATE account SET role = 'ADMINISTRATEUR' WHERE login = 'ci-user'"
refused "move an account to another institution" "UPDATE account SET institution_id = 'supcom' WHERE login = 'ci-esatic'"
refused "create a decoy account" "INSERT INTO account (login, role, password_hash) VALUES ('Admin', 'AUDITEUR', '$H')"
refused "issuer without institution" "INSERT INTO account (login, role, password_hash) VALUES ('ci-x', 'ISSUER', '$H')"
refused "clear-text password" "INSERT INTO account (login, role, password_hash) VALUES ('ci-y', 'AUDITEUR', 'secret')"
refused "look-alike login (case)" "INSERT INTO account (login, role, password_hash) VALUES ('CI-USER', 'AUDITEUR', '$H')"

echo
if [ "$failures" -eq 0 ]; then echo "All account checks passed."; else echo "$failures check(s) failed."; exit 1; fi
