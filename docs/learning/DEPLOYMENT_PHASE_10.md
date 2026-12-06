# Learning Phase 10 — upgrading a running server

Phase 10 adds lesson progress, saved lessons and links from lessons to exam practice. It changes:

- content-service: migration V6; it now reads catalog-service's event feed and offers its own (`/internal/events`);
- identity-service: the `content-service` client may also use scope `catalog.internal` (the catalogue feed);
- web: Mark as done, progress, Save, Saved lessons, Practise with exam questions, and Exam practice on the admin
  Topics page.

There are no new secrets and no new containers. Phases 2–9 must already be deployed, and
`CONTENT_SERVICE_CLIENT_SECRET` must be set (Phase 5) for exam links to follow renamed or deleted exams.

## Steps (from the repository folder on the server)

1. Take a backup:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql
   ```
2. Get the new code (`git pull` once the pull request is merged).
3. Build and start. content-service applies V6; identity-service picks up the new scope:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
4. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   docker compose -f infra/compose/docker-compose.yml --env-file .env logs content-service | grep -i "catalogue feed"
   ```
   No "Reading the catalogue feed failed" lines means the feed is read. On first start content-service reads the
   catalogue's whole event history once; it only changes exams that lessons link to.

## Using it

- Admin → Learning → *category* → a subtopic's **Topics** page → **Exam practice** → **Link exam topics**: choose an
  exam of the same category and its topics. Students see the link once the exam is published.
- Students: **Mark as done** under each published topic; **Save** on the page or a topic; **Learn → Saved lessons**.

## Rolling back

Deploy the previous content-service, identity-service and web images. V6 only adds tables and two unique
constraints; the older content-service starts with them in place and ignores them.
