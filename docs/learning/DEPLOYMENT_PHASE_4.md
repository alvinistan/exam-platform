# Learning Phase 4 — upgrading a running server

Phase 4 adds learning sections and section topics to content-service (migration V2). There are no new containers,
databases or passwords. Phases 2 and 3 must already be deployed.

## Steps (from the repository folder on the server)

1. Take a backup:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql
   ```
2. Get the new code (`git pull` once the pull request is merged).
3. Build and start. content-service applies V2 on start. Every category already set up for Learning receives its own
   copy of the nine default sections:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
4. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   ```
   Then open Admin → Learning → *category*: the **Sections** card lists Learn … Mistake Revision.

## Using it

1. **Sections** (Admin → Learning → *category*). Rename, reorder, turn off or add sections; choose an icon and the
   blocks each section's pages may use. A section's key can't change, because it names the section's prompts. A
   section with topics can't be deleted; turn it off instead.
2. **Overrides.** In the tree, **Sections** on a subject, chapter or subtopic changes the sections for it and everything
   inside it. Leave a row on "Same as above" to follow the category.
3. **Topics.** **Topics** on a subtopic lists its sections. Add topics such as Core Explanation, Key Concepts and
   Worked Example, then use **Copy topics to…** → "Every other subtopic in …" to give the rest of the chapter the same
   topics.

Students don't see sections yet; the subtopic page arrives in Phase 5.

## Rolling back

Deploy the previous image tags. V2 only adds tables and one unique constraint, so the Phase 3 content-service starts
normally with them in place.
