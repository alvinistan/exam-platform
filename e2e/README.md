# End-to-end, accessibility and load tests

Phase 14 (and AI extension Phase 14). These run against the **whole stack in Docker**: the production web server
(Caddy, with its security headers), the gateway, all six services and PostgreSQL. Three small fakes stand in for outside
services, and only `infra/compose/docker-compose.e2e.yml` starts them. Never deploy that file.

- `fake-google/server.mjs` replaces Google and Apple sign-in: anyone who can reach it can sign in as any email address.
- `fake-mail/server.mjs` takes the messages the site sends and shows them to the tests; it delivers nothing.
- `fake-ai/server.mjs` speaks the OpenAI API for knowledge-service. It writes fill-in-the-word questions from the
  evidence it is sent and answers checks from that evidence, so the platform's own rules (grounding, blind checking,
  sending, review) run exactly as with a real provider. It is free and calls nothing outside.

`fixtures/` holds the small textbook and diagram the AI journey uploads (`python3 fixtures/make_fixtures.py` makes
them again).

CI runs all of this on every pull request (job "End-to-end, accessibility and load tests"); the report, traces,
videos of failures, the load-test summary and the service logs are kept as the `e2e-report` artifact for 14 days.

## Run locally

From the repository root, with Docker running and a `.env` made from `.env.example`:

```bash
docker compose -f infra/compose/docker-compose.yml -f infra/compose/docker-compose.e2e.yml --env-file .env up -d --build --wait
cd e2e
npm ci
npx playwright install chromium
npx playwright test            # all journeys; add --ui to watch them
npx playwright show-report     # after a failure: steps, screenshots, trace
```

The `setup` project runs first: the admin (`admin@e2e.test`, set as `ADMIN_BOOTSTRAP_EMAIL` by the e2e compose file)
builds the test exam (from `fixtures/science-questions.csv`) and publishes it through the admin screens. The other tests use that exam, and every test signs
in a new student, so they don't affect each other. Start from an empty database (`down -v`) for a clean run.

| File | What it checks |
| --- | --- |
| `00-admin-publishes-exam` | Admin builds the test exam and publishes it; its address works for anyone |
| `01-practice` | Practice and Adaptive: instant feedback, result by topic, history |
| `02-mock-and-premium` | Mock exam: timer, no answers shown before submitting, review screen, unanswered count, reload safety, the free attempt running out (UI and API), buying a plan with the TEST provider, plan unlocking the mock, receipt, admin payments list |
| `03-access-and-headers` | Students can't reach admin pages or APIs; signed-out callers get 401; one student can't read or change another's attempt; production security headers; no CSP violations |
| `04-accessibility` | axe-core WCAG 2.2 A/AA checks on public, student and admin screens; serious and critical problems fail |
| `05-ai-content` | The AI content layer: free models chosen; a textbook uploaded, read, its chapters approved, indexed with embeddings; material search; AI writes 4 questions; a second provider checks them blind; sent to the Free Public bank; a labelled diagram makes 8 picture questions with no AI; all 12 reviewed and published; the exam opened to guests; a visitor practises with exactly those questions; the AI overview counts the calls at $0. Accessibility checks on the pages with ids (writing request, label editor, material, review, guest pages). Then access: signed-out 401 and student 403 on AI and review endpoints, a reviewer can't publish, one guest visit can't read another's attempt, and no answer is sent before answering |
| `07-redesign` | The design review's journeys: course → lesson → saved → practice → results → dashboard; a dropped connection; a page that can't be downloaded; keyboard only; narrow pages and 200% text; the site's colour; deleting an account |
| `08-sign-in-options` | An administrator enters Apple and mail details (wrong keys refused, test message sent); someone registers by email, chooses a password, changes it and signs in; Apple opens an account and Google joins the same one; stopping at Apple |

## Load test

`load/mock-exam.js` (k6) signs in students through the same sign-in flow, gives each one a plan, then has them take
mock exams over and over: start, answer every question a couple of seconds apart, submit. It fails if more than 1% of
requests fail or if the 95th percentile is over 1.5 s for starting or submitting, or over 0.5 s for saving an answer.

```bash
k6 run -e STUDENTS=20 -e DURATION=3m e2e/load/mock-exam.js
```

Run it after the Playwright setup (it needs the published test exam). Results are in `docs/testing/test-report.md`.

## Smoke check

`infra/scripts/smoke-check.sh http://localhost:8088` checks the running site from outside (read-only, no sign-in):
each service answers through the gateway, protected routes say 401, internal routes 404, and the security headers.
CI runs it after the browser tests; use the same script on the server after a deployment.
