#!/usr/bin/env bash
# restore-check.sh — task 23: proves that a backup can really be restored.
# A backup that was never restored is only a hope.
#
# Usage (root): deploy/backup/restore-check.sh <archive.tar.age> <age-identity-file> [database]
#   1. decrypts the archive in memory (tmpfs) with the administrator's PRIVATE key;
#   2. checks the manifest (SHA-256 of the dump) and the presence of the key material
#      (credential store, standalone.xml, environment);
#   3. restores the dump into a SEPARATE database (default eburseal_restore_check, never the
#      production one), prints the row count of each table, then drops it.
# The private key is never needed on the server otherwise: bring it for the drill only
# (e.g. in /dev/shm) and delete it right after.
# CI / remote database: PGHOST, PGUSER, PGPASSWORD set -> plain psql / pg_restore
#   (PG_RESTORE may name another command, see backup.sh).
set -euo pipefail
umask 077

die() { echo "ERROR: $*" >&2; exit 1; }
[ $# -ge 2 ] && [ $# -le 3 ] || die "usage: restore-check.sh <archive.tar.age> <identity-file> [database]"
ARCHIVE=$(readlink -f "$1")
IDENTITY=$(readlink -f "$2")
TARGET=${3:-eburseal_restore_check}
cd /
[[ $TARGET =~ ^[a-z_][a-z0-9_]{0,62}$ ]] || die "invalid database name"
[ "$TARGET" != eburseal ] || die "refusing to restore over the production database"
[ -r "$ARCHIVE" ] && [ -r "$IDENTITY" ] || die "cannot read the archive or the identity file"

read -ra PGRESTORE <<< "${PG_RESTORE:-pg_restore}"
if [ -n "${PGHOST-}" ]; then
    psql_() { psql -v ON_ERROR_STOP=1 -qtAX "$@"; }
    restore() { "${PGRESTORE[@]}" --exit-on-error --no-owner --no-privileges "$@"; }
else
    [ "$(id -u)" -eq 0 ] || die "run as root (or set PGHOST)"
    psql_() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qtAX "$@"; }
    restore() { runuser -u postgres -- pg_restore --exit-on-error --no-owner --no-privileges "$@"; }
fi

WORK=$(mktemp -d -p "$( [ -d /dev/shm ] && echo /dev/shm || echo /tmp)")
trap 'rm -rf "$WORK"; psql_ -d postgres -c "DROP DATABASE IF EXISTS $TARGET" >/dev/null 2>&1 || true' EXIT

age --decrypt --identity "$IDENTITY" --output "$WORK/archive.tar" "$ARCHIVE" 2>/dev/null \
    || die "cannot decrypt: wrong private key, or archive damaged or modified (age checks integrity)"
tar --extract --file="$WORK/archive.tar" --directory="$WORK" --no-same-owner
rm -f "$WORK/archive.tar"
B=$(find "$WORK" -mindepth 1 -maxdepth 1 -type d -name 'eburseal-*' | head -1)
[ -n "$B" ] || die "not an EburSeal backup"
chmod -R go-rwx "$WORK"

echo "== Archive $(basename "$ARCHIVE")"
sed 's/^/   /' "$B/MANIFEST"
expected=$(sed -n 's/^database.sha256=//p' "$B/MANIFEST")
[ "$(sha256sum "$B/database.dump" | cut -d' ' -f1)" = "$expected" ] || die "database dump does not match its manifest"
echo "   dump SHA-256 matches the manifest"
for f in eburseal-sks.cs standalone.xml env; do
    [ -e "$B/$f" ] || die "key material missing from the backup: $f"
done
grep -q 'ENC::' "$B/standalone.xml" || die "standalone.xml holds no encrypted secret: wrong file?"
echo "   key material present: credential store, standalone.xml, environment"

psql_ -d postgres -c "DROP DATABASE IF EXISTS $TARGET" >/dev/null 2>&1
psql_ -d postgres -c "CREATE DATABASE $TARGET" >/dev/null
# Read by this script and passed on stdin: postgres never needs access to the work area.
restore --dbname="$TARGET" < "$B/database.dump"
echo "== Restored into $TARGET"
for table in $(psql_ -d "$TARGET" -c "SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY 1"); do
    printf '   %-20s %s rows\n' "$table" "$(psql_ -d "$TARGET" -c "SELECT count(*) FROM public.\"$table\"")"
done
echo "RESTORE CHECK PASSED (the temporary database is dropped now)"
