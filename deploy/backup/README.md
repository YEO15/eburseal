# Backups (task 23)

One encrypted archive per night with **everything** needed to rebuild EburSeal after the loss
of the server: the PostgreSQL database and the key material that the database does not hold
(Elytron credential store and `standalone.xml`: diploma signing keys, audit-log key, token key;
`env/prod`). Without the keys, no diploma issued before the incident could be verified again.

## Design

| Part | Choice | Why |
|---|---|---|
| Encryption | [age](https://age-encryption.org) to a **public** key | the server can write backups but not read them: the private key stays offline with the administrator; age also detects any modification |
| No clear copy | dump and files assembled in memory (`/dev/shm`), streamed into age | the clear dump never reaches a disk |
| Local copies | `/var/backups/eburseal`, mode 700, the 7 most recent | fast restore after a mistake |
| Off-site copy (optional) | S3 bucket with **Object Lock**, IAM `s3:PutObject` only (`s3-backup-policy.json`) | neither an attacker on the server nor a mistake can delete or overwrite a backup |
| Schedule | systemd timer, every night 02:30–03:00, catches up after a shutdown | standard, logged in the journal (`journalctl -t eburseal-backup`) |
| Proof | `restore-check.sh`, in the CI at every pull request and by hand every month in production | a backup that was never restored is only a hope |

## Installation (production, once)

1. Key pair, on the administrator's computer (never on the server):
   `age-keygen -o eburseal-backup-key.txt` (keep this file in the password manager and on an
   offline medium), then `age-keygen -y eburseal-backup-key.txt` prints the public key `age1…`.
2. On the server: `sudo apt install age`, then `/opt/eburseal/env/prod/backup.properties`:
   ```
   backup.recipient=age1...
   ```
3. `sudo cp /opt/eburseal/deploy/backup/eburseal-backup.{service,timer} /etc/systemd/system/`
   `sudo systemctl daemon-reload && sudo systemctl enable --now eburseal-backup.timer`
4. First run by hand: `sudo systemctl start eburseal-backup && journalctl -t eburseal-backup -n 5`.

Off-site copy (optional): S3 bucket created **with Object Lock** (default retention, e.g. 30
days), the policy of `s3-backup-policy.json` (bucket name filled in) added to the instance's IAM
role, the AWS CLI installed, then `backup.s3=s3://<bucket>/backups` in `backup.properties`.

## Monthly restore drill

Bring the private key for the drill only, in memory, and remove it right after:
```
sudo install -m 600 /dev/stdin /dev/shm/key.txt      # paste the key, then Ctrl+D
sudo /opt/eburseal/deploy/backup/restore-check.sh /var/backups/eburseal/<latest>.tar.age /dev/shm/key.txt
sudo shred -u /dev/shm/key.txt
```
It decrypts, checks the manifest and the presence of the keys, restores into a separate
database (`eburseal_restore_check`, never the production one), counts the rows, then drops it.

## Disaster recovery (new server)

1. Install the server as in production (WildFly, PostgreSQL, `setup-db.sh`).
2. Decrypt the archive with the private key (`age -d -i key.txt archive.tar.age | tar -x`).
3. Stop WildFly; put back `eburseal-sks.cs` (in `standalone/data/`), `standalone.xml` and `env/`.
4. Restore the database: `pg_restore --clean --if-exists -d eburseal database.dump` (as postgres).
5. Start WildFly: the log must say "Audit log intact"; check an old diploma: `AUTHENTIC`.
