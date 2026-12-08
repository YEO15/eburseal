#!/usr/bin/env bash
# setup-db.sh — B2/C1 in production: local PostgreSQL for EburSeal. Idempotent.
#
# Usage (as root on the server, WildFly running):
#   deploy/db/setup-db.sh <env-dir> [--rotate-password]
#     env-dir           : the environment directory used by deploy.sh (/opt/eburseal/env/prod)
#     --rotate-password : gives eburseal_app a new password (database AND credential store)
#   Environment: JBOSS_HOME (default /opt/wildfly)
#
# What it does:
#  1. installs PostgreSQL (Ubuntu package: security updates by unattended-upgrades) and
#     checks it listens on localhost only (never reachable from the Internet);
#  2. creates the database "eburseal" and applies schema.sql + audit.sql + history.sql + accounts.sql + institution-keys.sql + onboarding.sql ONCE, as the owner;
#  3. least privilege: nobody but eburseal_app may connect, nobody may create objects;
#  4. password of eburseal_app, first time (or on rotation): 32 random bytes, stored
#       - in PostgreSQL as a SCRAM-SHA-256 verifier computed HERE: the clear password is
#         never sent to the database, so it can appear in no PostgreSQL log;
#       - in the Elytron credential store, encrypted (secrets.sh --db-password-stdin).
#     It is never written to a file, a command line or the terminal;
#  5. JDBC driver downloaded from Maven Central and checked against a pinned SHA-256;
#  6. writes <env-dir>/datasource.properties (no secret in it) for deploy.sh.
# Then run deploy.sh: it configures the datasource (datasource.cli) and deploys the API.
set -euo pipefail

die() { echo "ERROR: $*" >&2; exit 1; }
step() { echo; echo "== $*"; }

[ "$(id -u)" -eq 0 ] || die "run as root"
[ $# -ge 1 ] && [ $# -le 2 ] || die "usage: setup-db.sh <env-dir> [--rotate-password]"
ENV_DIR=$(cd "$1" && pwd) || die "env dir not found: $1"
ROTATE=0
case "${2-}" in
    "") ;;
    --rotate-password) ROTATE=1 ;;
    *) die "unknown option: $2" ;;
esac
JBOSS_HOME=$(readlink -f "${JBOSS_HOME:-/opt/wildfly}")
REPO=$(cd "$(dirname "$0")/../.." && pwd)
# Leave the caller's directory once every path is absolute: helpers run as another account
# (postgres, wildfly) cannot enter /home/ubuntu, and GNU find then fails silently.
cd /
DB=eburseal
APP_ROLE=eburseal_app
JDBC_VERSION=42.7.7
JDBC_SHA256=157963d60ae66d607e09466e8c0cdf8087e9cb20d0159899ffca96bca2528460
LIB_DIR=/opt/eburseal/lib

pg() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qtAX "$@"; }
owner=$(stat -c %U "$JBOSS_HOME/standalone") || die "WildFly not found in $JBOSS_HOME"

step "1. PostgreSQL"
if ! command -v pg_lsclusters >/dev/null; then
    apt-get update -q
    DEBIAN_FRONTEND=noninteractive apt-get install -y -q postgresql
fi
systemctl enable --now postgresql >/dev/null
listen=$(pg -c "SHOW listen_addresses")
[ "$listen" = localhost ] || die "listen_addresses is '$listen': must be 'localhost' (postgresql.conf)"
echo "$(pg -c "SHOW server_version") listening on localhost only"

step "2. Database and schema"
if [ "$(pg -c "SELECT 1 FROM pg_database WHERE datname='$DB'")" != 1 ]; then
    pg -c "CREATE DATABASE $DB"
    echo "database $DB created"
fi
if [ "$(pg -d "$DB" -c "SELECT to_regclass('public.diploma') IS NOT NULL")" != t ]; then
    [ "$(pg -c "SELECT 1 FROM pg_roles WHERE rolname='$APP_ROLE'")" != 1 ] \
        || die "role $APP_ROLE exists but table diploma does not: inconsistent state, check by hand"
    pg -d "$DB" -f - < "$REPO/deploy/db/schema.sql"
    echo "schema.sql applied"
fi
if [ "$(pg -d "$DB" -c "SELECT to_regclass('public.audit_event') IS NOT NULL")" != t ]; then
    pg -d "$DB" -f - < "$REPO/deploy/db/audit.sql"
    echo "audit.sql applied"
fi
if [ "$(pg -d "$DB" -c "SELECT to_regclass('public.revinfo') IS NOT NULL")" != t ]; then
    pg -d "$DB" -f - < "$REPO/deploy/db/history.sql"
    echo "history.sql applied"
fi
if [ "$(pg -d "$DB" -c "SELECT to_regclass('public.account') IS NOT NULL")" != t ]; then
    pg -d "$DB" -f - < "$REPO/deploy/db/accounts.sql"
    echo "accounts.sql applied (task 14): import the accounts with deploy/db/import-accounts.sh"
fi
if [ "$(pg -d "$DB" -c "SELECT to_regclass('public.institution_key') IS NOT NULL")" != t ]; then
    pg -d "$DB" -f - < "$REPO/deploy/db/institution-keys.sql"
    echo "institution-keys.sql applied (task 13)"
fi
if [ "$(pg -d "$DB" -c "SELECT to_regclass('public.account_activation') IS NOT NULL")" != t ]; then
    pg -d "$DB" -f - < "$REPO/deploy/db/onboarding.sql"
    echo "onboarding.sql applied (task 15)"
fi
if [ "$(pg -d "$DB" -c "SELECT to_regclass('public.diploma_template') IS NOT NULL")" != t ]; then
    pg -d "$DB" -f - < "$REPO/deploy/db/templates.sql"
    echo "templates.sql applied (task 21: diploma templates)"
fi
if [ "$(pg -d "$DB" -c "SELECT to_regclass('public.diploma_copy') IS NOT NULL")" != t ]; then
    pg -d "$DB" -f - < "$REPO/deploy/db/issuance.sql"
    echo "issuance.sql applied (task 9: one diploma per holder, copies)"
fi
if [ "$(pg -d "$DB" -c "SELECT count(*) FROM information_schema.columns WHERE table_name = 'diploma' AND column_name = 'revoked_at'")" = 0 ]; then
    pg -d "$DB" -f - < "$REPO/deploy/db/revocation.sql"
    echo "revocation.sql applied (task 11: dated, final revocation)"
fi

step "3. Least privilege"
pg -d "$DB" <<SQL
REVOKE ALL ON DATABASE $DB FROM PUBLIC;
GRANT CONNECT ON DATABASE $DB TO $APP_ROLE;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO $APP_ROLE;
SQL
echo "only $APP_ROLE may connect to $DB; no one may create objects in it"

step "4. Password of $APP_ROLE"
has_secret=$(runuser -u "$owner" -- "$JBOSS_HOME/bin/jboss-cli.sh" --connect --timeout=30000 \
    --command="/system-property=eburseal.db.password:read-resource" 2>/dev/null | grep -c '"outcome" => "success"' || true)
if [ "$has_secret" = 1 ] && [ "$ROTATE" = 0 ]; then
    echo "kept (already in the credential store; --rotate-password to change it)"
else
    pw=$(openssl rand -hex 32)
    # SCRAM-SHA-256 verifier (RFC 5802 / 7677), as PostgreSQL computes it itself.
    verifier=$(printf '%s' "$pw" | python3 -c '
import base64, hashlib, hmac, os, sys
pw = sys.stdin.buffer.read(); salt = os.urandom(16); it = 4096
salted = hashlib.pbkdf2_hmac("sha256", pw, salt, it)
ck = hmac.new(salted, b"Client Key", "sha256").digest()
sk = hmac.new(salted, b"Server Key", "sha256").digest()
b = lambda x: base64.b64encode(x).decode()
print(f"SCRAM-SHA-256${it}:{b(salt)}${b(hashlib.sha256(ck).digest())}:{b(sk)}")')
    printf "ALTER ROLE %s PASSWORD '%s';\n" "$APP_ROLE" "$verifier" | pg
    unset verifier
    printf '%s' "$pw" | JBOSS_HOME="$JBOSS_HOME" "$REPO/deploy/wildfly/secrets.sh" --db-password-stdin >/dev/null
    unset pw
    echo "new password: SCRAM verifier in PostgreSQL, encrypted in the credential store"
    [ "$ROTATE" = 1 ] && echo "rotation: run deploy.sh (or reload WildFly) for the datasource to use it"
fi

step "5. JDBC driver"
jar="$LIB_DIR/postgresql-$JDBC_VERSION.jar"
install -d -m 755 "$LIB_DIR"
if [ ! -f "$jar" ] || ! echo "$JDBC_SHA256  $jar" | sha256sum -c --quiet - 2>/dev/null; then
    tmp=$(mktemp)
    curl -fsSL -o "$tmp" "https://repo1.maven.org/maven2/org/postgresql/postgresql/$JDBC_VERSION/postgresql-$JDBC_VERSION.jar"
    echo "$JDBC_SHA256  $tmp" | sha256sum -c --quiet - || { rm -f "$tmp"; die "JDBC driver checksum mismatch"; }
    install -m 644 "$tmp" "$jar"
    rm -f "$tmp"
fi
echo "$jar (sha256 verified)"

step "6. datasource.properties"
props="$ENV_DIR/datasource.properties"
cat > "$props" <<EOF
# Written by deploy/db/setup-db.sh — no secret here (password: credential store).
db.driver.path=$jar
db.url=jdbc:postgresql://localhost:5432/$DB
db.user=$APP_ROLE
EOF
chown "root:$owner" "$props"
chmod 640 "$props"
echo "$props"

echo
echo "Database ready. Next: deploy/deploy.sh $ENV_DIR <api-war> [<www-dir>]"
