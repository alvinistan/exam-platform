# Deploying the whole-book fixes and the book autopilot

Do this after the AI extension (`DEPLOYMENT_AI.md`). Two knowledge migrations run by themselves: V14 (sections left
out when reading) and V15 (autopilot runs). No new containers, volumes or secrets. Rebuild knowledge-service,
the gateway, the other services (the shared error handler changed: 503 instead of 500 when a service can't be
reached) and the web app:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE up -d --build
infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
```

Uploads can now be up to 500 MB (`KNOWLEDGE_MAX_UPLOAD`, `KNOWLEDGE_MAX_REQUEST`). Books read before this update
keep their sections; read them again (**Read again** on the material) to have their extras left out automatically.

Check: open an approved book in the Material library; **Make an exam from this book → Preview** shows its chapters and
topics without creating anything.

Rollback: deploy the previous commit. The new column and tables are ignored by the old code.
