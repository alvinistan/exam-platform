# Deploying AI extension Phase 2 to the existing server

- **What changes:**
  - the database container gets pgvector (same Alpine PostgreSQL 16, same data volume);
  - one new database, `knowledge`;
  - one new container, `knowledge-service`;
  - the gateway gets one new route.
- **Downtime:** about 30–60 seconds while the database container restarts.
- **No existing table changes.**

Use the same compose command you use today. It's shown here as `$COMPOSE`. For example:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
```

## Steps

1. **Back up first** (keep the file somewhere off the server too):
   ```bash
   $COMPOSE exec -T postgres pg_dumpall -U postgres | gzip > ~/backup-before-ai-phase2-$(date +%F).sql.gz
   ```
2. **Check free memory.** knowledge-service needs about 300–400 MB:
   ```bash
   free -m
   ```
   If "available" is under about 600 MB, stop and resize the instance first. That is a paid AWS change, so it
   needs the client's approval.
3. **Get the code:**
   ```bash
   git pull
   ```
4. **Add the new password to `.env`:**
   ```bash
   echo "KNOWLEDGE_DB_PASSWORD=$(openssl rand -hex 24)" >> .env
   ```
5. **Build the new images:**
   ```bash
   $COMPOSE build postgres knowledge-service gateway
   ```
6. **Restart the database on the new image.** It keeps the `pgdata` volume:
   ```bash
   $COMPOSE up -d postgres
   ```
   Then wait until `$COMPOSE ps postgres` shows `healthy`.
7. **Create the knowledge database and pgvector.** Safe to run twice:
   ```bash
   $COMPOSE exec -T postgres sh -s < infra/scripts/add-knowledge-database.sh
   ```
   Expected output: `knowledge database ready (pgvector 0.8.1)`.
8. **Start everything else:**
   ```bash
   $COMPOSE up -d
   ```

## Check it worked

```bash
$COMPOSE ps                                   # knowledge-service "healthy", everything else as before
curl -s -o /dev/null -w '%{http_code}\n' https://leenexlabs.duckdns.org/api/admin/ai/jobs   # 401 (needs sign-in)
curl -s -o /dev/null -w '%{http_code}\n' https://leenexlabs.duckdns.org/api/exams           # 200 (exams unchanged)
```

Then sign in as admin and start a practice exam, to check that nothing else changed.

## If something goes wrong

| Problem | Fix |
|---|---|
| knowledge-service keeps restarting, and its log says "The pgvector extension is missing" | Step 7 wasn't run; run it, then `$COMPOSE restart knowledge-service` |
| knowledge-service log says `password authentication failed` | `.env` was changed after step 7. Set the role's password again, as postgres: `ALTER ROLE knowledge_svc PASSWORD '…'` with the value from `.env` |
| Step 7 says "KNOWLEDGE_DB_PASSWORD is not set" | The postgres container started before step 4. Run `$COMPOSE up -d postgres` again |
| The database log says `could not open file ... Permission denied` or `data directory has wrong ownership` | The new image runs as the postgres user (uid 70), not root. Fix the folder owner once: `$COMPOSE run --rm --user root --entrypoint chown postgres -R postgres:postgres /var/lib/postgresql/data`, then `$COMPOSE up -d postgres` |
| The database won't start on the new image | Put back the old image: in `docker-compose.yml` set the postgres image to `postgres:16-alpine`, remove its `build:` lines, then `$COMPOSE up -d postgres` (the data volume is unchanged) |
| Anything else in the exam site breaks | `$COMPOSE stop knowledge-service`. Nothing else depends on it |

**Full rollback:**

1. `$COMPOSE stop knowledge-service`.
2. Check out the previous commit.
3. `$COMPOSE up -d`.
4. Optionally, as postgres: `DROP DATABASE knowledge; DROP ROLE knowledge_svc;`.
