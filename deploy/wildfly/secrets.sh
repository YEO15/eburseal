#!/usr/bin/env bash
# secrets.sh — A3: puts EburSeal's secrets in the Elytron credential store. Idempotent.
#
# Usage (on the server, as root or as the account owning WildFly):
#   deploy/wildfly/secrets.sh [--keystore-password-stdin | --db-password-stdin]
#     --keystore-password-stdin : reads the TLS keystore password on the standard input
#                                 (never on the command line) and stores it encrypted.
#     --db-password-stdin       : same for the password of the database account (B2),
#                                 stored as eburseal.db.password (${ENC::...}).
#   Environment: JBOSS_HOME (default /opt/wildfly)
#
# What it does:
#  1. secrets.cli: secret-key credential store (AES key) + expression encryption;
#  2. the store file is made readable by the WildFly account only (600);
#  3. creates the Ed25519 signing keys ONCE (diplomas, tokens), if they do not exist:
#       eburseal.<name>.kid / .public  plain system properties (public values)
#       eburseal.<name>.seed           ${ENC::...} encrypted expression (the private key)
#     Existing keys are NEVER replaced: a new diploma key would make every issued diploma
#     unverifiable (rotation = new kid + old public key in eburseal.diploma.previous).
#     + eburseal.audit.key (${ENC::...}): HMAC key of the audit log (C1), also created once.
#     + eburseal.keys.master (${ENC::...}): root of the institution keys (task 13): seals the
#       keys stored in PostgreSQL and derives the platform keys. Created once, never replaced.
#  4. optionally stores the keystore password as eburseal.tls.keystore.password (${ENC::...}),
#     or the database password as eburseal.db.password (${ENC::...}).
#
# Secrets never appear on a command line, in the CLI history (--file mode keeps none) or in
# the output: they go through a temporary file readable by the WildFly account only, deleted
# right after use.
set -euo pipefail

die() { echo "ERROR: $*" >&2; exit 1; }

# Only known options: a typo must stop the script here, before anything is changed,
# instead of ending with "Secrets OK" while nothing was stored.
[ $# -le 1 ] || die "at most one option"
case "${1-}" in
    ""|--keystore-password-stdin|--db-password-stdin) ;;
    *) die "unknown option: $1 (expected --keystore-password-stdin or --db-password-stdin)" ;;
esac

JBOSS_HOME=${JBOSS_HOME:-/opt/wildfly}
HERE=$(cd "$(dirname "$0")" && pwd)
JBOSS_HOME=$(readlink -f "$JBOSS_HOME")
# Leave the caller's directory once every path is absolute: helpers run as another account
# (postgres, wildfly) cannot enter /home/ubuntu, and GNU find then fails silently.
cd /
[ -x "$JBOSS_HOME/bin/jboss-cli.sh" ] || die "WildFly not found in $JBOSS_HOME"
command -v openssl >/dev/null || die "openssl is required"

owner=$(stat -c %U "$JBOSS_HOME/standalone")
as_owner() {
    if [ "$(id -u)" -eq 0 ] && [ "$owner" != root ]; then runuser -u "$owner" -- "$@"; else "$@"; fi
}
cli() { as_owner "$JBOSS_HOME/bin/jboss-cli.sh" --connect --timeout=30000 "$@"; }

# Private work area for the temporary CLI files holding secrets.
work=$(as_owner mktemp -d)
chmod 700 "$work"
trap 'as_owner find "$work" -type f -exec shred -u {} + 2>/dev/null; as_owner rm -rf "$work"' EXIT

# Runs CLI commands read from stdin through a 600 file (the CLI history stays empty).
cli_secret() {
    local f="$work/cmd.cli"
    as_owner sh -c "umask 077; cat > '$f'"
    cli --file="$f"
    as_owner shred -u "$f"
}

has_property() {
    cli --command="/system-property=$1:read-resource" 2>/dev/null | grep -q '"outcome" => "success"'
}

b64url() { base64 -w0 | tr '+/' '-_' | tr -d '='; }

echo "== Credential store"
cli --file="$HERE/cli/secrets.cli" >/dev/null
store="$JBOSS_HOME/standalone/data/eburseal-sks.cs"
[ -f "$store" ] || die "credential store not created: $store"
chmod 600 "$store"
echo "$store (600, $(stat -c %U "$store"))"

# Creates an encrypted system property from a clear value read on stdin.
add_encrypted_property() {   # name ; value on stdin
    local name=$1 value
    value=$(cat)
    [ -n "$value" ] || die "empty value for $name"
    # Only characters that cannot break the CLI command (base64url keys, hex passwords...).
    [[ $value =~ ^[A-Za-z0-9._~+/=-]+$ ]] || die "$name: unsupported characters (use letters, digits, . _ ~ + / = -)"
    local expr
    expr=$(printf '/subsystem=elytron/expression=encryption:create-expression(resolver=eburseal,clear-text="%s")\n' "$value" \
           | cli_secret | grep -o '\${ENC::eburseal:[A-Za-z0-9+/=]*}') || die "encryption failed for $name"
    unset value
    if has_property "$name"; then
        cli --command="/system-property=$name:write-attribute(name=value,value=\"$expr\")" >/dev/null
    else
        cli --command="/system-property=$name:add(value=\"$expr\")" >/dev/null
    fi
}

add_plain_property() {   # name value (public data only)
    if has_property "$1"; then
        cli --command="/system-property=$1:write-attribute(name=value,value=\"$2\")" >/dev/null
    else
        cli --command="/system-property=$1:add(value=\"$2\")" >/dev/null
    fi
}

ensure_signing_key() {   # name kid-prefix
    local prefix="eburseal.$1"
    if has_property "$prefix.seed"; then
        echo "$prefix: kept (kid $(cli --command="/system-property=$prefix.kid:read-attribute(name=value)" \
             | grep -o '"result" => "[^"]*"' | cut -d'"' -f4))"
        return
    fi
    local pem seed pub kid
    pem=$(openssl genpkey -algorithm ed25519)
    seed=$(printf '%s\n' "$pem" | openssl pkey -outform DER | tail -c 32 | b64url)
    pub=$(printf '%s\n' "$pem" | openssl pkey -pubout -outform DER | tail -c 32 | b64url)
    unset pem
    kid="$2-$(date -u +%Y%m%d)"
    printf '%s' "$seed" | add_encrypted_property "$prefix.seed"
    unset seed
    add_plain_property "$prefix.public" "$pub"
    add_plain_property "$prefix.kid" "$kid"
    echo "$prefix: CREATED (kid $kid, public $pub)"
}

echo "== Signing keys"
ensure_signing_key diploma supcom
ensure_signing_key token auth

# C1: key of the audit log HMAC chain (32 random bytes). Created once, never replaced:
# a new key would make every existing entry look forged.
echo "== Audit key"
if has_property eburseal.audit.key; then
    echo "eburseal.audit.key: kept"
else
    openssl rand 32 | b64url | add_encrypted_property eburseal.audit.key
    echo "eburseal.audit.key: CREATED (encrypted)"
fi

# Task 13: root of the institution keys. Created once, never replaced: a new one could no
# longer open the keys already sealed in the database (every diploma would become unverifiable).
echo "== Institution keys master"
if has_property eburseal.keys.master; then
    echo "eburseal.keys.master: kept"
else
    openssl rand 32 | b64url | add_encrypted_property eburseal.keys.master
    echo "eburseal.keys.master: CREATED (encrypted) - it is in the nightly backup (task 23)"
fi

if [ "${1-}" = "--keystore-password-stdin" ]; then
    echo "== TLS keystore password"
    add_encrypted_property eburseal.tls.keystore.password
    echo "eburseal.tls.keystore.password: stored encrypted"
fi

if [ "${1-}" = "--db-password-stdin" ]; then
    echo "== Database password"
    add_encrypted_property eburseal.db.password
    echo "eburseal.db.password: stored encrypted"
fi

echo
echo "Secrets OK (reload required for new values: deploy.sh / tls.cli end with reload)."