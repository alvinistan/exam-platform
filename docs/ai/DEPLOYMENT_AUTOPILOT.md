# Deploying the whole-book fixes and the book autopilot

Do this after the AI extension (`DEPLOYMENT_AI.md`). Migrations run by themselves: knowledge V14 (sections left
out when reading), V15 (autopilot runs) and V16 (book figures), and catalog V7 (a question's picture can be a book
figure). Figure pictures are stored in the existing materials volume. No new containers, volumes or secrets.
Rebuild knowledge-service, the gateway, the other services (the shared error handler changed: 503 instead of 500 when a service can't be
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

Rollback: deploy the previous commit. The new columns and tables are ignored by the old code. Picture questions
already in the bank keep their picture (it is a normal question image).
