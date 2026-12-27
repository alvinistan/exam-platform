# Learning and AI on the live server

Found on 7 December 2026: https://leenexlabs.duckdns.org answered `503 Service unavailable` for every `/api/lessons/…`
request, so Learn pages couldn't load.

**Why.** The server keeps its own `infra/compose/docker-compose.yml`, edited by hand to use the Docker Hub images
(`<Docker Hub user>/leenex-platform:<service>-latest`), its domain and HTTPS on ports 80/443. That file has no
`knowledge-service` or `content-service`, and its database runs plain `postgres:16-alpine`, without the pgvector
extension the AI needs. So every deploy started seven services, not nine.

## What the deploy now does (8 Dec 2026)

The server's own file is **not** changed. The deploy job adds a second file and Compose merges the two:

1. Copies `infra/compose/docker-compose.learning.yml` and the two database scripts in `infra/scripts/` to the server.
2. Backs up `.env` (`.env.backup-<time>`, the last five are kept). Then it adds any of these that are missing or empty,
   with new random values, printing only the names: `LEENEX_IMAGES`, `KNOWLEDGE_DB_PASSWORD`, `CONTENT_DB_PASSWORD`,
   `KNOWLEDGE_SERVICE_CLIENT_SECRET`, `CONTENT_SERVICE_CLIENT_SECRET`, `CONTENT_MEDIA_SIGNING_KEY`. Values already set
   are never changed.
3. Pulls the images and restarts the database on the pgvector image (`postgres-latest`). This is the same PostgreSQL 16
   on the same data volume, so all data stays.
4. Creates the `knowledge` and `content` databases and their logins if they're missing
   (`add-knowledge-database.sh`, `add-content-database.sh`), and sets the two logins' passwords to the values in `.env`.
5. Starts everything, then fails the run if any of the ten services isn't running.

The second file only adds things: the two services and their volumes (`knowledgematerials`, `contentmedia`), the
database image, and the settings that let the gateway, catalog-service and identity-service reach the new services.
The web container, the domain, HTTPS and the existing volumes are left as they are in the server's file.

The database is briefly restarted on the first deploy (about half a minute), so exams pause for that time.

## Before the first deploy with this change

Optional but sensible: take a database backup on the server.

```bash
cd ~/exam-platform
mkdir -p ~/backups
docker compose --env-file .env -f infra/compose/docker-compose.yml exec -T postgres pg_dumpall -U postgres \
  | gzip > ~/backups/before-learning.sql.gz
```

## Changing the site's domain

The address Caddy serves, and gets HTTPS certificates for, is `SITE_ADDRESS` in the server's `.env`. The deploy adds
`SITE_ADDRESS=leenexlabs.duckdns.org` when it is missing, so a server set up before this setting keeps the test
address. To move to the production domain (for example edubito.com):

1. Point the domain's DNS A record at the server's static IP and wait until `dig +short edubito.com` shows it.
   Ports 80 and 443 must be open so Caddy can get the certificate.
2. In `.env` on the server set both addresses together:
   - `SITE_ADDRESS=edubito.com` (several names: `SITE_ADDRESS=edubito.com, www.edubito.com`)
   - `PUBLIC_BASE_URL=https://edubito.com` (identity-service uses it for the Google sign-in return address,
     subscription-service for the PayHere return and notify addresses)
3. In Google Cloud Console, add `https://edubito.com` to the OAuth client's authorised JavaScript origins and the
   matching redirect URI, and add the domain to the consent screen's authorised domains.
4. In the PayHere merchant portal, add the new domain. PayHere issues a merchant secret for each domain, so put the
   new domain's secret in `.env` as `PAYHERE_MERCHANT_SECRET`.
5. Run the deploy (push to `deploy`, or run the workflow on that branch), or restart by hand:
   `docker compose --env-file .env -f infra/compose/docker-compose.yml -f infra/compose/docker-compose.production.yml up -d web identity-service subscription-service`
6. Check `infra/scripts/smoke-check.sh https://edubito.com`, then sign in with Google and open a checkout.

Keep the old name working for a while by listing both in `SITE_ADDRESS` (Caddy gets a certificate for each), and
only remove it once Google sign-in and PayHere work on the new domain.

## Running Compose by hand on the server

Always name both files:

```bash
cd ~/exam-platform
C="docker compose --env-file .env -f infra/compose/docker-compose.yml -f infra/compose/docker-compose.learning.yml"
$C ps
$C logs --tail 200 content-service      # or knowledge-service
```

Running with the first file only would leave the two new services out.

## Check

```bash
curl -s -o /dev/null -w '%{http_code}\n' https://leenexlabs.duckdns.org/api/lessons/categories   # 200
```

Then in the browser: Admin → Learning → set up a category. **Learning** in the navbar shows it once a subject is
published.

## If something goes wrong

- A deploy fails with "… is unhealthy": the lines after it in the deploy log say why. To see it again on the server, run
  `bash infra/scripts/explain-unhealthy.sh` (it only reads, and hides secrets).
- **Payments** in `.env`, with `SPRING_PROFILES_ACTIVE=prod`. `PAYMENT_PROVIDER=TEST` (or `NONE`) means paid checkout is
  **off**: the site works and plans are shown, but nobody can buy one. To sell plans, set `PAYMENT_PROVIDER=PAYHERE`;
  subscription-service then refuses to start with unsafe settings:
  - `PAYHERE_MERCHANT_ID` and `PAYHERE_MERCHANT_SECRET` must both be set;
  - live site: `PAYHERE_SANDBOX=false`, live credentials, and an `https://` `PUBLIC_BASE_URL`;
  - test site only: `PAYHERE_SANDBOX=true` with `PAYMENTS_ALLOW_SANDBOX_IN_PROD=true`. Sandbox test cards then unlock
    paid plans without real money, so never use this once real students pay.
- A service doesn't become healthy: `$C logs --tail 200 content-service` (or `knowledge-service`).
- A database login fails: compare `KNOWLEDGE_DB_PASSWORD` / `CONTENT_DB_PASSWORD` in `.env` with the newest
  `.env.backup-*`. The next deploy sets the logins' passwords to `.env` again.
- Go back: `docker compose --env-file .env -f infra/compose/docker-compose.yml up -d --remove-orphans`. That stops the
  two new services. The new databases stay, but nothing uses them, and exams work as before. The database stays on
  the pgvector image, which runs the existing data exactly as before.
