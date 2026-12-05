# Deploying AI extension Phase 8 (independent answer checks)

Do Phase 7 first (`DEPLOYMENT_PHASE_7.md`).

Phase 8 adds a database migration (V8; it runs by itself when knowledge-service starts). No new containers, volumes
or settings. Only knowledge-service and the web app restart:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build knowledge-service web
$COMPOSE up -d knowledge-service web
```

## To actually check questions

Checking needs a second AI model from a **different provider** from the writing model (for example, Gemini writes
and OpenAI checks). Without it, everything else works and the cost check says why checking can't start.

1. Put the second provider's key in `.env` on the server (never in chat, the database or git), then
   `$COMPOSE up -d knowledge-service`.
2. **AI settings:** add the model with its prices, and choose it for **Checking questions**.
3. For a paid model, the monthly, daily and per-job budgets must allow it (all start at $0).

## Check it worked

1. Open a finished request in **Admin → AI question writing**.
2. **Check answers** shows the checking model, the number of questions and the cost. With no model or a $0 budget it
   shows the reason; that is correct behaviour.
3. With a key and budget: **Start checking**, wait, and each draft shows its result. **AI settings → Usage** shows the
   calls under the checking task.

## Rollback

`$COMPOSE stop knowledge-service` (exams don't use it), or deploy the Phase 7 code, which ignores the new table and
columns.
