#!/usr/bin/env bash
# persistence-check.sh — A3: a diploma and a token must survive a server restart.
#
# Usage: API=... PASSWORD=... [INSECURE=1] deploy/ci/persistence-check.sh issue  <state-dir>
#        API=...              [INSECURE=1] deploy/ci/persistence-check.sh verify <state-dir>
#   issue : logs in as ci-issuer, issues a diploma, keeps the diploma and the token;
#   verify: (after the restart) the same diploma must still be AUTHENTIC and the token
#           issued before the restart must still be accepted.
# Before A3 the keys were generated at every start: "verify" failed (FORGED, 401).
set -euo pipefail

: "${API:?API base URL required}"
mode=${1:?issue|verify}
state=${2:?state directory required}
CURL=(curl -sS --max-time 20)
[ "${INSECURE:-0}" = "1" ] && CURL+=(-k)
mkdir -p "$state"

case "$mode" in
issue)
    : "${PASSWORD:?PASSWORD required}"
    hash=$(printf '%s' "$PASSWORD" | openssl dgst -sha3-224 | awk '{print $NF}')
    token=$("${CURL[@]}" -X POST "$API/auth/login" -H 'Content-Type: application/json' \
            -d "{\"login\":\"ci-issuer\",\"password\":\"$hash\"}" | jq -r .access_token)
    [ -n "$token" ] && [ "$token" != null ] || { echo "FAIL  login"; exit 1; }
    holder=$(printf 'cd%.0s' $(seq 32))
    "${CURL[@]}" -X POST "$API/diplomas" -H 'Content-Type: application/json' -H "Authorization: Bearer $token" \
        -d "{\"holderRef\":\"$holder\",\"title\":\"Master\",\"year\":2026}" > "$state/diploma.json"
    jq -e .signature "$state/diploma.json" >/dev/null || { echo "FAIL  issuance"; exit 1; }
    printf '%s' "$token" > "$state/token"
    echo "PASS  diploma issued before restart (kid $(jq -r .kid "$state/diploma.json"))"
    ;;
verify)
    verdict=$("${CURL[@]}" -X POST "$API/verify" -H 'Content-Type: application/json' \
              --data-binary @"$state/diploma.json" | jq -r .verdict)
    if [ "$verdict" = AUTHENTIC ]; then echo "PASS  diploma still AUTHENTIC after restart"
    else echo "FAIL  diploma after restart: $verdict"; exit 1; fi
    status=$("${CURL[@]}" -o /dev/null -w '%{http_code}' -X POST "$API/diplomas" \
             -H 'Content-Type: application/json' -H "Authorization: Bearer $(cat "$state/token")" \
             -d "{\"holderRef\":\"$(printf 'ef%.0s' $(seq 32))\",\"title\":\"Master\",\"year\":2026}")
    if [ "$status" = 201 ]; then echo "PASS  token issued before restart still accepted"
    else echo "FAIL  token after restart: $status"; exit 1; fi
    ;;
*) echo "usage: persistence-check.sh issue|verify <state-dir>"; exit 2 ;;
esac
