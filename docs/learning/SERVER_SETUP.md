# Learning and AI on the live server

Found on 7 December 2026: https://leenexlabs.duckdns.org answered `503 Service unavailable` for every `/api/lessons/…`
request, so Learn pages couldn't load.

**Why.** The server keeps its own `infra/compose/docker-compose.yml`, edited by hand to use the Docker Hub images
(`<Docker Hub user>/leenex-platform:<service>-latest`), its domain and HTTPS on ports 80/443. That file has no
`knowledge-service` or `content-service`, and its database runs plain `postgres:16-alpine`, without the pgvector
extension the AI needs. So every deploy started seven services, not nine.

## Current production release process

The deployment pipeline publishes commit-specific images, copies the repository's base Compose and production
override plus database initialization scripts, preserves the previous configuration and .env in a private
`release-config-backups` archive, and validates the configuration without printing secret values.
The ten services use a single full `RELEASE_SHA` from GitHub. The workflow checks database provisioning,
container readiness and the public smoke endpoints; it records the SHA in .env after success. Prior images
are retained for rollback.

Before first deployment to a new host, create .env from the example, configure persistent JWT/media keys,
database passwords and the public HTTPS address. Keep checkout off until live PayHere credentials are ready.
The server must run a Docker Compose version supporting !reset and !override, with Python 3 installed.
Keep the same Compose project name and persistent volume names when transferring existing data.

**Before a release with existing data:** take a complete encrypted backup during a maintenance window.
Follow [the backup/restore guide](../operations/BACKUP_AND_RESTORE.md), store a copy off-server, and verify restore
onto an isolated empty server. Record the actual release SHA, checksums and row-count results. Do not run
restore against the live database. Verify that the new server has the existing content before switching DNS.

## Changing the site's domain

The address Caddy serves, and gets HTTPS certificates for, is `SITE_ADDRESS` in the server's `.env`. Set this value explicitly before deployment. To move to the production domain (for example edubito.com):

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
C="docker compose --env-file .env -f infra/compose/docker-compose.yml -f infra/compose/docker-compose.production.yml"
$C ps
$C logs --tail 200 content-service      # or knowledge-service
```

Running with the first file only would use development settings instead of the pinned production images.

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
- Rollback: use the preceding verified release SHA and matching archived Compose files and environment settings. First check migration compatibility; if schema changes prevent application rollback, follow the tested backup/restore recovery plan. Do not delete database volumes or run the development Compose file on production.
