# Deploying AI extension Phase 10 (guest exams)

Do Phase 9 first (`DEPLOYMENT_PHASE_9.md`).

Phase 10 adds two migrations, which run by themselves when the services start: catalog V5 (`exam.guest_access`) and
assessment V4 (guest visits). No new containers, volumes or secrets. Every exam starts **closed** to guests, so
nothing changes for visitors until an administrator opens an exam.

## 1. Settings (optional)

These are the defaults. To change one, add it to `.env` on the server:

```
GUEST_EXAMS_ENABLED=true        # false switches guest exams off everywhere
GUEST_ATTEMPTS_PER_VISIT=3
GUEST_MAX_QUESTIONS=20
GUEST_MAX_MINUTES=30
GUEST_VISIT_LENGTH=2h
GUEST_KEEP_FOR=7d               # guest visits and their results are deleted after this
```

## 2. Rebuild and restart

```bash
COMPOSE="docker compose -f infra/compose/docker-compose.yml --env-file .env"
git pull
$COMPOSE build catalog-service assessment-service gateway web
$COMPOSE up -d catalog-service assessment-service gateway web
```

## 3. Check it worked

1. `$COMPOSE ps`: all services healthy.
2. Put two questions of a published exam in the Free Public bank, then **exam setup → step 5 → Open to guests**.
3. In a private browser window (signed out), open the exam: **Try it free, no sign-in** → start a practice → answer
   → see the result with "You're trying this as a guest".
4. Start 3 attempts; the 4th says the visit's attempts are used. That is correct.
5. Close the exam to guests: the exam page shows **Sign in to start** again.

## Rollback

Deploy the Phase 9 code. It ignores the new column and table. Guest visits stop working; nothing else changes.
