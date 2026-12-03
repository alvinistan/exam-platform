#!/usr/bin/env bash
# Upgrades a running server to the AI extension (Phases 2–13) in one go, after `git pull` of the merged code.
# See docs/ai/DEPLOYMENT_AI.md. Safe to run again: every step only does what is still missing.
#
# Run from the repository root on the server:
#   infra/scripts/upgrade-ai.sh https://leenexlabs.duckdns.org
# Use another compose command (for example with your own override file) with:
#   COMPOSE="docker compose -f infra/compose/docker-compose.yml -f my-override.yml --env-file .env" infra/scripts/upgrade-ai.sh …
#
# It never prints a secret. It stops at the first problem. Before the backup it only adds missing secrets to .env.
set -euo pipefail
cd "$(dirname "$0")/../.."
SITE="${1:-}"
COMPOSE="${COMPOSE:-docker compose -f infra/compose/docker-compose.yml --env-file .env}"
BACKUPS="${BACKUPS:-$HOME/backups}"
MIN_MEMORY_MB="${MIN_MEMORY_MB:-700}"
MIN_DISK_GB="${MIN_DISK_GB:-5}"
STAMP="$(date +%F-%H%M)"

step() { printf '\n== %s\n' "$*"; }
die() { printf 'STOPPED: %s\n' "$*" >&2; exit 1; }

step "1/8 Checks before changing anything"
[ -f .env ] || die ".env is missing. Run this from the repository root on the server."
command -v docker >/dev/null || die "docker is not installed."
available=$(awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo)
echo "memory available: ${available} MB (knowledge-service needs about 300–400 MB)"
if [ "$available" -lt "$MIN_MEMORY_MB" ] && [ -z "${IGNORE_MEMORY:-}" ]; then
  die "less than ${MIN_MEMORY_MB} MB available. A larger instance is a paid AWS change and needs the client's approval. (IGNORE_MEMORY=1 to go on anyway.)"
fi
disk=$(df -Pk . | awk 'NR==2 {print int($4/1024/1024)}')
echo "disk free: ${disk} GB"
[ "$disk" -ge "$MIN_DISK_GB" ] || die "less than ${MIN_DISK_GB} GB of free disk for the images and backups."

step "2/8 New secrets in .env (made here, never shown)"
# First, because the new compose file refuses to run without them. The old .env is kept, readable only by you.
mkdir -p "$BACKUPS"
install -m 600 .env "$BACKUPS/env-before-ai-$STAMP"
add_secret() { # name, bytes
  if grep -Eq "^$1=.+" .env && ! grep -Eq "^$1=change-me" .env; then
    echo "$1 already set"
  else
    sed -i "/^$1=/d" .env
    echo "$1=$(openssl rand -hex "$2")" >> .env
    echo "$1 added"
  fi
}
add_secret KNOWLEDGE_DB_PASSWORD 24
add_secret KNOWLEDGE_SERVICE_CLIENT_SECRET 32
$COMPOSE ps >/dev/null || die "the compose command doesn't work: $COMPOSE"

step "3/8 Backup of every database and the uploaded files"
$COMPOSE exec -T postgres pg_dumpall -U postgres | gzip > "$BACKUPS/before-ai-$STAMP.sql.gz"
[ -s "$BACKUPS/before-ai-$STAMP.sql.gz" ] || die "the database backup is empty."
echo "database: $BACKUPS/before-ai-$STAMP.sql.gz ($(du -h "$BACKUPS/before-ai-$STAMP.sql.gz" | cut -f1))"
for vol in $(docker volume ls -q | grep -E '(catalogmedia|knowledgematerials)$' || true); do
  docker run --rm -v "$vol":/data:ro -v "$BACKUPS":/backup alpine tar czf "/backup/$vol-$STAMP.tar.gz" -C /data .
  echo "files: $BACKUPS/$vol-$STAMP.tar.gz"
done
echo "Copy these files off the server too."

step "4/8 Building the images (this takes a while)"
$COMPOSE build

step "5/8 Database with pgvector"
$COMPOSE up -d postgres
for _ in $(seq 1 60); do
  [ "$($COMPOSE ps postgres --format '{{.Health}}' 2>/dev/null)" = healthy ] && break
  sleep 2
done
[ "$($COMPOSE ps postgres --format '{{.Health}}')" = healthy ] || die "the database isn't healthy. See 'If something goes wrong' in docs/ai/DEPLOYMENT_AI.md."

step "6/8 The knowledge database (only what is missing)"
$COMPOSE exec -T postgres sh -s < infra/scripts/add-knowledge-database.sh

step "7/8 Starting every service (migrations run as they start)"
$COMPOSE up -d --wait --wait-timeout 600 || {
  $COMPOSE ps
  die "a service didn't become healthy. Its log: $COMPOSE logs --tail 200 <service>"
}
$COMPOSE ps

step "8/8 Checks from outside"
if [ -n "$SITE" ]; then
  infra/scripts/smoke-check.sh "$SITE"
else
  echo "No site address given; run: infra/scripts/smoke-check.sh https://your-site"
fi

printf '\nDone. Next steps (docs/ai/DEPLOYMENT_AI.md, "After the upgrade"): create the categories, make reviewers, add AI keys and a budget when the client gives them.\n'
