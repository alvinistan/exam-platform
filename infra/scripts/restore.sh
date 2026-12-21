#!/usr/bin/env bash
# Restores a backup made by backup.sh onto an EMPTY server: a spare server for a rehearsal, or a replacement after
# losing the original. It refuses to run where a database already exists, so it cannot overwrite live data.
# Run it from the repository folder, checked out at the commit in the backup's manifest.
#
#   infra/scripts/restore.sh ~/backups/20261221-020000Z
#   BACKUP_PASSPHRASE_FILE=~/.backup-pass infra/scripts/restore.sh ~/backups/20261221-020000Z   # also puts back .env
#   infra/scripts/restore.sh s3://edubito-backups/server/20261221-020000Z                     # downloads it first
#
# Steps: check every file against the manifest, put back .env, the file volumes and each database, compare row
# counts table by table, start everything. It prints how long each step took: that is the measured restore time.
# Guide and record sheet: docs/operations/BACKUP_AND_RESTORE.md
set -euo pipefail
cd "$(dirname "$0")/../.."

SRC="${1:-}"
[ -n "$SRC" ] || { echo "usage: $0 <backup folder or s3://… URI>" >&2; exit 2; }
PROJECT="${COMPOSE_PROJECT_NAME:-leenex-exam}"
START=$(date +%s)
LAST=$START

die() { echo "ERROR: $*" >&2; exit 1; }
step() {
  local now; now=$(date +%s)
  [ "$now" = "$START" ] || echo "   ($((now - LAST)) s)"
  LAST=$now
  echo; echo "== $*"
}

COMPOSE_FILES=(-f infra/compose/docker-compose.yml)
[ -f infra/compose/docker-compose.production.yml ] && COMPOSE_FILES+=(-f infra/compose/docker-compose.production.yml)
dc() { docker compose --env-file .env "${COMPOSE_FILES[@]}" "$@"; }
# Commands run inside the database container. PG_LOCAL=1 runs them here instead (used to test this script).
pgx() { if [ -n "${PG_LOCAL:-}" ]; then "$@"; else dc exec -T postgres "$@"; fi; }

step "1/7 Backup files"
if [[ "$SRC" == s3://* ]]; then
  command -v aws >/dev/null || die "the aws CLI is needed to read $SRC."
  DIR="$(mktemp -d "$HOME/restore-XXXXXX")"
  aws s3 cp --recursive --only-show-errors "${SRC%/}/" "$DIR/"
  echo "Downloaded to $DIR"
else
  DIR="${SRC%/}"
fi
[ -f "$DIR/manifest.txt" ] || die "no manifest.txt in $DIR: not a backup made by backup.sh."
grep '^sha256 ' "$DIR/manifest.txt" | sed 's/^sha256 //' | (cd "$DIR" && sha256sum --check --quiet) \
  || die "a backup file is damaged or missing (checksum mismatch)."
echo "All $(grep -c '^sha256 ' "$DIR/manifest.txt") files match the manifest."
want=$(awk '/^commit /{print $2}' "$DIR/manifest.txt")
have=$(git rev-parse --short HEAD 2>/dev/null || echo unknown)
if [ "$want" != "$have" ]; then
  echo "NOTE: the backup was made at commit $want; this folder is at $have."
  echo "      Check out $want first unless you know the database migrations match."
fi

step "2/7 Settings (.env)"
if [ -f .env ]; then
  echo "Using the .env already here."
elif [ -f "$DIR/env.enc" ] && [ -n "${BACKUP_PASSPHRASE_FILE:-}" ]; then
  (umask 077 && openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$BACKUP_PASSPHRASE_FILE" \
    -in "$DIR/env.enc" -out .env) || die "could not decrypt env.enc (wrong passphrase?)."
  echo ".env put back from the backup."
else
  [ -n "${PG_LOCAL:-}" ] || die "no .env here. Copy the server's .env here, or set BACKUP_PASSPHRASE_FILE to decrypt env.enc."
fi
if [ -z "${PG_LOCAL:-}" ] && [ -n "${SITE_ADDRESS_OVERRIDE:-}" ]; then
  # A rehearsal on a spare server must not take over the real domain's certificate.
  sed -i '/^SITE_ADDRESS=/d' .env && printf 'SITE_ADDRESS=%s\n' "$SITE_ADDRESS_OVERRIDE" >> .env
  echo "SITE_ADDRESS set to $SITE_ADDRESS_OVERRIDE for this server."
fi

step "3/7 Safety check: this server must be empty"
if [ -z "${PG_LOCAL:-}" ]; then
  if docker volume inspect "${PROJECT}_pgdata" >/dev/null 2>&1; then
    die "this server already has a database (volume ${PROJECT}_pgdata). Restore only onto an empty server."
  fi
fi
echo "No database here yet."

step "4/7 File volumes"
for f in "$DIR"/vol-*.tar.gz; do
  [ -e "$f" ] || { echo "No file volumes in this backup."; break; }
  name=$(basename "$f" .tar.gz); name=${name#vol-}
  if [ -n "${PG_LOCAL:-}" ]; then echo "$name: skipped (test mode)"; continue; fi
  vol="${PROJECT}_${name}"
  docker volume create --label "com.docker.compose.project=$PROJECT" --label "com.docker.compose.volume=$name" \
    "$vol" >/dev/null
  docker run --rm -v "$vol":/data -v "$DIR":/backup:ro alpine:3 tar xzf "/backup/vol-$name.tar.gz" -C /data
  echo "$name: restored"
done

step "5/7 Databases"
if [ -z "${PG_LOCAL:-}" ]; then
  # The init script makes every service database and role, with the passwords in .env.
  dc up -d --wait --wait-timeout 180 postgres
fi
for f in "$DIR"/db-*.dump; do
  db=$(basename "$f" .dump); db=${db#db-}
  if [ -z "$(pgx psql -U postgres -At -c "SELECT 1 FROM pg_database WHERE datname = '$db'")" ]; then
    echo "NOTE: $db is not made by the init script; creating it owned by postgres."
    pgx psql -U postgres -v ON_ERROR_STOP=1 -c "CREATE DATABASE \"$db\""
  fi
  pgx pg_restore -U postgres -d "$db" --exit-on-error --single-transaction < "$f" \
    || die "restoring $db failed; nothing of $db was kept. Fix the cause and start again on an empty server."
  echo "$db: restored"
done

step "6/7 Row counts against the manifest"
bad=0
checked=0
while read -r _ db table expected; do
  got=$(pgx psql -U postgres -At -d "$db" -c "SELECT count(*) FROM $table") || got="missing"
  checked=$((checked + 1))
  if [ "$got" != "$expected" ]; then
    echo "MISMATCH $db $table: backup $expected, restored $got"
    bad=$((bad + 1))
  fi
done < <(grep '^rows ' "$DIR/manifest.txt")
[ "$bad" -eq 0 ] || die "$bad of $checked tables differ from the backup."
echo "All $checked tables have the same number of rows as the backup."

step "7/7 Start everything"
if [ -z "${PG_LOCAL:-}" ]; then
  dc up -d --wait --wait-timeout 300
  dc ps
fi
now=$(date +%s)
echo "   ($((now - LAST)) s)"
echo
echo "Restore complete in $(( (now - START) / 60 )) min $(( (now - START) % 60 )) s (backup $(awk '/^backup /{print $2}' "$DIR/manifest.txt"))."
echo "Next: infra/scripts/smoke-check.sh <this server's address>, then the checks in docs/operations/BACKUP_AND_RESTORE.md."
