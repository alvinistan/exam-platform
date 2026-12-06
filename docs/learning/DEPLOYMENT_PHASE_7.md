# Learning Phase 7 — upgrading a running server

Phase 7 adds the Content Studio (lesson drafts) and the lesson media library. It changes content-service only:

- migration V4 (documents, versions, version events, media);
- a new volume, `contentmedia`, for lesson images and PDFs.

There are no required new secrets and no new containers. Phases 2–6 must already be deployed.

Students don't see lesson text yet: drafts are reviewed and published in Phase 9.

## Steps (from the repository folder on the server)

1. Take a backup:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env exec -T postgres pg_dumpall -U postgres > backup.sql
   ```
2. Get the new code (`git pull` once the pull request is merged).
3. Optional: give lesson media links a fixed signing key, so links on screen keep working across restarts:
   ```bash
   echo "CONTENT_MEDIA_SIGNING_KEY=$(openssl rand -base64 32)" >> .env
   ```
   Without it a key is made at each start; links last only minutes anyway.
4. Build and start. content-service applies V4, and Docker creates the `contentmedia` volume:
   ```bash
   docker compose -f infra/compose/docker-compose.yml --env-file .env up -d --build
   ```
5. Check:
   ```bash
   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
   ```

Include the new volume in file backups from now on, as with `catalogmedia`:
```bash
docker run --rm -v "$(docker volume ls -q | grep -E 'contentmedia$')":/data:ro -v "$PWD":/backup alpine \
  tar czf /backup/contentmedia-$(date +%Y%m%d).tar.gz -C /data .
```

## Using it

1. **Topics first.** Each subtopic needs its topics (Topics page, Phase 4).
2. **Write.** Admin → Learning → *category* → **Content Studio**, pick a subtopic and a topic, then **Start writing**.
   The draft saves itself; the side panel shows its checks.
3. **Media.** Upload images and PDFs in **Media**, or from the image and download buttons in the editor. Record each
   file's rights and mark it checked; the checks panel lists the files that still need this.

## Rolling back

Deploy the previous content-service image. V4 only adds tables, so the older service starts normally with them in
place. The drafts and files stay for when Phase 7 is redeployed.
