# Deploying AI extension Phase 6 (past papers)

Do Phase 5 first (`DEPLOYMENT_PHASE_5.md`).

Phase 6 adds a database migration (it runs by itself when knowledge-service starts). No new containers, volumes or
settings. Only knowledge-service and the web app restart:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build knowledge-service web
$COMPOSE up -d knowledge-service web
```

## Check it worked

1. Upload a small past paper (type Past paper) and its mark scheme in the material library; wait for **Read**.
2. **Admin → Past papers → Read a past paper**, rules only. Within seconds the questions appear with answers.
3. Approve one, download the Excel file, and import it in **Question bank → Import** for a test exam that has the
   same subject and topic names.

AI reading (method "Rules, then AI") needs a reading model in AI settings, and a budget if the model isn't free.

## Rollback

`$COMPOSE stop knowledge-service` (exams don't use it), or deploy the Phase 5 code, which ignores the new tables.
