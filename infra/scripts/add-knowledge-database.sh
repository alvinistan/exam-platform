#!/bin/sh
# Adds the "knowledge" database (AI extension, ADR-018) to a server whose database volume already exists.
# The setup in infra/compose/postgres-init only runs on an EMPTY volume, so existing servers need this once.
# Safe to run more than once: it only creates what is missing.
#
# Run it INSIDE the postgres container, after the new compose file and image are in place (see
# docs/ai/DEPLOYMENT_PHASE_2.md):
#   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres sh -s < infra/scripts/add-knowledge-database.sh
set -eu
: "${KNOWLEDGE_DB_PASSWORD:?KNOWLEDGE_DB_PASSWORD is not set in the postgres container; add it to .env and recreate the container}"
PGUSER="${POSTGRES_USER:-postgres}"

psql -v ON_ERROR_STOP=1 --username "$PGUSER" --dbname postgres -v pw="$KNOWLEDGE_DB_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE knowledge_svc LOGIN PASSWORD %L', :'pw')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'knowledge_svc') \gexec
SELECT 'CREATE DATABASE knowledge OWNER knowledge_svc'
 WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'knowledge') \gexec
REVOKE ALL ON DATABASE knowledge FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE knowledge TO knowledge_svc;
SQL

# pgvector isn't a trusted extension, so the superuser installs it; the service login can then use it.
psql -v ON_ERROR_STOP=1 --username "$PGUSER" --dbname knowledge <<'SQL'
ALTER SCHEMA public OWNER TO knowledge_svc;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE EXTENSION IF NOT EXISTS vector;
SQL

echo "knowledge database ready (pgvector $(psql -tA --username "$PGUSER" --dbname knowledge -c "SELECT extversion FROM pg_extension WHERE extname = 'vector'"))"
