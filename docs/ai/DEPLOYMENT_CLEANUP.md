# Deploying the clean-up (sample exam removed, category deletion)

Do this after the book autopilot (`DEPLOYMENT_AUTOPILOT.md`). Catalog migration V8 runs by itself. No new secrets or
volumes. catalog-service now calls assessment-, subscription- and knowledge-service (only when an admin deletes a
category, with the admin's own sign-in); the addresses are set in `infra/compose/docker-compose.yml`
(`ASSESSMENT_SERVICE_URL`, `SUBSCRIPTION_SERVICE_URL`, `KNOWLEDGE_SERVICE_URL`). Rebuild the four services and the
web app:

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE up -d --build catalog-service assessment-service subscription-service knowledge-service web
infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
```

To remove the old O/L Science sample: archive its exam (if published), then **Admin → Categories → Delete** on its
category. If students tried it, the dialog says so and it stays archived instead.

Rollback: deploy the previous commit. V8 only replaces two trigger functions; the old code never sets
`catalog.purging`, so it behaves as before.
