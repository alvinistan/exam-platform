# Backup and restore

A backup is only proven once it has been restored. This guide covers the nightly backup, the restore onto an empty
server, and the rehearsal that measures how much data could be lost and how long recovery takes.

Scripts: `infra/scripts/backup.sh` and `infra/scripts/restore.sh`. Both stop at the first problem and never print a
secret.

## What a backup holds

One folder per backup, named by its UTC time (`~/backups/20261221-203000Z/`):

| File | What it is |
| --- | --- |
| `db-<name>.dump` | Each service database (identity, catalog, assessment, learning, knowledge, content, billing), `pg_dump` custom format |
| `globals.sql` | Roles and grants, without passwords. For reference: a restore lets the init script make the roles |
| `vol-catalogmedia.tar.gz` | Question pictures |
| `vol-knowledgematerials.tar.gz` | Uploaded study materials (books, notes, past papers) |
| `vol-contentmedia.tar.gz` | Lesson media |
| `vol-caddy_data.tar.gz` | HTTPS certificates (saves re-issuing them after a restore) |
| `env.enc` | The server's `.env`, encrypted, only when `BACKUP_PASSPHRASE_FILE` is set |
| `manifest.txt` | Commit, image versions, the exact row count of every table, and a SHA-256 of every file |

**Keep `.env` safe either way.** It holds every password and key. Without it a restore must set them all again, and
AI provider keys saved in Admin → AI settings cannot be read, because they are encrypted with `KNOWLEDGE_AI_SECRET_KEY`.
The Google, Apple, email and PayHere secrets saved in Admin → Sign-in & payment keys are encrypted with
`SETTINGS_SECRET_KEY`. If that is empty, each service uses a key in its own volume (`identitykeys`, `billingkeys`), which the
backup leaves out on purpose: next to the databases it would open them. So set `SETTINGS_SECRET_KEY`, or enter the secrets
again after a restore (start with `IDENTITY_IGNORE_SAVED_SETTINGS=true` if nobody can sign in).
Either let the backup keep it encrypted (below), or keep a copy in a password manager after every change.

## Nightly backup

1. Make a passphrase file once, readable only by you, and store the same passphrase in a password manager:

   ```bash
   openssl rand -base64 32 > ~/.backup-pass && chmod 600 ~/.backup-pass
   ```

2. Run a backup by hand and read the output:

   ```bash
   cd ~/exam-platform
   BACKUP_PASSPHRASE_FILE=~/.backup-pass infra/scripts/backup.sh
   ```

3. Schedule it with `crontab -e`, for 02:00 Sri Lanka time (20:30 UTC, outside exam hours), copying each backup to
   S3 when the bucket exists (the aws CLI with an access key that can write to that bucket only):

   ```cron
   30 20 * * * cd $HOME/exam-platform && BACKUP_PASSPHRASE_FILE=$HOME/.backup-pass BACKUP_S3_URI=s3://edubito-backups/server infra/scripts/backup.sh >> $HOME/backups/backup.log 2>&1
   ```

The newest 7 backups stay on the server (`KEEP=` to change). S3 keeps its own copies under its lifecycle rules.

Run the pre-release backup with writes paused (maintenance window), so the row-count manifest and file archives correspond to the dumps. The backup is not a cross-database atomic snapshot while students/admins are writing.

**What a nightly backup does not cover.** Anything after the last backup is lost if the server fails: up to a day of
attempts and payments. Continuous database backup (WAL archiving, section 7 of the infrastructure proposal) closes that
gap and is the next step after this.

## Restore onto an empty server

`restore.sh` refuses to run where a database already exists, so it cannot overwrite live data. On the new server:

1. Install Docker, clone the repository and check out the commit named in the backup's `manifest.txt`.
2. Copy the backup folder there, or use its S3 address directly.
3. Run:

   ```bash
   BACKUP_PASSPHRASE_FILE=~/.backup-pass infra/scripts/restore.sh ~/backups/20261221-203000Z
   # or: infra/scripts/restore.sh s3://edubito-backups/server/20261221-203000Z
   ```

It checks every file against the manifest, puts back `.env` (unless one is already there), the file volumes and each
database, compares every table's row count with the backup, then starts everything. It prints the time for each step
and the total.

After a real loss, move the static IP (or the DNS record) to the new server, then run
`infra/scripts/smoke-check.sh https://<domain>` and the checks below.

## Rehearsal (before launch, then every quarter)

Use a spare Lightsail server of the same size, made only for the rehearsal and deleted afterwards.

**Keep the copy away from students and money.** The restored `.env` holds the real keys. Before step 4, edit `.env`
on the spare server:

- set `SITE_ADDRESS_OVERRIDE` when running the restore (below) so the copy does not ask for the real domain's
  certificate;
- set `PAYMENT_PROVIDER=NONE`, blank `PAYHERE_MERCHANT_SECRET` and `PAYHERE_APP_SECRET`, and disable sandbox;
- set `PAYMENTS_IGNORE_SAVED_SETTINGS=true` and `IDENTITY_IGNORE_SAVED_SETTINGS=true`, so the copy takes no payments and sends
  no email with details saved in Admin;
- blank `OPENAI_API_KEY`, `GEMINI_API_KEY` and `AI_COMPATIBLE_API_KEY`, and do not start AI jobs (keys saved in AI
  settings are restored too, so leave AI settings alone);
- leave `PUBLIC_BASE_URL` pointing at the spare server's address.

Steps:

1. Note the time of the backup you will restore (from its folder name) and the time you start.
2. Make the spare server, install Docker, clone and check out the manifest's commit, and `docker login` if the
   images are private. Set `RELEASE_SHA` to the full commit in the manifest, and verify `docker compose images` matches the recorded image IDs.
3. Copy the backup, then decrypt only `.env` first to edit it as above:

   ```bash
   openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass file:$HOME/.backup-pass -in BACKUP/env.enc -out .env && chmod 600 .env
   ```

4. Restore, with the spare server's address:

   ```bash
   SITE_ADDRESS_OVERRIDE="restore.example.com" infra/scripts/restore.sh ~/BACKUP
   ```

5. Check: `infra/scripts/smoke-check.sh https://restore.example.com`; sign in as admin (Google sign-in needs the
   spare's address in the OAuth client, or skip this and check through the database); open an exam, a question with a
   picture, a study material and a lesson; open one student's attempt history and a payment.
6. Record the results in the sheet below, then delete the spare server and its snapshots.

### Record sheet

| Item | Result |
| --- | --- |
| Date and who ran it |  |
| Backup used (folder name) and its size |  |
| Commit restored |  |
| Restore time printed by `restore.sh` |  |
| Total time from start to working site (this is the measured recovery time) |  |
| Data lost if this had been real: time from the backup to the start of the rehearsal |  |
| Row-count check (all tables equal?) |  |
| Smoke check (passed / failed items) |  |
| Pictures, study materials, lessons open? |  |
| Problems found and what was changed |  |

Agreed targets go in the infrastructure proposal (section 14). Until continuous backup is set up, the data-loss
figure is the time since the last nightly backup.

## If something goes wrong

- **Checksum mismatch:** a file was damaged or is missing. Use the previous backup.
- **A database fails to restore:** `pg_restore` stops, and that database is left empty. Read the message, fix the
  cause (usually a commit that does not match the backup), delete the spare server's volumes
  (`docker compose … down -v`, only on the spare server) and start again.
- **Row counts differ:** the backup and the restored database disagree. Do not use this copy; keep the output for
  investigation.
