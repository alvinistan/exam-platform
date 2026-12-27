#!/usr/bin/env bash
# One complete backup of the platform: every service database, every file volume, the server's settings
# (encrypted) and a manifest to check a restore against. Run it on the server from the repository folder.
#
#   infra/scripts/backup.sh                                  # to ~/backups/<date-time>/
#   BACKUP_PASSPHRASE_FILE=~/.backup-pass infra/scripts/backup.sh   # also keeps .env, encrypted with that passphrase
#   BACKUP_S3_URI=s3://edubito-backups/server infra/scripts/backup.sh   # then copies the folder to S3 (aws CLI)
#
# What a backup folder holds (docs/operations/BACKUP_AND_RESTORE.md):
#   db-<name>.dump        pg_dump custom format of each service database (identity, catalog, …, billing)
#   globals.sql           roles and grants (for reference; a restore lets the init script make the roles)
#   vol-<name>.tar.gz     each file volume: question pictures, study materials, lesson media, certificates
#   env.enc               the server's .env, encrypted (only with BACKUP_PASSPHRASE_FILE)
#   manifest.txt          commit, image versions, row counts per table, and a SHA-256 for every file
#
# It never prints a secret and stops at the first problem. Local copies older than KEEP (default 7) are removed.
set -euo pipefail
umask 077
cd "$(dirname "$0")/../.."

BACKUPS="${BACKUPS:-$HOME/backups}"
KEEP="${KEEP:-7}"
PROJECT="${COMPOSE_PROJECT_NAME:-leenex-exam}"
# File volumes worth keeping. Missing ones (a volume this server never had) are skipped with a note.
VOLUMES="${VOLUMES:-catalogmedia knowledgematerials contentmedia caddy_data}"
STAMP="$(date -u +%Y%m%d-%H%M%SZ)"
DIR="$BACKUPS/$STAMP"

die() { echo "ERROR: $*" >&2; exit 1; }
step() { echo; echo "== $*"; }

COMPOSE_FILES=(-f infra/compose/docker-compose.yml)
[ -f infra/compose/docker-compose.production.yml ] && COMPOSE_FILES+=(-f infra/compose/docker-compose.production.yml)
dc() { docker compose --env-file .env "${COMPOSE_FILES[@]}" "$@"; }
# Commands run inside the database container. PG_LOCAL=1 runs them here instead (used to test this script).
pgx() { if [ -n "${PG_LOCAL:-}" ]; then "$@"; else dc exec -T postgres "$@"; fi; }

[ -f .env ] || [ -n "${PG_LOCAL:-}" ] || die "run this from the repository folder on the server (no .env here)."
command -v sha256sum >/dev/null || die "sha256sum is missing."

step "1/5 Checks"
free_gb=$(df -Pk "$(dirname "$BACKUPS")" | awk 'NR==2 {print int($4/1024/1024)}')
[ "$free_gb" -ge 2 ] || die "less than 2 GB free for the backup."
pgx pg_isready -U postgres >/dev/null || die "the database is not running."
mkdir -p "$DIR"
chmod 700 "$BACKUPS" "$DIR"
echo "Backing up to $DIR"

step "2/5 Databases"
DBS=$(pgx psql -U postgres -At -c \
  "SELECT datname FROM pg_database WHERE NOT datistemplate AND datname <> 'postgres' ORDER BY datname")
[ -n "$DBS" ] || die "no service databases found."
for db in $DBS; do
  pgx pg_dump -U postgres -Fc -d "$db" > "$DIR/db-$db.dump"
  [ -s "$DIR/db-$db.dump" ] || die "the backup of $db is empty."
  echo "$db: $(du -h "$DIR/db-$db.dump" | cut -f1)"
done
# Roles without their passwords (the passwords live in .env).
pgx pg_dumpall -U postgres --globals-only --no-role-passwords > "$DIR/globals.sql"

step "3/5 Files"
for name in $VOLUMES; do
  vol="${PROJECT}_${name}"
  if [ -n "${PG_LOCAL:-}" ] || ! docker volume inspect "$vol" >/dev/null 2>&1; then
    echo "$name: no such volume here, skipped"
    continue
  fi
  docker run --rm -v "$vol":/data:ro -v "$DIR":/backup alpine:3 tar czf "/backup/vol-$name.tar.gz" -C /data .
  echo "$name: $(du -h "$DIR/vol-$name.tar.gz" | cut -f1)"
done

step "4/5 Settings"
if [ -n "${BACKUP_PASSPHRASE_FILE:-}" ]; then
  [ -r "$BACKUP_PASSPHRASE_FILE" ] || die "cannot read BACKUP_PASSPHRASE_FILE."
  openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass "file:$BACKUP_PASSPHRASE_FILE" -in .env -out "$DIR/env.enc"
  echo ".env kept, encrypted"
else
  echo "NOTE: .env not kept (set BACKUP_PASSPHRASE_FILE to keep it encrypted). Keep a copy of .env somewhere safe:"
  echo "      without it, a restore needs every password and key to be set again."
fi

step "5/5 Manifest"
{
  echo "backup $STAMP"
  echo "host $(hostname)"
  # The server files are copied by CI; its Git checkout may not point at the deployed release.
  if [ -z "${PG_LOCAL:-}" ] && [ -f infra/compose/docker-compose.production.yml ]; then
    release=$(dc config --images | sed -n 's/.*:postgres-\([0-9a-f]\{40\}\)$/\1/p')
    [ -n "$release" ] || die "cannot identify the pinned release"
    echo "commit $release"
  else
    echo "commit $(git rev-parse HEAD 2>/dev/null || echo unknown)"
  fi
  if [ -z "${PG_LOCAL:-}" ]; then
    dc images --format '{{.Repository}}:{{.Tag}} {{.ID}}' 2>/dev/null | sed 's/^/image /' || true
  fi
  for db in $DBS; do
    # Exact row counts per table, so a restore can be checked table by table.
    pgx psql -U postgres -At -d "$db" -c "
      SELECT format('rows %s %s %s', current_database(), quote_ident(schemaname) || '.' || quote_ident(relname),
             (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I.%I', schemaname, relname),
                                                false, true, '')))[1]::text)
      FROM pg_stat_user_tables ORDER BY schemaname, relname"
  done
  (cd "$DIR" && sha256sum -- *.dump globals.sql $(ls vol-*.tar.gz env.enc 2>/dev/null)) | sed 's/^/sha256 /'
} > "$DIR/manifest.txt"
echo "$(grep -c '^rows ' "$DIR/manifest.txt") tables counted, $(grep -c '^sha256 ' "$DIR/manifest.txt") files"
echo "Total: $(du -sh "$DIR" | cut -f1)"

if [ -n "${BACKUP_S3_URI:-}" ]; then
  command -v aws >/dev/null || die "BACKUP_S3_URI is set but the aws CLI is missing."
  aws s3 cp --recursive --only-show-errors "$DIR" "${BACKUP_S3_URI%/}/$STAMP/"
  echo "Copied to ${BACKUP_S3_URI%/}/$STAMP/"
fi

# Keep the newest KEEP local backups.
ls -1d "$BACKUPS"/*/ 2>/dev/null | sort | head -n -"$KEEP" | xargs -r rm -rf
echo
echo "Backup complete: $DIR"
