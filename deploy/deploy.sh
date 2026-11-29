#!/usr/bin/env bash
# deploy.sh — deploys EburSeal on a WildFly server, dev or prod (T4/T5).
#
# Usage (as root on the server, or as the user owning WildFly in dev):
#   deploy/deploy.sh <env-dir> <api-war> [<www-dir>]
#     env-dir : directory of the environment's .properties, kept OUTSIDE the repository
#               (prod: /opt/eburseal/env/prod ; dev: deploy/wildfly/env/dev, git-ignored)
#               required: tls, default-host, api, security, datasource ; optional: admin-host
#               (datasource.properties is written by deploy/db/setup-db.sh, run it first)
#               (A3: no password in them: secrets live in the Elytron credential store)
#     api-war : the API archive built by Maven (backend/api/target/api-1.0.war)
#     www-dir : optional, built PWA to publish (copied into default.path)
#   Environment: JBOSS_HOME (default /opt/wildfly)
#                INSECURE=1 accepts a self-signed certificate in the final check (dev only)
#
# The same scripts serve every environment: only the .properties change (consigne du prof).
# Each step is idempotent: the script can be run again after a failure or for an update.
set -euo pipefail

die() { echo "ERROR: $*" >&2; exit 1; }
step() { echo; echo "== $*"; }

[ $# -ge 2 ] && [ $# -le 3 ] || die "usage: deploy.sh <env-dir> <api-war> [<www-dir>]"
ENV_DIR=$(cd "$1" && pwd) || die "env dir not found: $1"
WAR=$2
WWW=${3-}
JBOSS_HOME=${JBOSS_HOME:-/opt/wildfly}
REPO=$(cd "$(dirname "$0")/.." && pwd)
CLI_DIR="$REPO/deploy/wildfly/cli"

# jboss-cli must run as the account that owns WildFly (local authentication through its
# files). When the script runs as root, it drops to that account for every CLI call.
owner=$(stat -c %U "$JBOSS_HOME/standalone" 2>/dev/null || echo "")
cli() {
    if [ "$(id -u)" -eq 0 ] && [ -n "$owner" ] && [ "$owner" != root ]; then
        runuser -u "$owner" -- "$JBOSS_HOME/bin/jboss-cli.sh" --connect "$@"
    else
        "$JBOSS_HOME/bin/jboss-cli.sh" --connect "$@"
    fi
}
# Value of a key in a .properties file; empty (not an error) when the key is absent.
prop() { { grep -E "^$2=" "$ENV_DIR/$1.properties" || true; } | head -1 | cut -d= -f2-; }

step "1. Checks"
[ -x "$JBOSS_HOME/bin/jboss-cli.sh" ] || die "WildFly not found in $JBOSS_HOME"
for p in tls default-host api security; do
    [ -f "$ENV_DIR/$p.properties" ] || die "missing $ENV_DIR/$p.properties"
done
# B2/C1: the API stores diplomas and the audit log in PostgreSQL.
[ -f "$ENV_DIR/datasource.properties" ] || die "missing $ENV_DIR/datasource.properties (run deploy/db/setup-db.sh first)"
# The environment directory holds paths (and, before A3, a password): never world-readable.
if [ -n "$(find "$ENV_DIR" -maxdepth 1 -name '*.properties' -perm /o+r 2>/dev/null)" ]; then
    die "$ENV_DIR has world-readable .properties (chmod 600 / 640 them)"
fi
# jboss-cli runs as the WildFly account: it must be able to read every .properties
# (otherwise the configuration stops half-way with "Permission denied").
for f in "$ENV_DIR"/*.properties; do
    if [ "$(id -u)" -eq 0 ] && [ -n "$owner" ] && [ "$owner" != root ]; then
        runuser -u "$owner" -- test -r "$f" || die "$owner cannot read $f (chown root:$owner, chmod 640)"
    fi
done
[ -f "$WAR" ] || die "WAR not found: $WAR"
expected_war="$(prop api api.name)-$(prop api api.version).war"
[ "$(basename "$WAR")" = "$expected_war" ] || die "WAR must be named $expected_war (api.properties)"
cli --command=':read-attribute(name=server-state)' | grep -q running || die "WildFly is not running"
echo "WildFly   : $JBOSS_HOME (running)"
echo "Env       : $ENV_DIR"
echo "WAR       : $WAR"
echo "WAR sha256: $(sha256sum "$WAR" | cut -d' ' -f1)"
echo "Commit    : $(git -C "$REPO" rev-parse --short HEAD 2>/dev/null || echo unknown)"

step "2. Secrets (Elytron credential store, A3)"
# The keystore password must not stay in clear in tls.properties: if it is still there
# (installation before A3), it is moved into the credential store once.
legacy=$(prop tls tls.keystore.password)
migrated=0
if [ -n "$legacy" ]; then
    migrated=1
    printf '%s' "$legacy" | JBOSS_HOME="$JBOSS_HOME" "$REPO/deploy/wildfly/secrets.sh" --keystore-password-stdin
    unset legacy
    echo "WARNING: tls.keystore.password is now in the credential store."
    echo "         Delete that line from $ENV_DIR/tls.properties."
else
    JBOSS_HOME="$JBOSS_HOME" "$REPO/deploy/wildfly/secrets.sh"
fi

step "3. Static site (PWA)"
# Before the server configuration: WildFly's file handler for default.path fails at
# reload if the directory does not exist yet (the site would then answer 404).
WWW_TARGET=$(prop default-host default.path)
mkdir -p "$WWW_TARGET"
if [ -n "$WWW" ]; then
    [ -f "$WWW/index.html" ] || die "no index.html in $WWW"
    cp -R "$WWW/." "$WWW_TARGET/"
    echo "Published $WWW -> $WWW_TARGET"
else
    echo "No PWA given: $WWW_TARGET left unchanged"
fi
[ -f "$WWW_TARGET/index.html" ] || die "$WWW_TARGET has no index.html (give a www-dir)"
# Read-only for WildFly: a flaw in the server cannot rewrite the site.
chmod -R a+rX,go-w "$WWW_TARGET"

step "4. Server configuration (TLS 1.3, hosts, security headers, authentication)"
cli --file="$CLI_DIR/tls.cli"          --properties="$ENV_DIR/tls.properties"
cli --file="$CLI_DIR/default-host.cli" --properties="$ENV_DIR/default-host.properties"
cli --file="$CLI_DIR/add-api.cli"      --properties="$ENV_DIR/api.properties"
if [ -f "$ENV_DIR/admin-host.properties" ]; then
    cli --file="$CLI_DIR/add-host.cli" --properties="$ENV_DIR/admin-host.properties"
fi
cli --file="$CLI_DIR/security.cli"     --properties="$ENV_DIR/security.properties"
# B2/C1: PostgreSQL datasource (password only as an encrypted reference)
cli --file="$CLI_DIR/datasource.cli"   --properties="$ENV_DIR/datasource.properties"

if [ "$migrated" = 1 ]; then
    # The old configuration snapshots still hold the clear password: delete them (WildFly
    # keeps writing new ones, which only contain the encrypted value).
    find "$JBOSS_HOME/standalone/configuration/standalone_xml_history" -mindepth 1 -maxdepth 1 \
         ! -name current -exec rm -rf {} + 2>/dev/null || true
    echo "Old configuration snapshots (clear keystore password) deleted."
    echo "Recommended: also change the keystore password (it was readable before A3)."
fi

step "5. API"
cli --command="deploy $WAR --force"

step "6. Smoke test"
domain=$(prop default-host default.domains)
port=$(prop default-host default.https.port)
suffix=$([ "$port" = 443 ] && echo "" || echo ":$port")
CURL=(curl -sS --max-time 15 -o /dev/null -w '%{http_code}')
[ "${INSECURE:-0}" = 1 ] && CURL+=(-k)
www=$("${CURL[@]}" "https://www.$domain$suffix/") || www=000
api=$("${CURL[@]}" "https://api.$domain$suffix/api/info") || api=000
hsts=$(curl -sSI --max-time 15 $([ "${INSECURE:-0}" = 1 ] && echo -k) "https://www.$domain$suffix/" \
       | grep -ci '^strict-transport-security' || true)
# C1: correlation id on API responses (proves the new version runs; the audit chain was
# checked against the database at startup, a failure would have stopped the deployment)
corr=$(curl -sSI --max-time 15 $([ "${INSECURE:-0}" = 1 ] && echo -k) "https://api.$domain$suffix/api/info" \
       | grep -ci '^x-correlation-id' || true)
echo "https://www.$domain$suffix/         -> $www"
echo "https://api.$domain$suffix/api/info -> $api"
echo "HSTS header                         -> $([ "$hsts" -ge 1 ] && echo present || echo MISSING)"
echo "X-Correlation-Id (C1)               -> $([ "$corr" -ge 1 ] && echo present || echo MISSING)"
[ "$www" = 200 ] && [ "$api" = 200 ] && [ "$hsts" -ge 1 ] && [ "$corr" -ge 1 ] || die "smoke test failed"

echo
echo "Deployment OK."
