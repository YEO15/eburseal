#!/usr/bin/env bash
# backup.sh — task 23: nightly encrypted backup of EburSeal (database AND keys).
#
# What is saved, in ONE archive:
#   - the PostgreSQL database (pg_dump, consistent snapshot, custom format);
#   - what the database alone cannot give back: the Elytron credential store and
#     standalone.xml (signing keys of the diplomas, audit-log key, token key, all ${ENC::...}),
#     and the environment files (env/prod). Without them no former diploma could be verified.
#
# Security:
#   - encrypted with age to a PUBLIC key: the server can write backups but cannot read them;
#     the private key stays offline (administrator), so a compromised server reveals nothing
#     of the past backups;
#   - nothing in clear ever touches the disk: dump and files are streamed into age;
#   - optional copy to an S3 bucket with Object Lock: the server may only ADD objects
#     (IAM policy s3:PutObject), so neither an attacker nor a mistake can delete a backup.
#
# Usage (root): deploy/backup/backup.sh <env-dir>          e.g. /opt/eburseal/env/prod
#   <env-dir>/backup.properties:
#     backup.recipient=age1...          public key (age-keygen -y on the administrator's key)
#     backup.dir=/var/backups/eburseal  local copies (optional, this is the default)
#     backup.keep=7                     local copies kept (optional, default 7)
#     backup.s3=s3://bucket/prefix      off-site copy (optional)
# CI / remote database: PGHOST, PGUSER, PGPASSWORD, PGDATABASE set -> plain pg_dump.
#   PG_DUMP / PG_RESTORE may name other commands (the CI runs the server's own version in
#   Docker: pg_dump refuses a server newer than itself).
set -euo pipefail
umask 077

die() { echo "ERROR: $*" >&2; logger -t eburseal-backup "FAILED: $*" 2>/dev/null || true; exit 1; }

[ $# -eq 1 ] || die "usage: backup.sh <env-dir>"
ENV_DIR=$(readlink -f "$1")
JBOSS_HOME=$(readlink -f "${JBOSS_HOME:-/opt/wildfly}")
cd /   # helpers run as postgres cannot enter the caller's directory

PROPS="$ENV_DIR/backup.properties"
[ -r "$PROPS" ] || die "missing $PROPS"
prop() { sed -n "s/^$1=//p" "$PROPS" | tail -1; }
RECIPIENT=$(prop backup.recipient)
DIR=$(prop backup.dir); DIR=${DIR:-/var/backups/eburseal}
KEEP=$(prop backup.keep); KEEP=${KEEP:-7}
S3=$(prop backup.s3)

[[ $RECIPIENT =~ ^age1[0-9a-z]{58}$ ]] || die "backup.recipient must be an age public key (age1...)"
[[ $KEEP =~ ^[1-9][0-9]?$ ]] || die "backup.keep must be 1 to 99"
[ -z "$S3" ] || [[ $S3 =~ ^s3://[a-z0-9.-]{3,63}(/[A-Za-z0-9._/-]*)?$ ]] || die "backup.s3 must look like s3://bucket/prefix"
command -v age >/dev/null || die "age is not installed (apt install age)"
[ -z "$S3" ] || command -v aws >/dev/null || die "aws CLI is not installed"

STORE="$JBOSS_HOME/standalone/data/eburseal-sks.cs"
CONFIG="$JBOSS_HOME/standalone/configuration/standalone.xml"
for f in "$STORE" "$CONFIG"; do [ -r "$f" ] || die "cannot read $f"; done

read -ra PGDUMP <<< "${PG_DUMP:-pg_dump}"
read -ra PGRESTORE <<< "${PG_RESTORE:-pg_restore}"
if [ -n "${PGHOST-}" ]; then
    dump() { "${PGDUMP[@]}" --format=custom --no-password "${PGDATABASE:-postgres}"; }
else
    [ "$(id -u)" -eq 0 ] || die "run as root (or set PGHOST)"
    dump() { runuser -u postgres -- pg_dump --format=custom eburseal; }
fi

mkdir -p "$DIR"
chmod 700 "$DIR"
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
OUT="$DIR/eburseal-$STAMP.tar.age"
# Work area in memory (tmpfs) when available: the clear dump never reaches a disk.
WORK=$(mktemp -d -p "$( [ -d /dev/shm ] && echo /dev/shm || echo "$DIR")")
trap 'rm -rf "$WORK"; rm -f "$OUT.part"' EXIT

mkdir "$WORK/eburseal-$STAMP"
B="$WORK/eburseal-$STAMP"
dump > "$B/database.dump"
cp -p "$STORE" "$CONFIG" "$B/"
cp -rp "$ENV_DIR" "$B/env"
{
    echo "created=$STAMP"
    echo "host=$(hostname)"
    echo "database.sha256=$(sha256sum "$B/database.dump" | cut -d' ' -f1)"
    echo "tables.with.data=$("${PGRESTORE[@]}" --list < "$B/database.dump" | grep -c ' TABLE DATA ' || true)"
} > "$B/MANIFEST"

tar --create --file=- --directory="$WORK" --owner=0 --group=0 --numeric-owner "eburseal-$STAMP" \
    | age --encrypt --recipient "$RECIPIENT" --output "$OUT.part"
mv "$OUT.part" "$OUT"
rm -rf "$WORK"

SIZE=$(stat -c %s "$OUT")
if [ -n "$S3" ]; then
    # Object Lock on the bucket keeps every version for its retention period.
    aws s3 cp --only-show-errors "$OUT" "${S3%/}/$(basename "$OUT")"
fi

# Local rotation: the KEEP most recent archives only.
ls -1t "$DIR"/eburseal-*.tar.age | tail -n +$((KEEP + 1)) | xargs -r rm -f

MSG="OK $(basename "$OUT") ($SIZE bytes)${S3:+, copied to $S3}"
echo "$MSG"
logger -t eburseal-backup "$MSG" 2>/dev/null || true
