# Deploying AI extension Phase 5 (AI settings and search)

Do Phase 4 first (`DEPLOYMENT_PHASE_4.md`).

Phase 5 adds a database migration (it runs by itself when knowledge-service starts). No new containers or volumes,
and no downtime for exams: only knowledge-service and the web app restart.

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build knowledge-service web
$COMPOSE up -d knowledge-service web
```

Materials approved before Phase 5 are not indexed by themselves. Open each approved material and click
**Index again** on its **Search index** card (no AI is used).

## Without AI keys

Everything works except meaning search. Approved materials are indexed and keyword search works. The AI settings
page shows the providers as **Not configured**.

## With AI keys

1. Add the keys to `.env` (see `.env.example`: `OPENAI_API_KEY`, `GEMINI_API_KEY`, `AI_COMPATIBLE_*`). Never commit
   `.env`.
2. `$COMPOSE up -d knowledge-service`
3. In **Admin → AI settings**: add an embedding model, choose it for **Embeddings**, and set a budget (only needed
   for paid models).
4. Materials approved before the model was chosen need embeddings: open each one and click **Make embeddings**.

The server needs outbound HTTPS to the providers (`api.openai.com`, `generativelanguage.googleapis.com`, or your
compatible service). The default EC2 security group allows this.

## Check it worked

1. Approve a small material. Within a minute its **Search index** card shows the number of pieces.
2. **Admin → Material search**: search for a word in it. The piece is found, with its chapter and pages.
3. With an embedding model: the card shows embeddings, and the search says **Keywords and meaning**.

## Backups and rollback

The new tables are in the `knowledge` database, which is already in the backup. Embeddings can be made again from
the pieces, at the cost of the embedding calls.

Rollback: `$COMPOSE stop knowledge-service` (exams don't use it), or deploy the Phase 4 code, which ignores the new
tables.

## Phase 5b (knowledge map)

Same steps as above: `git pull`, build and restart knowledge-service and web. The migration adds the graph tables.

Materials approved before Phase 5b are not on the map yet. For each one, click **Index again** on its **Search index**
card; its chapters and topics appear on the knowledge map within a minute or so. No AI is used for this.
