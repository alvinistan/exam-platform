# Deploying the whole AI extension in one go

Use this when the server runs the code from before the AI extension (main up to PR #32), and you merge PRs #45 → #60
and deploy them together. It replaces following `DEPLOYMENT_PHASE_2.md` … `DEPLOYMENT_PHASE_13.md` one by one; those
stay for reference and for servers that took the phases one at a time.

The script `infra/scripts/upgrade-ai.sh` does every step below. It is safe to run again, it never prints a secret,
and it stops at the first problem.

## What changes

| | |
|---|---|
| New container | `knowledge-service` (about 300–400 MB of memory). Nothing else depends on it: if it stops, exams carry on |
| Database | The same PostgreSQL 16 data volume, on an image with pgvector added. One new database, `knowledge`. New tables in identity, catalog and assessment, added by migrations that run by themselves |
| New volume | `knowledgematerials`, for uploaded textbooks, papers and pictures. **Back it up** with the database |
| New secrets in `.env` | `KNOWLEDGE_DB_PASSWORD`, `KNOWLEDGE_SERVICE_CLIENT_SECRET` (the script makes both) |
| Optional settings | AI provider keys (`OPENAI_API_KEY`, `GEMINI_API_KEY`, `AI_COMPATIBLE_*`), guest exam limits (`GUEST_*`) |
| Downtime | About a minute while the database restarts on the new image, then each service restarts once |
| Cost | No AWS change. AI providers are never called until you add a key; paid models also need a budget (it starts at $0) |

## Before you start

1. All PRs merged in order, #45 → #60.
2. On the server: `free -m`. "available" should be at least 700 MB. If it isn't, **stop**: a larger instance is a
   paid AWS change and needs the client's approval.
3. At least 5 GB free disk (`df -h`): the images are bigger (Tesseract for scanned pages), and the backup goes there.

## Upgrade

On the server, in the repository folder:

```bash
git pull
infra/scripts/upgrade-ai.sh https://leenexlabs.duckdns.org
```

If you start the site with your own compose files, pass the same command:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml -f <your-override>.yml --env-file .env" \
  infra/scripts/upgrade-ai.sh https://leenexlabs.duckdns.org
```

What it does, in order:

1. Checks memory, disk and `.env`.
2. Copies `.env` to `~/backups/env-before-ai-<date>` (only you can read it), then adds the two new secrets if they
   are missing.
3. **Backs up** every database (`~/backups/before-ai-<date>.sql.gz`) and the uploaded question pictures (and AI
   materials, if any). Copy these off the server too.
4. Builds every image.
5. Restarts PostgreSQL on the pgvector image and waits until it is healthy.
6. Creates the `knowledge` database and pgvector (`infra/scripts/add-knowledge-database.sh`; only what is missing).
7. Starts every service and waits until all are healthy. Migrations run as they start.
8. Runs `infra/scripts/smoke-check.sh` against the site.

The last lines should say `Result: 13 passed, 0 failed`.

## After the upgrade

1. Sign in as admin, start a practice exam: exams work as before.
2. **Admin → Categories:** create the categories (for example Cambridge, Edexcel, Local Examinations, School
   Examinations).
3. **Admin → Users:** **Make reviewer** for the people who check AI questions.
4. **Admin → Material library:** upload a small textbook. Within a minute its chapters appear; approve them and the
   material. **Material search** then finds words from it.
5. To open an exam to visitors: put some questions in the **Free Public bank**, then exam setup → step 5 →
   **Open to guests**.
6. When the client gives AI keys and a monthly budget: put the keys in `.env` (never in chat, the database or git),
   run `docker compose … up -d knowledge-service`, then in **Admin → AI settings** add the models, choose them for
   each task, and set the budgets. **Admin → AI overview** shows what is spent.

## Check it any time

```bash
infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org   # read-only; no sign-in needed
docker compose -f infra/compose/docker-compose.yml --env-file .env ps   # every service "healthy"
```

## Backups from now on

Back up three things together: the databases, `catalogmedia` and `knowledgematerials`:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
$COMPOSE exec -T postgres pg_dumpall -U postgres | gzip > ~/backups/db-$(date +%F).sql.gz
for vol in $(docker volume ls -q | grep -E '(catalogmedia|knowledgematerials)$'); do
  docker run --rm -v "$vol":/data:ro -v ~/backups:/backup alpine tar czf "/backup/$vol-$(date +%F).tar.gz" -C /data .
done
```

Embeddings and the AI cache can be made again from the materials (at the cost of the AI calls), so they need no
separate backup.

## If something goes wrong

| Problem | Fix |
|---|---|
| The script stops at "memory" | Free memory or resize the instance (paid; needs approval). `IGNORE_MEMORY=1` skips the check, at your own risk |
| The database won't become healthy; its log says `Permission denied` or `wrong ownership` | The new image runs as the postgres user (uid 70). Once: `$COMPOSE run --rm --user root --entrypoint chown postgres -R postgres:postgres /var/lib/postgresql/data`, then run the script again |
| knowledge-service keeps restarting: "The pgvector extension is missing" | Step 6 didn't run. Run the script again |
| knowledge-service: `password authentication failed` | `.env` changed after the database was made. As postgres: `ALTER ROLE knowledge_svc PASSWORD '…'` with the value from `.env` |
| The writing page says "Sending isn't set up on this server" | identity-service started before the secret was in `.env`: `$COMPOSE up -d identity-service knowledge-service` |
| A smoke check fails | Its line names the address. `$COMPOSE logs --tail 200 <service>` shows why |
| Anything in the exam site breaks | `$COMPOSE stop knowledge-service`. Exams don't use it |

## Rollback

1. `git checkout <the commit you ran before>`.
2. `$COMPOSE up -d --build` (with that commit's compose file; it doesn't know knowledge-service).
3. The old code ignores the new tables and columns. If the old services won't start, restore the backup:
   `gunzip -c ~/backups/before-ai-<date>.sql.gz | $COMPOSE exec -T postgres psql -U postgres`
   into a fresh data volume (ask before deleting the current one).
4. Put back the old `.env` from `~/backups/env-before-ai-<date>` if you want.
