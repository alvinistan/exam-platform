# Deploying AI extension Phase 3 (material library)

Do Phase 2 first (`DEPLOYMENT_PHASE_2.md`).

Phase 3 adds a database migration, which runs by itself when knowledge-service starts, and **one new Docker volume**,
`knowledgematerials`, for the uploaded files. No downtime for exams: only knowledge-service and the web app restart.

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build knowledge-service web
$COMPOSE up -d knowledge-service web
```

## Check it worked

1. Sign in as admin and open **Admin → Material library**.
2. Add a curriculum.
3. Upload a small PDF.
4. Open it, then download it.

## Disk space and backups

- Textbooks are large. Check free disk space with `df -h` before uploading many books. Each file is kept once per
  version.
- **Add the new volume to your backups**, next to the database dump:
  ```bash
  VOL=$(docker volume ls -q | grep knowledgematerials)   # e.g. compose_knowledgematerials
  docker run --rm -v "$VOL":/data:ro -v ~/backups:/backup alpine \
    tar czf /backup/knowledge-materials-$(date +%F).tar.gz -C /data .
  ```
- The upload limit is 200 MB per file. Change it with `KNOWLEDGE_MAX_UPLOAD` and `KNOWLEDGE_MAX_REQUEST`
  (a little larger) in `.env`.

## Rollback

`$COMPOSE stop knowledge-service`. Exams don't use it.

The migration only adds tables (`curriculum`, `material`, `material_version`). To remove them, roll back to the
Phase 2 code and drop the three tables as postgres.
