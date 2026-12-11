# Learning and AI on the live server

Found on 7 December 2026: https://leenexlabs.duckdns.org answered `503 Service unavailable` for every `/api/lessons/…`
request, so Learn pages couldn't load.

**Why.** The server keeps its own `infra/compose/docker-compose.yml`, edited by hand to use the Docker Hub images
(`<Docker Hub user>/leenex-platform:<service>-latest`), its domain and HTTPS on ports 80/443. That file has no
`knowledge-service` or `content-service`, and its database runs plain `postgres:16-alpine`, without the pgvector
extension the AI needs. So every deploy started seven services, not nine.

## What the deploy now does (8 Dec 2026)

The server's own file is **not** changed. The deploy job adds a second file and Compose merges the two:

1. Copies `infra/compose/docker-compose.learning.yml` and the two database scripts in `infra/scripts/` to the server.
2. Backs up `.env` (`.env.backup-<time>`, the last five are kept). Then it adds any of these that are missing or empty,
   with new random values, printing only the names: `LEENEX_IMAGES`, `KNOWLEDGE_DB_PASSWORD`, `CONTENT_DB_PASSWORD`,
   `KNOWLEDGE_SERVICE_CLIENT_SECRET`, `CONTENT_SERVICE_CLIENT_SECRET`, `CONTENT_MEDIA_SIGNING_KEY`. Values already set
   are never changed.
3. Pulls the images and restarts the database on the pgvector image (`postgres-latest`). This is the same PostgreSQL 16
   on the same data volume, so all data stays.
4. Creates the `knowledge` and `content` databases and their logins if they're missing
   (`add-knowledge-database.sh`, `add-content-database.sh`), and sets the two logins' passwords to the values in `.env`.
5. Starts everything, then fails the run if any of the ten services isn't running.

The second file only adds things: the two services and their volumes (`knowledgematerials`, `contentmedia`), the
database image, and the settings that let the gateway, catalog-service and identity-service reach the new services.
The web container, the domain, HTTPS and the existing volumes are left as they are in the server's file.

The database is briefly restarted on the first deploy (about half a minute), so exams pause for that time.

## Before the first deploy with this change

Optional but sensible: take a database backup on the server.

```bash
cd ~/exam-platform
mkdir -p ~/backups
docker compose --env-file .env -f infra/compose/docker-compose.yml exec -T postgres pg_dumpall -U postgres \
  | gzip > ~/backups/before-learning.sql.gz
```

## Running Compose by hand on the server

Always name both files:

```bash
cd ~/exam-platform
C="docker compose --env-file .env -f infra/compose/docker-compose.yml -f infra/compose/docker-compose.learning.yml"
$C ps
$C logs --tail 200 content-service      # or knowledge-service
```

Running with the first file only would leave the two new services out.

## Check

```bash
curl -s -o /dev/null -w '%{http_code}\n' https://leenexlabs.duckdns.org/api/lessons/categories   # 200
```

Then in the browser: Admin → Learning → set up a category. **Learning** in the navbar shows it once a subject is
published.

## If something goes wrong

- A service doesn't become healthy: `$C logs --tail 200 content-service` (or `knowledge-service`).
- A database login fails: compare `KNOWLEDGE_DB_PASSWORD` / `CONTENT_DB_PASSWORD` in `.env` with the newest
  `.env.backup-*`. The next deploy sets the logins' passwords to `.env` again.
- Go back: `docker compose --env-file .env -f infra/compose/docker-compose.yml up -d --remove-orphans`. That stops the
  two new services. The new databases stay, but nothing uses them, and exams work as before. The database stays on
  the pgvector image, which runs the existing data exactly as before.
