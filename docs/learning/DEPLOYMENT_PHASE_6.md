# Learning Phase 6 — upgrading a running server

Phase 6 adds the prompt store: each learning section's prompts, with scopes, versions, briefs and previews. It changes
knowledge-service only (migration V18). There are no new secrets and no new containers. Phases 2–5 must already be
deployed.

Nothing is generated yet: prompts are stored and checked here and used by lesson generation in Phase 8.

## Steps (from the repository folder on the server)

1. Take a backup:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql
   ```
2. Get the new code (`git pull` once the pull request is merged).
3. Build and start. knowledge-service applies V18:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
4. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   ```

## Using it

1. **Create the tree first.** On the package card, **Create chapters and subtopics** (Phase 3) if you haven't. The
   P02 prompts belong to subtopics and are skipped for subtopics that aren't in the tree.
2. **Import the prompts.** Admin → Learning → *category* → package card → **Import prompts**. For Cambridge Biology
   9700 1.1:
   - 28 prompts: the P01 Learn prompt (on) and 27 P02 Memory Booster prompts (off);
   - 67 briefs.
   Running it again reports them unchanged.
3. **Look at them.** **Prompts** on the category page or on a section. "Which prompt applies" shows what a subtopic
   would get.
4. **P02.** The Memory Booster prompts stay off until the P02 master framework v3.0 is supplied: save a new version
   with it as the system instruction, then turn each on (decision D7).

## Rolling back

Deploy the previous knowledge-service image. V18 only adds tables, so the older service starts normally with them in
place; the prompts stay in the database for when Phase 6 is redeployed.
