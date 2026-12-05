# Deploying AI extension Phase 9 (review and publishing)

Do Phase 8 and the exam categories first (`DEPLOYMENT_PHASE_8.md`, `DEPLOYMENT_CATEGORIES.md`).

Phase 9 adds three migrations, which run by themselves when the services start: identity V3 (REVIEWER role),
catalog V4 (`ai_provenance`) and knowledge V10 (sent drafts). No new containers or volumes.

## 1. One new secret (optional)

knowledge-service needs a password to send questions to catalog-service. Make a long random one on the server:

```bash
openssl rand -base64 36
```

Put it in `.env` on the server only (never in chat, the database or git):

```
KNOWLEDGE_SERVICE_CLIENT_SECRET=<the value>
```

Without it, everything else works; the writing page says "Sending isn't set up on this server".

## 2. Rebuild and restart

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build identity-service catalog-service knowledge-service gateway web
$COMPOSE up -d identity-service catalog-service knowledge-service gateway web
```

identity-service must restart with the new secret before knowledge-service can send.

## 3. Check it worked

1. `$COMPOSE ps`: all services healthy.
2. **Admin → Users:** **Make reviewer** on a test account. That account sees **Review AI questions** and nothing else
   from the admin pages.
3. On a writing request with checked drafts: **Question bank → Send ready questions** → choose a topic and bank →
   **Send**. The drafts show **In the question bank**.
4. **Review AI questions** shows them under **To review**. Approve one, then (as an admin) **Publish**.
5. In the question bank, try to publish another AI-written draft directly: it is refused with "A person must review
   it". That is correct.

## Rollback

Deploy the earlier code. The new tables and columns are ignored by it. Questions already sent stay in the question
bank as ordinary drafts or published questions; review them by hand there.
