# Automatic renewal of the TLS certificate

Certificate: Let's Encrypt wildcard `eburseal.me` + `*.eburseal.me` (one certificate for every
virtual host thanks to SNI). A wildcard can only be validated by DNS-01: a TXT record
`_acme-challenge.eburseal.me` must be created at each renewal.

## Design

| Part | Choice | Why |
|---|---|---|
| DNS | AWS Route 53 hosts the `eburseal.me` zone (Namecheap stays the registrar) | Namecheap's DNS API is not available to small accounts |
| Credentials | IAM **role** of the EC2 instance, read through IMDSv2 | no access key stored on the server |
| Rights | `route53-acme-policy.json`: only UPSERT/DELETE of the TXT record `_acme-challenge.eburseal.me` | a compromised server cannot redirect `www` or `api`, nor touch CAA |
| Renewal | certbot `dns-route53` plugin, systemd timer (twice a day, renews at 30 days left) | standard, no custom ACME code |
| Installation | `renew-hook.sh` (certbot deploy hook) | new PKCS#12 with a **new random password** (rotated every ~60 days, stored encrypted by `secrets.sh`), checked before use, reload, check of the served certificate, automatic rollback |

## One-time setup (1 December 2026)

1. Route 53 → Create hosted zone `eburseal.me` (public). Note the zone id and the 4 NS servers.
2. Recreate the records that exist at Namecheap (A `@`, `www`, `api`, CAA...), TTL 300.
3. IAM → Policies → Create: `route53-acme-policy.json` with `HOSTED_ZONE_ID` replaced.
   IAM → Roles → Create: trusted entity EC2, this policy only → attach the role to the
   instance (EC2 → Actions → Security → Modify IAM role).
4. Namecheap → Domain → Nameservers: Custom DNS → the 4 Route 53 servers. Wait until
   `dig NS eburseal.me +short` shows them.
5. On the server (root):
   ```
   apt install python3-certbot-dns-route53       # or: snap install certbot-dns-route53
   ln -s <repo>/deploy/tls/renew-hook.sh /etc/letsencrypt/renewal-hooks/deploy/eburseal.sh
   certbot certonly --dns-route53 --cert-name eburseal.me -d eburseal.me -d '*.eburseal.me'
   certbot renew --dry-run                        # renewal path works (staging, no change)
   RENEWED_LINEAGE=/etc/letsencrypt/live/eburseal.me /etc/letsencrypt/renewal-hooks/deploy/eburseal.sh
   systemctl list-timers | grep certbot           # automatic renewal scheduled
   ```
6. Follow-up: `journalctl -t eburseal-tls` shows each renewal (or its rollback).

The repository on the server must be owned by root: certbot runs the hook as root.
