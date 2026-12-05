# Learning Phase 2 — upgrading a running server

Phase 2 adds **content-service** (ADR-021) with its own database, `content`. It adds:

- a route `/api/lessons/**` and `/api/admin/lessons/**` in the gateway;
- Admin → Learning;
- the Learn link, which shows once something is published;
- one more check when a category is deleted.

Nothing else changes: exams, payments and AI work the same. The site keeps running if content-service is stopped,
except that deleting a category then waits until it is back (the same rule as the other services).

## Before you start

- About **300 MB** of free memory for one more Java container: `free -m`.
- A backup, as for every upgrade:
  `docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql`.

## Steps (from the repository folder on the server)

1. Get the new code (`git pull` once the pull request is merged).
2. Add the new database password to `.env`. Keep it out of shell history and the repository:
   ```bash
   echo "CONTENT_DB_PASSWORD=$(openssl rand -base64 24)" >> .env
   ```
3. Recreate the postgres container, so it sees the new variable. The data volume is kept:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d postgres
   ```
4. Create the `content` database. This is needed once, because the setup scripts only run on an empty volume, and is
   safe to repeat:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres sh -s < infra/scripts/add-content-database.sh
   ```
   It ends with `content database ready`.
5. Build and start everything. content-service creates its tables on first start (Flyway V1):
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
6. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   ```
   - "Learn catalogue (content-service)" should answer 200.
   - "Learning admin is protected" should answer 401.

## Using it

Go to Admin → Learning → *category* → **Set up**.

1. **Choose the levels.** Subject → Chapter → Subtopic is suggested; rename or change them as you like, then choose
   the chapter level.
2. **Build the tree.** New items are drafts.
3. **Publish items** from the top down. Students see an item only when it and everything above it are published.
4. **Free chapters.** The first chapter of each subject is free to signed-in students (the free-chapter number is in
   the settings). Any chapter can be marked "Always free" or "Always needs a plan". Paid chapters lock once lesson
   content exists (Phase 5).

## Rolling back

Stop content-service: `docker compose ... stop content-service`. Learn disappears and exams carry on.

The `content` database can stay; it is not read by anything else. To go back to the previous code completely, check
out the previous version and run `up -d --build`. content-service is then simply not started.
