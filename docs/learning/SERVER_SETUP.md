# Starting Learning and AI on the live server

Found on 7 December 2026: https://leenexlabs.duckdns.org answers `503 Service unavailable` for every `/api/lessons/…`
request, so the Learning menu is empty and Learn pages can't load.

**Why.** The deploy job runs `docker compose -f infra/compose/docker-compose.yml` with the file that is already on the
server. That file was edited by hand to use the Docker Hub images (`leenas09/leenex-platform:<service>-latest`) and
it has no `knowledge-service` or `content-service`, so the deploy pulled and started the other seven services only. The
gateway routes `/api/lessons/**` to `content-service`, which isn't there.

CI already builds and pushes both images (`knowledge-service-latest`, `content-service-latest`) and the pgvector
database image (`postgres-latest`). They only need to be added to the server's compose file. Since this change, the
deploy job fails with a clear message when any of the ten services isn't running.

Nothing here touches exams, students or payments; their containers and data stay as they are. Allow 15 minutes.

## 1. Back up (on the server)

```bash
cd ~/exam-platform
mkdir -p ~/backups
cp infra/compose/docker-compose.yml ~/backups/docker-compose-before-learning.yml
install -m 600 .env ~/backups/env-before-learning
docker compose --env-file .env -f infra/compose/docker-compose.yml exec -T postgres pg_dumpall -U postgres | gzip > ~/backups/before-learning.sql.gz
```

## 2. Secrets in `.env`

Adds only the ones that are missing; nothing is printed.

```bash
add() { grep -Eq "^$1=.+" .env || echo "$1=$2" >> .env; }
add KNOWLEDGE_DB_PASSWORD "$(openssl rand -hex 24)"
add CONTENT_DB_PASSWORD "$(openssl rand -hex 24)"
add CONTENT_SERVICE_CLIENT_SECRET "$(openssl rand -hex 24)"
add CONTENT_MEDIA_SIGNING_KEY "$(openssl rand -base64 32 | tr -d '\n')"
```

## 3. The server's compose file

Edit `infra/compose/docker-compose.yml` on the server. Keep the image names in the style the file already uses
(`leenas09/leenex-platform:…-latest`).

**a. The database image** must have pgvector (knowledge-service needs it). It is built on the same
`postgres:16-alpine`, so the existing data volume keeps working. In the `postgres` service:

```yaml
    image: leenas09/leenex-platform:postgres-latest
```

and add to the `postgres` service's `environment` (the setup scripts read them):

```yaml
      KNOWLEDGE_DB_PASSWORD: ${KNOWLEDGE_DB_PASSWORD:?set KNOWLEDGE_DB_PASSWORD in .env}
      CONTENT_DB_PASSWORD: ${CONTENT_DB_PASSWORD:?set CONTENT_DB_PASSWORD in .env}
```

**b. Add the two services** under `services:` (indentation: two spaces, like the others):

```yaml
  knowledge-service:
    image: leenas09/leenex-platform:knowledge-service-latest
    restart: unless-stopped
    depends_on:
      postgres: { condition: service_healthy }
    read_only: true
    tmpfs: [/tmp]
    security_opt: [no-new-privileges:true]
    environment:
      SPRING_PROFILES_ACTIVE: ${SPRING_PROFILES_ACTIVE:-local}
      IDENTITY_JWKS_URI: http://identity-service:8081/.well-known/jwks.json
      SERVER_PORT: "8086"
      DB_URL: jdbc:postgresql://postgres:5432/knowledge
      DB_USERNAME: knowledge_svc
      DB_PASSWORD: ${KNOWLEDGE_DB_PASSWORD}
      KNOWLEDGE_MATERIALS_DIR: /data/materials
      OPENAI_API_KEY: ${OPENAI_API_KEY:-}
      GEMINI_API_KEY: ${GEMINI_API_KEY:-}
      AI_COMPATIBLE_API_KEY: ${AI_COMPATIBLE_API_KEY:-}
      AI_COMPATIBLE_BASE_URL: ${AI_COMPATIBLE_BASE_URL:-}
      CATALOG_SERVICE_URL: http://catalog-service:8082
      CONTENT_SERVICE_URL: http://content-service:8087
      IDENTITY_TOKEN_URI: http://identity-service:8081/oauth2/token
      KNOWLEDGE_SERVICE_CLIENT_SECRET: ${KNOWLEDGE_SERVICE_CLIENT_SECRET:-}
    volumes:
      - knowledgematerials:/data/materials

  content-service:
    image: leenas09/leenex-platform:content-service-latest
    restart: unless-stopped
    depends_on:
      postgres: { condition: service_healthy }
    read_only: true
    tmpfs: [/tmp]
    security_opt: [no-new-privileges:true]
    environment:
      SPRING_PROFILES_ACTIVE: ${SPRING_PROFILES_ACTIVE:-local}
      IDENTITY_JWKS_URI: http://identity-service:8081/.well-known/jwks.json
      SERVER_PORT: "8087"
      DB_URL: jdbc:postgresql://postgres:5432/content
      DB_USERNAME: content_svc
      DB_PASSWORD: ${CONTENT_DB_PASSWORD}
      CATALOG_SERVICE_URL: http://catalog-service:8082
      SUBSCRIPTION_SERVICE_URL: http://subscription-service:8085
      IDENTITY_TOKEN_URI: http://identity-service:8081/oauth2/token
      CONTENT_SERVICE_CLIENT_SECRET: ${CONTENT_SERVICE_CLIENT_SECRET:-}
      KNOWLEDGE_SERVICE_URL: http://knowledge-service:8086
      CONTENT_MEDIA_DIR: /data/media
      CONTENT_MEDIA_SIGNING_KEY: ${CONTENT_MEDIA_SIGNING_KEY:-}
    volumes:
      - contentmedia:/data/media
```

If the file's other services use a different `SPRING_PROFILES_ACTIVE` or extra settings (for example a `prod`
profile), copy those into these two as well.

**c. Tell the others where the new services are.** Add to the `environment` of:

- `gateway`: `KNOWLEDGE_SERVICE_URL: http://knowledge-service:8086` and `CONTENT_SERVICE_URL: http://content-service:8087`
- `catalog-service`: the same two lines
- `identity-service`: `CONTENT_SERVICE_CLIENT_SECRET: ${CONTENT_SERVICE_CLIENT_SECRET:-}` and
  `KNOWLEDGE_SERVICE_CLIENT_SECRET: ${KNOWLEDGE_SERVICE_CLIENT_SECRET:-}`

(Skip any line that is already there.)

**d. The volumes** at the bottom of the file, under `volumes:`:

```yaml
  knowledgematerials:
  contentmedia:
```

Check the file before going on; it prints nothing when it is valid:

```bash
docker compose --env-file .env -f infra/compose/docker-compose.yml config --quiet
```

## 4. Databases and start

The two setup scripts are in the repository (`infra/scripts/add-knowledge-database.sh`,
`infra/scripts/add-content-database.sh`). If the server's copy of the repository is older, copy them there first.

```bash
C="docker compose --env-file .env -f infra/compose/docker-compose.yml"
$C pull
$C up -d --wait postgres
$C exec -T postgres sh -s < infra/scripts/add-knowledge-database.sh   # ends with: knowledge database ready
$C exec -T postgres sh -s < infra/scripts/add-content-database.sh     # ends with: content database ready
$C up -d --wait --wait-timeout 600
$C ps
```

Migrations run when the services start (knowledge V1–V19, content V1–V7).

## 5. Check

```bash
curl -s -o /dev/null -w '%{http_code}\n' https://leenexlabs.duckdns.org/api/lessons/categories   # 200
```

Then in the browser: Admin → Learning → set up a category; the navbar's **Learning** menu lists its sections once a
subject is published.

## If something goes wrong

- A service doesn't become healthy: `$C logs --tail 200 content-service` (or `knowledge-service`).
- Go back: `cp ~/backups/docker-compose-before-learning.yml infra/compose/docker-compose.yml`, then `$C up -d`. The
  new databases stay but nothing uses them; exams work as before.
