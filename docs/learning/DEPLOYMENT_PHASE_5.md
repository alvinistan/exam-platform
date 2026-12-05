# Learning Phase 5 — upgrading a running server

Phase 5 adds lesson pages for students, per-chapter Scroll/Accordion layouts, and paid chapters that open with a plan.
It changes three services:

- subscription-service: migration V8;
- content-service: migration V3;
- identity-service: a new service client, `content-service`.

There is one new secret and no new containers. Phases 2–4 must already be deployed.

Existing plans and entitlements open **no** paid chapters until an administrator turns Learning on for a plan
(decision D8). The first chapter of every subject is free to signed-in students regardless.

## Steps (from the repository folder on the server)

1. Take a backup:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql
   ```
2. Get the new code (`git pull` once the pull request is merged).
3. Add the new secret to `.env`. identity-service and content-service both read it. Keep it out of shell history and
   the repository:
   ```bash
   echo "CONTENT_SERVICE_CLIENT_SECRET=$(openssl rand -hex 24)" >> .env
   ```
   Without it the site still works, but every paid chapter stays locked, even for students with a plan.
4. Build and start. subscription-service applies V8 and content-service applies V3:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
5. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   ```
   "Lessons need a sign-in" should answer 401.

## Using it

1. **Open lessons with a plan.** Admin → Plans → edit a plan → **Learning (lessons)**:
   - **Every category**, or **Chosen categories** and tick them.
   - Students who already bought the plan keep what they bought; new buyers get the new setting.
2. **Give lessons by hand.** Admin → Access → **Give Premium** includes "Also open every paid chapter in Learn"
   (ticked by default).
3. **Choose a chapter's layout.** Admin → Learning → *category* → **Layout** on a chapter:
   - choose Scroll or Accordion, and for Accordion how many sections may be open and which opens first;
   - **Preview as a student** shows the result.
   - Changing the category's default layout in its Settings changes every chapter that follows it; the screen says
     how many before saving.

## Rolling back

Deploy the previous image tags. V3 and V8 only add tables and columns, so older services start normally with them in
place. Paid chapters were not locked before Phase 5 had lesson pages, so rolling back removes the lesson pages
rather than opening anything.
