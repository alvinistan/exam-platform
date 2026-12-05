# Deploying AI extension Phase 4 (reading documents)

Do Phase 3 first (`DEPLOYMENT_PHASE_3.md`).

Phase 4 adds a database migration (it runs by itself when knowledge-service starts) and puts **Tesseract OCR** in
the knowledge-service image. No downtime for exams: only knowledge-service and the web app restart.

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build knowledge-service web
$COMPOSE up -d knowledge-service web
```

Files uploaded in Phase 3 are not read by themselves. Open each one and click **Read now**.

## Check it worked

1. Open **Admin → Material library** and upload a small PDF with bookmarks.
2. Open it. Within a minute, **Reading the file** shows the page counts and **Chapters and topics** fills in.
3. Approve the entries, then **Approve material**.

## Size and memory

- The image is larger, because it now includes Tesseract (English) and fonts.
- Reading uses memory, and OCR uses more: one page is rendered as a 300 dpi picture at a time. If knowledge-service
  is stopped for lack of memory (`docker inspect` shows `OOMKilled`), lower the DPI with `KNOWLEDGE_OCR_DPI=200`
  in `.env`.
- OCR is slow: seconds per scanned page, so a whole scanned book can take a long time. Only pages without a text
  layer are sent to OCR, and at most 500 per file (`KNOWLEDGE_OCR_MAX_PAGES`).
- To turn OCR off: `KNOWLEDGE_OCR_ENABLED=false`. Scanned pages are then reported as having no readable text.

## Virus scan (optional, off by default)

To scan every upload with ClamAV:

1. Add a ClamAV container (for example `clamav/clamav`, about 1 GB of memory) on the same Docker network, named
   `clamav`.
2. Set `KNOWLEDGE_VIRUS_SCAN_ENABLED=true` in `.env` and restart knowledge-service.

When the scan is on and ClamAV doesn't answer, uploads are refused, not stored unscanned.

## Rollback

`$COMPOSE stop knowledge-service`. Exams don't use it.

The migration adds two tables (`document_page`, `document_section`) and some columns. Rolling back to the Phase 3
code is safe: it ignores them.
