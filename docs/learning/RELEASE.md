# Learning area — release checklist

The Learning area arrives as twelve stacked pull requests, #70 (Phase 1) to #81 (Phase 12), each based on the one
before. This page is the one upgrade for a server that has none of them yet. The per-phase pages
(`DEPLOYMENT_PHASE_2.md` … `DEPLOYMENT_PHASE_10.md`) explain each step in more detail.

Merging and deploying are the owner's decisions; nothing here has been run on the server.

## 1. Before merging

- [ ] CI is green on `learning-phase-12-readiness` (run by hand: Actions → CI → Run workflow → that branch).
- [ ] Merge in order, each into `main` after the one before: #70, #71, … #81. Or retarget #81 to `main` and merge it
      alone: it contains every phase, and GitHub then shows the lower pull requests as merged.
- [ ] Leave the Dependabot pull requests for after the release; none is needed by Learning.

## 2. Secrets (`.env` on the server)

Keep them out of shell history and the repository.

| Variable | Needed | What happens without it |
|---|---|---|
| `CONTENT_DB_PASSWORD` | yes | content-service can't start; Learn is missing, exams carry on |
| `CONTENT_SERVICE_CLIENT_SECRET` | yes | paid chapters stay locked for everyone; exam links don't follow renamed or deleted exams |
| `CONTENT_MEDIA_SIGNING_KEY` | recommended | a key is made at each start; picture links on screen break after a restart |
| `OPENAI_API_KEY`, `GEMINI_API_KEY` or `AI_COMPATIBLE_API_KEY` + `AI_COMPATIBLE_BASE_URL` | only for AI writing | the studio says what is missing and sends nothing (D6) |

```bash
echo "CONTENT_DB_PASSWORD=$(openssl rand -base64 24)" >> .env
echo "CONTENT_SERVICE_CLIENT_SECRET=$(openssl rand -hex 24)" >> .env
echo "CONTENT_MEDIA_SIGNING_KEY=$(openssl rand -base64 32)" >> .env
```

## 3. Upgrade (from the repository folder on the server)

1. Back up:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup-before-learning.sql
   ```
2. `git pull` on `main`.
3. Add the secrets above, then recreate postgres so it sees the new password (the data volume is kept):
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d postgres
   ```
4. Create the `content` database (once; safe to repeat). It ends with `content database ready`:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres sh -s < infra/scripts/add-content-database.sh
   ```
5. Build and start everything. Migrations run on start: content-service V1–V6, knowledge-service V17–V19,
   subscription-service V8; identity-service picks up the `content-service` client's scopes:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```

## 4. Smoke checks

- [ ] `infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org` passes ("Learn catalogue" 200, "Learning admin
      is protected" 401).
- [ ] No errors in `docker compose … logs content-service knowledge-service`; no "Reading the catalogue feed failed".
- [ ] Existing plans show Learning scope NONE (D8) under Admin → Plans; existing exams, attempts and payments work.
- [ ] Admin → Learning → Cambridge → Set up; import the knowledge package and its prompts (P02 arrive turned off, D7).
- [ ] Follow `PILOT_C01.md` for chapter 1 once a writing model and budget are set; or write one lesson by hand,
      send it for review, approve, publish.
- [ ] As a student: Learn → the free chapter opens; a paid chapter shows titles locked with **See plans**; Mark as
      done and Save work; Learn → Saved lessons lists it.

## 5. Rolling back

1. Stop content-service: `docker compose … stop content-service`. Learn disappears; exams carry on.
2. To go back completely: check out the previous `main` and `up -d --build`. The new tables and migrations only add;
   older services ignore them. If needed, restore `backup-before-learning.sql`.

## 6. After launch

- Screen-reader and keyboard walk-through of the Learn pages by a person (the automated axe checks run in CI).
- The open items in `SECURITY_REVIEW.md`.
