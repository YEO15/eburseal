#!/usr/bin/env bash
# import-accounts.sh — task 14: puts accounts made by AccountTool into PostgreSQL.
#
# Usage:
#   production (as root, local PostgreSQL): deploy/db/import-accounts.sh <accounts-file>
#   CI or remote database: PGHOST/PGUSER/PGPASSWORD/PGDATABASE set -> plain psql is used.
#
# <accounts-file>: lines "login:ROLE:institution:$argon2id$..." as printed by AccountTool
# (the former users.txt keeps working as is). Lines starting with '#' are ignored.
#
# Safe by construction:
#  - every line is checked BEFORE anything is written; one invalid line = nothing imported;
#  - everything happens in ONE transaction (all or nothing);
#  - an existing login is never overwritten (no silent password change): it is skipped;
#  - an institution named by a staff account is created ACTIVE if missing (its name can be
#    set later from the administration interface, task 19);
#  - values reach psql through its standard input, never on a command line (visible to
#    every process), and hashes are never printed.
set -euo pipefail

die() { echo "ERROR: $*" >&2; exit 1; }

[ $# -eq 1 ] || die "usage: import-accounts.sh <accounts-file>"
[ -r "$1" ] || die "cannot read $1"
FILE=$(readlink -f "$1")   # resolved BEFORE leaving the current directory
cd /   # run from anywhere, even a directory the postgres account cannot enter

if [ -n "${PGHOST-}" ]; then
    pg() { psql -v ON_ERROR_STOP=1 -qtAX "$@"; }
else
    [ "$(id -u)" -eq 0 ] || die "run as root (or set PGHOST for a remote database)"
    pg() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qtAX -d eburseal "$@"; }
fi

LOGIN_RE='^[A-Za-z0-9._@-]{1,64}$'
ROLE_RE='^(UTILISATEUR|ADMINISTRATEUR|AUDITEUR|ISSUER|INSTITUTION_ADMIN)$'
INSTITUTION_RE='^[a-z0-9-]{2,40}$'
HASH_RE='^\$argon2id\$v=19\$m=[0-9]+,t=[0-9]+,p=[0-9]+\$[A-Za-z0-9+/]+\$[A-Za-z0-9+/]+$'
DECOYS=' admin administrator root test eburseal '

sql=$(mktemp)
trap 'rm -f "$sql"' EXIT
chmod 600 "$sql"
n=0; count=0
while IFS= read -r line || [ -n "$line" ]; do
    n=$((n + 1))
    line=${line%$'\r'}
    [[ -z "$line" || "$line" == \#* ]] && continue
    IFS=: read -r login role institution hash extra <<<"$line"
    [ -z "${extra-}" ] || die "line $n: too many fields"
    [[ $login =~ $LOGIN_RE ]] || die "line $n: invalid login"
    [[ $role =~ $ROLE_RE ]] || die "line $n: invalid role"
    [[ $hash =~ $HASH_RE ]] || die "line $n: not an Argon2id hash"
    [[ $DECOYS == *" ${login,,} "* ]] && die "line $n: '$login' is a decoy login, never a real account"
    case $role in
        ISSUER|INSTITUTION_ADMIN) [[ $institution =~ $INSTITUTION_RE ]] || die "line $n: $role needs an institution" ;;
        *) [ -z "$institution" ] || die "line $n: $role has no institution" ;;
    esac
    {
        # Validated values contain no quote nor backslash: \set is safe, and :'x' quotes them.
        printf "\\\\set login '%s'\n\\\\set role '%s'\n\\\\set hash '%s'\n" "$login" "$role" "$hash"
        if [ -n "$institution" ]; then
            printf "\\\\set inst '%s'\n" "$institution"
            echo "INSERT INTO institution (institution_id, name) VALUES (:'inst', :'inst') ON CONFLICT DO NOTHING;"
            echo "INSERT INTO account (login, role, institution_id, password_hash) VALUES (:'login', :'role', :'inst', :'hash') ON CONFLICT DO NOTHING RETURNING 'added: ' || login;"
        else
            echo "INSERT INTO account (login, role, password_hash) VALUES (:'login', :'role', :'hash') ON CONFLICT DO NOTHING RETURNING 'added: ' || login;"
        fi
    } >> "$sql"
    count=$((count + 1))
done < "$FILE"

[ "$count" -gt 0 ] || die "no account in $FILE"
pg --single-transaction -f - < "$sql"
echo "$count account line(s) checked; existing logins were left unchanged."
pg -c "SELECT role || ': ' || count(*) FROM account WHERE status = 'ACTIVE' GROUP BY role ORDER BY role"
