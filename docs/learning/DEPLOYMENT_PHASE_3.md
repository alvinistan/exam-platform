# Learning Phase 3 — upgrading a running server

Phase 3 adds knowledge packages to knowledge-service (migration V17) and a tree import to content-service. There are
no new containers, databases or passwords. Phase 2 must already be deployed (content-service running).

## Steps (from the repository folder on the server)

1. Take a backup, as for every upgrade:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql
   ```
2. Get the new code (`git pull` once the pull request is merged).
3. Build and start. knowledge-service applies V17 on start; compose now gives it `CONTENT_SERVICE_URL`:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
4. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   ```

## Using it

Go to Admin → Learning → *category*, for example the Cambridge category.

1. **Upload a package.** Choose the zip (at most 50 MB) and give it a code (for example `cambridge-biology-9700`, the
   same for every version) and a name. The checks take a few seconds. If one fails, the dialog lists the problems and
   nothing is saved.
2. **Check the versions list.** The new version is marked Active. To go back, choose **Make active** on an older one.
3. **Create the chapters and subtopics.** Add the subject first (for example "Biology") if the tree has a subject
   level, choose it, then **Create chapters and subtopics**. They arrive as drafts with their canonical ids. Running it
   again after a new package version only updates titles.
4. **Browse** the chapters and records to see each record's source line and links.

## Rolling back

Deploy the previous image tags. V17 only adds tables, so the older knowledge-service starts normally with them in
place. Lesson items created from a package stay in the tree as ordinary items.
