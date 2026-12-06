# Learning Phase 9 — upgrading a running server

Phase 9 adds review and publication of lessons, and shows published lessons to students. It changes:

- content-service: migration V5 (allowed moves between version states; one version in progress per topic);
- gateway: `/api/review/lessons/**` goes to content-service (the rest of `/api/review/**` still goes to
  catalog-service);
- web: Review lessons, publishing in the Content Studio, and lessons on the student pages.

There are no new secrets and no new containers. Phases 2–8 must already be deployed.

## Before upgrading

V5 refuses a second version in progress per topic. Phase 7 and 8 only ever created drafts, so a server upgraded in
order has none. To be sure, this must return no rows:

```bash
docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres \
  psql -U postgres -d content -c "SELECT document_id FROM document_version WHERE status IN ('DRAFT','IN_REVIEW','APPROVED') GROUP BY document_id HAVING count(*) > 1"
```

## Steps (from the repository folder on the server)

1. Take a backup:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql
   ```
2. Get the new code (`git pull` once the pull request is merged).
3. Build and start. content-service applies V5:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
4. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   ```

## Who reviews

Admins can review. To let someone review without the admin area, give them the REVIEWER role (Admin → Users). They
see **Review lessons** in the account menu; they can approve, send back and reject, but not publish.

## Using it

1. Content Studio: finish a draft, wait for "Saved", then **Send for review**.
2. Review lessons: open it, read it and its changes, then **Approve**, **Send back** (with a note) or **Reject**
   (with a reason).
3. Publish it from the studio or the review screen. If a file it uses has unknown rights or isn't checked, publishing
   lists it; fix it in Media and publish again.
4. Students see it on the subtopic's page straight away. **Put back** in the studio's Versions shows an earlier version
   again; **Unpublish** takes the lesson away (with a reason).

## Rolling back

Deploy the previous gateway, content-service and web images. V5 only adds an index and a trigger; the older
content-service starts with them in place (it never moves a version out of DRAFT). Versions already published stay
published in the database but the older web doesn't show them to students.
