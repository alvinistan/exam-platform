# Deploying AI extension Phase 13 (monitoring and costs)

Do Phase 12 first (`DEPLOYMENT_PHASE_12.md`).

One migration, which runs by itself: knowledge V13 (the embedding cache and the `CACHED` usage status). No new
containers, volumes, secrets or settings. Only knowledge-service and the web app change.

## Rebuild and restart

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build knowledge-service web
$COMPOSE up -d knowledge-service web
```

## Check it worked

1. `$COMPOSE ps`: all services healthy.
2. **Admin → AI overview** opens and shows this month's spending against the budget (with a $0 budget it says paid models are blocked).
3. Re-process a material that was already indexed. On **AI settings → Usage**, its search calls show
   "From cache (free)".

## Rollback

Deploy the Phase 12 code. The cache table and the extra column are ignored. Usage rows marked `CACHED` stay; the
Phase 12 usage list shows their status as text.
