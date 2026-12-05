# Deploying exam categories as workspaces

Do Phase 8 first (`DEPLOYMENT_PHASE_8.md`).

This adds a database migration (knowledge V9; it runs by itself when knowledge-service starts). No new containers,
volumes or settings. Only knowledge-service and the web app restart:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build knowledge-service web
$COMPOSE up -d knowledge-service web
```

## After deploying

1. **Admin → Categories:** create the categories you need (for example Cambridge, Edexcel, Local Examinations,
   School Examinations), or use the ones you already have. Exams keep their categories.
2. Open each category → **Curricula** → **Move an existing curriculum here** for curricula made before this change
   (they start without a category). Their books, papers, images and AI writing then appear in the category.
3. Optional: **AI and instructions** to choose models and add notes per category. Without that, the site-wide AI
   settings are used, exactly as before.

## Check it worked

Open a category: the **Overview** counts match what you moved in, and **Books and notes** lists its books.

## Rollback

`$COMPOSE stop knowledge-service` (exams don't use it), or deploy the Phase 8 code, which ignores the new column and
table. Writing and checking then use the site-wide models again.
