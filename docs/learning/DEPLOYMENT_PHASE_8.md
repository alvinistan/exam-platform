# Learning Phase 8 — upgrading a running server

Phase 8 lets admins write lesson topics with AI, from the category's approved knowledge package. It changes:

- knowledge-service: migration V19 (generation requests);
- content-service: no migration; it now asks knowledge-service about AI output going into a draft. Compose gives it
  `KNOWLEDGE_SERVICE_URL`.

There are no new secrets and no new containers. Phases 2–7 must already be deployed.

AI output only ever becomes a draft. Students see nothing new until publishing arrives (Phase 9).

## Steps (from the repository folder on the server)

1. Take a backup:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql
   ```
2. Get the new code (`git pull` once the pull request is merged).
3. Build and start. knowledge-service applies V19:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
4. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   ```

## Before the first generation

1. **A writing model.** Admin → AI settings: choose the model for writing (GENERATION), with its provider key in
   `.env` and its price, or mark it free. Set the monthly, daily and per-job budgets; a $0 budget blocks paid models.
   Until a key and a budget exist (decision D6), the studio says what is missing and nothing is sent.
2. **Knowledge and prompts.** The category needs its knowledge package active (Phase 3), its chapters and subtopics
   created from it, and a prompt turned on for the section (Phase 6: Import prompts brings the P01 Learn prompt).
3. **Topics.** Each subtopic needs its topics (Phase 4).

## Using it

Admin → Learning → *category* → **Content Studio**, choose a subtopic and a topic, then **Write with AI** in the side
panel:
- check the prompt, the records it will quote and the cost, then **Generate**;
- read the output, then insert it at the cursor, replace the selection, add it to the end of the draft, or start a
  draft with it. It stays a draft.

## Rolling back

Deploy the previous knowledge-service and content-service images. V19 only adds a table; the older services start
normally with it in place.
