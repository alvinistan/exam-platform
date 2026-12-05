# Deploying AI extension Phase 11 (topic needs)

Do Phase 10 first (`DEPLOYMENT_PHASE_10.md`).

One migration, which runs by itself: knowledge V11 (which exam topic a writing request is for). No new containers,
volumes, secrets or settings.

## Rebuild and restart

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build assessment-service knowledge-service gateway web
$COMPOSE up -d assessment-service knowledge-service gateway web
```

## Check it worked

1. `$COMPOSE ps`: all services healthy.
2. **Admin → Topic needs** → choose a published exam. Its topics appear with students' levels and question counts.
   With no student answers yet, only topics without questions are listed.
3. Press **Write … questions** on a topic: AI writing opens filled in for it.

## Rollback

Deploy the Phase 10 code. The new columns are ignored.
