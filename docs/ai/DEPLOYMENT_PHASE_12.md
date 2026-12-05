# Deploying AI extension Phase 12 (labelled diagrams)

Do Phase 11 first (`DEPLOYMENT_PHASE_11.md`). Sending questions needs Phase 9's `KNOWLEDGE_SERVICE_CLIENT_SECRET`.

Two migrations, which run by themselves: knowledge V12 (labels) and catalog V6 (the picture a question was made
from). No new containers, volumes, secrets or settings. knowledge-service gains a WebP reader library; its image
already has the fonts used to draw the letters.

## Rebuild and restart

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build catalog-service knowledge-service web
$COMPOSE up -d catalog-service knowledge-service web
```

## Check it worked

1. `$COMPOSE ps`: all services healthy.
2. **Admin → Categories → a category → Image library → Label** on a diagram. Add 4 letters, name them, save, approve.
3. Under **Questions from revision 1**, send them to a topic. They appear in **Review AI questions** with the picture.

## Rollback

Deploy the Phase 11 code. The new tables and columns are ignored; questions already sent stay in the question bank.
