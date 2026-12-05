#!/bin/sh
# Adds the "content" database (Learning area, ADR-021) to a server whose database volume already exists.
# The setup in infra/compose/postgres-init only runs on an EMPTY volume, so existing servers need this once.
# Safe to run more than once: it only creates what is missing.
#
# Run it INSIDE the postgres container, after CONTENT_DB_PASSWORD is in .env and the postgres container was recreated
# (see docs/learning/DEPLOYMENT_PHASE_2.md):
#   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres sh -s < infra/scripts/add-content-database.sh
set -eu
: "${CONTENT_DB_PASSWORD:?CONTENT_DB_PASSWORD is not set in the postgres container; add it to .env and recreate the container}"
PGUSER="${POSTGRES_USER:-postgres}"

psql -v ON_ERROR_STOP=1 --username "$PGUSER" --dbname postgres -v pw="$CONTENT_DB_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE content_svc LOGIN PASSWORD %L', :'pw')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'content_svc') \gexec
SELECT 'CREATE DATABASE content OWNER content_svc'
 WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'content') \gexec
REVOKE ALL ON DATABASE content FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE content TO content_svc;
SQL

psql -v ON_ERROR_STOP=1 --username "$PGUSER" --dbname content <<'SQL'
ALTER SCHEMA public OWNER TO content_svc;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SQL

echo "content database ready"
