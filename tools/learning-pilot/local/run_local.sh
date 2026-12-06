#!/usr/bin/env bash
# LOCAL dry run of the Learning pilot (Phase 11): knowledge-service and content-service from their built jars, a
# throwaway PostgreSQL database pair, and stand-ins for identity, catalogue, billing and the AI model (stubs.py).
# Then pilot.py prepare → review_local.py (plays reviewer and admin) → pilot.py verify → pilot.py report.
#
#   tools/learning-pilot/local/run_local.sh <Cambridge handover zip> [report.md]
#
# Needs: the two jars (mvn -pl services/knowledge-service,services/content-service -am package -DskipTests),
# PostgreSQL 16 with pgvector reachable as a superuser (PGHOST/PGPORT/PGUSER), Python 3 with cryptography and PyJWT.
# The databases pilot_knowledge and pilot_content are dropped and made again on every run.
set -euo pipefail

ZIP=${1:?the Cambridge Biology 9700 handover zip}
REPORT=${2:-}
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../../.." && pwd)
WORK=$(mktemp -d)
STUBS=18999; KNOWLEDGE=18086; CONTENT=18087
CATEGORY=${PILOT_CATEGORY:-9f0c1b2a-0000-4000-8000-000000000097}
PW=pilot-pw
pids=()
cleanup() { for p in "${pids[@]}"; do kill "$p" 2>/dev/null || true; done; }
trap cleanup EXIT

echo "== databases"
psql -qX -v ON_ERROR_STOP=1 <<SQL
DROP DATABASE IF EXISTS pilot_knowledge; DROP DATABASE IF EXISTS pilot_content;
DO \$\$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'pilot_svc') THEN CREATE ROLE pilot_svc LOGIN PASSWORD '$PW'; END IF;
END \$\$;
CREATE DATABASE pilot_knowledge OWNER pilot_svc; CREATE DATABASE pilot_content OWNER pilot_svc;
SQL
psql -qX -d pilot_knowledge -c "CREATE EXTENSION IF NOT EXISTS vector"
JDBC_HOST=${PGHOST:-localhost}; [[ "$JDBC_HOST" == /* ]] && JDBC_HOST=localhost
JDBC="jdbc:postgresql://$JDBC_HOST:${PGPORT:-5432}"

echo "== stand-ins"
python3 "$HERE/stubs.py" serve $STUBS "$CATEGORY" "$WORK/key.pem" & pids+=($!)
sleep 1
STUB=http://127.0.0.1:$STUBS
common=(--platform.security.jwks-uri=$STUB/.well-known/jwks.json --spring.datasource.username=pilot_svc
        --spring.datasource.password=$PW --management.endpoint.health.show-details=never)

echo "== knowledge-service"
java -jar "$ROOT/backend/services/knowledge-service/target/knowledge-service.jar" "${common[@]}" \
  --server.port=$KNOWLEDGE --spring.datasource.url=$JDBC/pilot_knowledge \
  --knowledge.materials.dir="$WORK/materials" --knowledge.content.url=http://127.0.0.1:$CONTENT \
  --knowledge.catalog.url=$STUB --knowledge.catalog.token-uri=$STUB/oauth2/token \
  --knowledge.ai.compatible.api-key=pilot --knowledge.ai.compatible.base-url=$STUB/v1 \
  --knowledge.ai.compatible.name="Pilot stand-in" --knowledge.ai.allow-http-hosts=127.0.0.1 \
  --knowledge.jobs.poll-interval=1s >"$WORK/knowledge.log" 2>&1 & pids+=($!)

echo "== content-service"
java -jar "$ROOT/backend/services/content-service/target/content-service.jar" "${common[@]}" \
  --server.port=$CONTENT --spring.datasource.url=$JDBC/pilot_content \
  --content.catalog-url=$STUB --content.subscription-url=$STUB --content.knowledge-url=http://127.0.0.1:$KNOWLEDGE \
  --content.service-client.token-uri=$STUB/oauth2/token --content.service-client.client-secret=pilot \
  --content.media.dir="$WORK/media" >"$WORK/content.log" 2>&1 & pids+=($!)

for port in $KNOWLEDGE $CONTENT; do
  for _ in $(seq 1 120); do curl -fs "http://127.0.0.1:$port/actuator/health" >/dev/null && break; sleep 1; done
  curl -fs "http://127.0.0.1:$port/actuator/health" >/dev/null || { echo "service on $port didn't start; logs in $WORK"; exit 1; }
done

export PILOT_ADMIN_TOKEN=$(python3 "$HERE/stubs.py" token "$WORK/key.pem" ADMIN)
export PILOT_REVIEWER_TOKEN=$(python3 "$HERE/stubs.py" token "$WORK/key.pem" REVIEWER)
export PILOT_STUDENT_TOKEN=$(python3 "$HERE/stubs.py" token "$WORK/key.pem" STUDENT)
auth=(-H "Authorization: Bearer $PILOT_ADMIN_TOKEN" -H "Content-Type: application/json")

echo "== writing model: the local stand-in (free)"
model=$(curl -fs "${auth[@]}" -X POST http://127.0.0.1:$KNOWLEDGE/api/admin/ai/models \
  -d '{"provider":"COMPATIBLE","model":"pilot-stub","displayName":"Pilot stand-in","forText":true,"free":true}' |
  python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')
curl -fs "${auth[@]}" -H 'If-Match: 0' -X PUT http://127.0.0.1:$KNOWLEDGE/api/admin/ai/settings/tasks/GENERATION \
  -d "{\"modelId\":\"$model\"}" >/dev/null

args=(--content http://127.0.0.1:$CONTENT --knowledge http://127.0.0.1:$KNOWLEDGE --category "$CATEGORY")
[[ -n "$REPORT" ]] && args+=(--out "$REPORT")
status=0
python3 "$ROOT/tools/learning-pilot/pilot.py" prepare "${args[@]}" --package "$ZIP" --save-prompts "$WORK/prompts" || status=$?
echo "== second run (must change nothing)"
python3 "$ROOT/tools/learning-pilot/pilot.py" prepare "${args[@]}" || status=$?
echo "== the reviewer and the publishing admin (local stand-ins for people)"
python3 "$HERE/review_local.py" http://127.0.0.1:$CONTENT "$CATEGORY"
python3 "$ROOT/tools/learning-pilot/pilot.py" verify "${args[@]}" || status=$?
python3 "$ROOT/tools/learning-pilot/pilot.py" report "${args[@]}" || status=$?
grep -E " ERROR |Exception" "$WORK/knowledge.log" "$WORK/content.log" | head -20 || true
echo "logs: $WORK"
exit $status
