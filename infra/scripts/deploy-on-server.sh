#!/usr/bin/env bash
# Puts one release on a server. Sent over SSH and run there by .github/workflows/deploy-server.yml, for the test site and
# for production alike. It stops at the first problem, before the running site is changed where possible.
#
#   LEENEX_IMAGES_FROM_CI  the Docker Hub repository
#   RELEASE_SHA            the commit whose images to run
#   EXPECTED_URL           the site this server must be, for example https://edubito.com
#   BACKUP_FIRST           true: save every database before anything changes
set -euo pipefail

cd "$HOME/exam-platform"
dc() {
  docker compose --env-file .env \
    -f infra/compose/docker-compose.yml -f infra/compose/docker-compose.production.yml "$@"
}

# Settings Learning and AI need. Existing values are never changed; missing ones are added with new
# random values. Only the names are printed. The last five copies of .env are kept as backups.
cp -p .env ".env.backup-$(date -u +%Y%m%d%H%M%S)"
ls -1t .env.backup-* | tail -n +6 | xargs -r rm -f
chmod 600 .env
newsecret() { openssl rand -hex 32 2>/dev/null || tr -dc 'A-Za-z0-9' </dev/urandom | head -c 64; }
add() {
  if ! grep -Eq "^$1=.+" .env; then
    sed -i "/^$1=\s*$/d" .env
    [ -z "$(tail -c 1 .env)" ] || echo >> .env
    printf '%s=%s\n' "$1" "$2" >> .env
    echo "Added $1 to .env"
  fi
}
add LEENEX_IMAGES "$LEENEX_IMAGES_FROM_CI"
export LEENEX_IMAGES="$LEENEX_IMAGES_FROM_CI"
# SITE_ADDRESS and PUBLIC_BASE_URL must already be explicitly configured.
for key in KNOWLEDGE_DB_PASSWORD CONTENT_DB_PASSWORD KNOWLEDGE_SERVICE_CLIENT_SECRET \
           CONTENT_SERVICE_CLIENT_SECRET CONTENT_MEDIA_SIGNING_KEY; do
  add "$key" "$(newsecret)"
done

echo "Checking Docker Compose configuration..."
dc config --format json | python3 infra/scripts/validate-production.py "$RELEASE_SHA"

# The right server? Each has its own data, so a release must never land on the other one.
public_url=$(dc config --format json | python3 -c 'import json,sys; print(json.load(sys.stdin)["services"]["identity-service"]["environment"]["PUBLIC_BASE_URL"])')
if [ "${public_url%/}" != "$EXPECTED_URL" ]; then
  echo "::error::This server is set up as $public_url, not $EXPECTED_URL. The running site was not changed."
  exit 1
fi
# A site started under another Compose project name keeps its data in other volumes: a release would start empty beside it.
project=$(dc config --format json | python3 -c 'import json,sys; print(json.load(sys.stdin)["name"])')
for port in 80 443; do
  holder=$(docker ps --filter "publish=$port" --format '{{.Names}} (project: {{.Label "com.docker.compose.project"}})')
  if [ -n "$holder" ] && ! grep -qF "(project: $project)" <<<"$holder"; then
    echo "::error::Port $port is used by $holder, not by the project $project. The running site was not changed."
    exit 1
  fi
done

if [ "${BACKUP_FIRST:-false}" = true ]; then
  up=$(dc ps --status running --services </dev/null)
  if grep -qx postgres <<<"$up"; then
    backups="$HOME/backups/before-release"
    dir="$backups/$(date -u +%Y%m%d-%H%M%SZ)"
    (umask 077; mkdir -p "$dir")
    chmod 700 "$backups" "$dir"
    echo "Saving the databases to $dir..."
    dbs=$(dc exec -T postgres psql -U postgres -At -c \
      "SELECT datname FROM pg_database WHERE NOT datistemplate AND datname <> 'postgres' ORDER BY 1" </dev/null)
    [ -n "$dbs" ] || { echo "::error::No databases found to save. The running site was not changed."; exit 1; }
    for db in $dbs; do
      if ! dc exec -T postgres pg_dump -U postgres -Fc -d "$db" </dev/null >"$dir/db-$db.dump" || [ ! -s "$dir/db-$db.dump" ]; then
        echo "::error::The database $db couldn't be saved. The running site was not changed."
        rm -rf "$dir"
        exit 1
      fi
    done
    echo "Saved: ${dbs//$'\n'/ }"
    ls -1d "$backups"/*/ | sort | head -n -5 | xargs -r rm -rf
  else
    echo "No running database here yet, so there is nothing to save."
  fi
fi

echo "Pulling new Docker Hub images..."
dc pull

# The database first (now the pgvector image: the same PostgreSQL 16 and the same data volume), then the
# two new databases. The scripts only create what is missing, so this is safe on every deploy.
echo "Starting the database..."
dc up -d --wait --wait-timeout 180 postgres
dc exec -T postgres sh -s < infra/scripts/add-knowledge-database.sh
dc exec -T postgres sh -s < infra/scripts/add-content-database.sh
echo "Updating application containers..."
if ! dc up -d --remove-orphans --wait --wait-timeout 300 </dev/null; then
  # Compose only says "unhealthy"; this says why (error lines only, with secrets hidden).
  bash infra/scripts/explain-unhealthy.sh </dev/null
  # Compose leaves gateway and web stopped when a service they wait for fails. Start them anyway, so the
  # rest of the site keeps working.
  dc up -d --no-deps gateway web </dev/null || true
  exit 1
fi

echo "Checking the public site..."
public_host=$(python3 -c 'from urllib.parse import urlsplit; import sys; print(urlsplit(sys.argv[1]).hostname)' "$public_url")
SMOKE_RESOLVE="$public_host:443:127.0.0.1" bash infra/scripts/smoke-check.sh "$public_url"
bash infra/scripts/smoke-check.sh "$public_url"

dc ps

running=$(dc ps --status running --services)
missing=""
for s in postgres identity-service catalog-service assessment-service learning-service subscription-service \
         knowledge-service content-service gateway web; do
  grep -qx "$s" <<<"$running" || missing="$missing $s"
done
if [ -n "$missing" ]; then
  echo "::error::Not running on the server:$missing. See docs/learning/SERVER_SETUP.md."
  exit 1
fi

# Record only after every check passes. Keep previous images for rollback.
sed -i '/^RELEASE_SHA=/d; /^LEENEX_IMAGES=/d' .env
printf '\nRELEASE_SHA=%s\nLEENEX_IMAGES=%s\n' "$RELEASE_SHA" "$LEENEX_IMAGES" >> .env
echo "Deployment completed."
