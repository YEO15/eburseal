#!/usr/bin/env bash
# renew-hook.sh — certbot deploy hook: installs a renewed Let's Encrypt certificate in WildFly.
#
# Installed once on the server (root):
#   ln -s <repo>/deploy/tls/renew-hook.sh /etc/letsencrypt/renewal-hooks/deploy/eburseal.sh
# certbot then runs it after every successful renewal, with RENEWED_LINEAGE set
# (e.g. /etc/letsencrypt/live/eburseal.me). It can also be run by hand to test:
#   RENEWED_LINEAGE=/etc/letsencrypt/live/eburseal.me deploy/tls/renew-hook.sh
# Environment: ENV_DIR (default /opt/eburseal/env/prod), JBOSS_HOME (default /opt/wildfly)
# The repository must be owned by root: certbot runs this script as root.
#
# Steps:
#  1. builds a PKCS#12 keystore from the new certificate, protected by a NEW random password
#     (the keystore password is rotated at every renewal, about every 60 days);
#  2. checks the keystore opens and holds the expected certificate BEFORE touching anything;
#  3. keeps the current keystore and the current (encrypted) password reference for rollback;
#  4. stores the new password in the credential store (secrets.sh), swaps the file, reloads;
#  5. checks that HTTPS now serves the new certificate; otherwise rolls back and fails.
# The password only exists in memory and in the credential store: never on disk, on a
# command line or in a log. Every step is logged to syslog (tag eburseal-tls).
set -euo pipefail

ENV_DIR=$(readlink -f "${ENV_DIR:-/opt/eburseal/env/prod}")
JBOSS_HOME=$(readlink -f "${JBOSS_HOME:-/opt/wildfly}")
REPO=$(cd "$(dirname "$(readlink -f "$0")")/../.." && pwd)
# Leave the caller's directory once every path is absolute: helpers run as another account
# (postgres, wildfly) cannot enter /home/ubuntu, and GNU find then fails silently.
cd /
LINEAGE=${RENEWED_LINEAGE:?RENEWED_LINEAGE not set (certbot sets it)}

log() { echo "$*"; logger -t eburseal-tls -- "$*" 2>/dev/null || true; }
die() { log "ERROR: $*"; exit 1; }

[ "$(id -u)" -eq 0 ] || die "run as root"
exec 9>/run/eburseal-tls.lock
flock -n 9 || die "another renewal is running"

owner=$(stat -c %U "$JBOSS_HOME/standalone") || die "WildFly not found in $JBOSS_HOME"
cli() { runuser -u "$owner" -- "$JBOSS_HOME/bin/jboss-cli.sh" --connect --timeout=30000 "$@"; }
prop() { { grep -E "^$2=" "$ENV_DIR/$1.properties" || true; } | head -1 | cut -d= -f2-; }

ks=$(prop tls tls.keystore.path)
[ -n "$ks" ] && [ -f "$ks" ] || die "tls.keystore.path not found in $ENV_DIR/tls.properties"
[ -f "$LINEAGE/fullchain.pem" ] && [ -f "$LINEAGE/privkey.pem" ] || die "no certificate in $LINEAGE"
domain=$(prop default-host default.domains)
port=$(prop default-host default.https.port)
host="www.$domain"
keytool=$(command -v keytool || echo "${JAVA_HOME:-/usr}/bin/keytool")
[ -x "$keytool" ] || die "keytool not found (set JAVA_HOME)"

fingerprint() { openssl x509 -noout -fingerprint -sha256 | cut -d= -f2; }
new_fp=$(fingerprint < "$LINEAGE/cert.pem")
log "renewal: installing certificate $new_fp ($(openssl x509 -noout -enddate < "$LINEAGE/cert.pem"))"

work=$(mktemp -d)
chmod 700 "$work"
trap 'rm -rf "$work"' EXIT

# 1. New keystore, new password (hex: safe for the CLI). The password goes to openssl and
#    keytool through the environment of those two commands only, never through argv.
pw=$(openssl rand -hex 32)
KSPASS=$pw openssl pkcs12 -export -name eburseal \
    -in "$LINEAGE/fullchain.pem" -inkey "$LINEAGE/privkey.pem" \
    -out "$work/new.p12" -passout env:KSPASS 2>/dev/null \
    || die "cannot build the keystore (certificate and private key do not match?)"
# 2. It must open with that password and hold the new certificate.
KSPASS=$pw "$keytool" -list -keystore "$work/new.p12" -storetype PKCS12 -storepass:env KSPASS >/dev/null \
    || die "new keystore does not open"
[ "$(KSPASS=$pw openssl pkcs12 -in "$work/new.p12" -passin env:KSPASS -nokeys -clcerts 2>/dev/null \
     | fingerprint)" = "$new_fp" ] || die "new keystore does not hold the renewed certificate"

# 3. Rollback material: the current file and the current ${ENC::...} reference (encrypted).
cp -p "$ks" "$work/old.p12"
old_ref=$(cli --command="/system-property=eburseal.tls.keystore.password:read-attribute(name=value)" \
          | grep -o '\${ENC::[^}]*}') || die "cannot read the current password reference"

rollback() {
    log "rollback: restoring the previous keystore and password"
    install -m 640 -o root -g "$owner" "$work/old.p12" "$ks"
    cli --command="/system-property=eburseal.tls.keystore.password:write-attribute(name=value,value=\"$old_ref\")" >/dev/null
    cli --command=reload >/dev/null
}

# 4. New password into the credential store, new file in place (atomic rename), reload.
printf '%s' "$pw" | JBOSS_HOME="$JBOSS_HOME" "$REPO/deploy/wildfly/secrets.sh" --keystore-password-stdin >/dev/null \
    || die "cannot store the new password"
unset pw
install -m 640 -o root -g "$owner" "$work/new.p12" "$ks.new"
mv -f "$ks.new" "$ks"
cli --command=reload >/dev/null

# 5. The server must now present the new certificate.
served=""
for _ in $(seq 30); do
    sleep 2
    served=$(echo | openssl s_client -connect "$host:$port" -servername "$host" 2>/dev/null \
             | fingerprint || true)
    [ "$served" = "$new_fp" ] && break
done
if [ "$served" != "$new_fp" ]; then
    rollback
    die "HTTPS does not serve the new certificate (got '${served:-nothing}'): rolled back"
fi
log "renewal OK: $host:$port serves $new_fp; keystore password rotated"
