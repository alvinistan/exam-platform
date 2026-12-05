# Deploying AI extension Phase 7 (AI question writing)

Do Phase 6 first (`DEPLOYMENT_PHASE_6.md`).

Phase 7 adds a database migration (V7; it runs by itself when knowledge-service starts). No new containers, volumes
or settings. Only knowledge-service and the web app restart:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build knowledge-service web
$COMPOSE up -d knowledge-service web
```

## To actually write questions

Writing needs an AI key. Without one, everything else works and the cost check says why it can't start.

1. Put the provider key in `.env` on the server (never in chat, the database or git), for example
   `GEMINI_API_KEY=…` or `OPENAI_API_KEY=…`, then `$COMPOSE up -d knowledge-service`.
2. **AI settings:** add the model with its prices, and choose it for **Writing questions**.
3. For a paid model, set the monthly, daily and per-job budgets (all start at $0, which blocks paid calls).

## Check it worked

1. **Admin → AI question writing → Write questions.** Choose an approved topic with sources, 5 questions.
2. **Check the cost** shows the pages and the estimate. With no key or a $0 budget it shows the reason; that is
   correct behaviour.
3. With a key and budget: **Start writing**, wait, and check that each question cites pages. **AI settings → Usage**
   shows the calls and their cost.

## Rollback

`$COMPOSE stop knowledge-service` (exams don't use it), or deploy the Phase 6 code, which ignores the new tables.
