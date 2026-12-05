# Test report — Phase 14 and the AI extension

Results from GitHub Actions on the Phase 14 pull request (12 Nov 2026). Every pull request runs all of these again;
the numbers below are from the run that passed.

## AI extension Phase 14 (30 Nov 2026)

From the GitHub Actions run on PR #60 (run 46309859853), after the AI extension Phases 2–13. Every pull request runs
all of this again.

| Suite | Count | Result |
| --- | --- | --- |
| Backend unit and integration tests (real PostgreSQL 16 + pgvector) | 483 in 8 modules, of which knowledge-service 130 | ✅ all pass |
| Web unit and component tests | 198 in 31 files | ✅ all pass |
| Database migrations and schema rules (6 databases) | 240 checks | ✅ |
| OpenAPI contract lint, dependency/secret scan, 9 images built and scanned | — | ✅ |
| End-to-end journeys (Playwright, whole stack in Docker) | 13, of which 2 new for the AI layer | ✅ |
| Accessibility (axe-core, WCAG 2.2 A/AA) | 36 screens, of which 9 new in the AI journey (writing request, label editor, material, review question with and without a picture, guest start, question and result) | ✅ no serious or critical problems |
| Smoke check from outside (`infra/scripts/smoke-check.sh`) | 12 checks | ✅ |
| Load test of mock exams (20 students, 3 minutes) | 183 mock exams, 2,321 requests, 0% failed | ✅ start p95 372 ms, answer 15 ms, submit 17 ms |

**The AI journey** (`e2e/tests/05-ai-content.spec.ts`) runs the AI layer end to end with a free fake provider that
speaks the OpenAI API: textbook upload → reading → chapters approved → indexing with embeddings → material search →
AI writes 4 questions → a model from another provider checks them blind → sent to the Free Public bank → a labelled
diagram makes 8 picture questions without AI → all 12 reviewed and published → the exam opened to guests → a visitor
practises with exactly those questions → the AI overview counts the calls at $0. A second test checks access:
signed-out 401 and student 403 on AI and review endpoints, a reviewer can't publish, one guest visit can't read or
answer another's attempt, and no answer or explanation is sent before answering.

**Also checked:** a 120 MB textbook upload goes through the gateway without the gateway's memory growing (it streams
the file; measured locally).

### What the new tests found

| Found by | Problem | Fix |
| --- | --- | --- |
| AI journey in Docker | knowledge-service refused any provider address that wasn't https or this machine, so a model running in another container on the same server (for example Ollama) could never be used | `KNOWLEDGE_AI_ALLOW_HTTP_HOSTS` lists such host names; empty by default, so every other address still needs https |

### Not covered automatically (AI)

- Writing and checking with a real provider: the journeys use the fake. With the client's keys and a small budget,
  write a few questions and review them by hand.
- Reading real past papers and scanned books (OCR) at full size.

## What runs on every pull request

| Suite | Where | Count | Result |
| --- | --- | --- | --- |
| Backend unit and integration tests (real PostgreSQL 16 via Testcontainers) | `backend/**/src/test` | 326 | ✅ all pass |
| — of which endpoint protection tests (every endpoint × no token, forged token, wrong role) | `EndpointSecurityTests` | 4 services | ✅ |
| Web unit and component tests (Vitest, React Testing Library) | `apps/web/src/**/*.test.tsx` | 152 | ✅ all pass |
| Database migrations and schema rules | `backend/db-tests` | 89 checks | ✅ |
| OpenAPI contract lint | `contracts/openapi` | every service | ✅ |
| Dependency, secret and image scans (Trivy) | CI | 7 images | ✅ no fixable CRITICAL |
| **End-to-end journeys** (Playwright, whole stack in Docker) | `e2e/tests` | 8 | ✅ |
| **Accessibility** (axe-core, WCAG 2.2 A/AA) | `e2e/tests/04-accessibility.spec.ts` | 18 screens | ✅ no serious or critical problems |
| **Load test** of mock exams (k6) | `e2e/load/mock-exam.js` | 3 minutes | ✅ within limits |

## Load test: mock exams

20 students at once, each taking mock exams back to back for 3 minutes: start a 10-question mock, answer each
question 1–3 seconds apart (far faster than a real student, so heavier than real use), submit. Every service, the
gateway, Caddy and PostgreSQL ran together on one standard GitHub-hosted runner (2 CPUs and 7 GB for a private
repository), a smaller machine than the planned production server.

| Measure | Result | Limit |
| --- | --- | --- |
| Mock exams completed | 178 | — |
| Requests | 2,261 (10 a second) | — |
| Failed requests | 0% | < 1% |
| Checks passed | 2,136 of 2,136 | > 99% |
| Start a mock exam (picks questions, asks for access) | 95% under 727 ms (slowest 1.04 s) | 95% under 1.5 s |
| Save an answer | 95% under 27 ms (slowest 60 ms) | 95% under 0.5 s |
| Submit and mark | 95% under 35 ms (slowest 75 ms) | 95% under 1.5 s |

An earlier run gave nearly the same figures (start 502 ms, answer 22 ms, submit 25 ms at the 95th percentile).
Starting an exam is the slowest step because it calls catalog-service for the question pool and subscription-service
for the access decision. At this rate one server handles a class of students starting together comfortably. Before a
large launch (hundreds of students starting in the same minute), repeat the test on the production server with more
students: `k6 run -e STUDENTS=200 -e DURATION=10m e2e/load/mock-exam.js`.

## Problems the new tests found (all fixed in Phase 14)

| Found by | Problem | Fix |
| --- | --- | --- |
| Security review | The web server's Content Security Policy blocked the PayHere checkout form, so live payments couldn't start | CSP allows PayHere's checkout addresses; e2e checks the header |
| Security review | Formulas lost their layout under the same policy (KaTeX uses inline styles) | `style-src-attr 'unsafe-inline'` (style attributes only; scripts stay locked down) |
| Security review | A production server would accept the PayHere sandbox, where test cards buy real access | Refused under `prod` unless explicitly allowed for staging |
| Security review | Signing keys fell back to temporary ones in production unless a separate flag was set | Required under `prod` |
| Security review | Token refresh shared the sign-in rate limit (20 a minute per connection), so a class on one connection would get errors | Separate allowance (ADR-015 amendment) |
| Security review | A sign-in "return to" address with a space broke the callback after a successful Google sign-in | Only valid same-site paths are accepted |
| New CI check | The Tomcat security override (11.0.25) had become older than Spring Boot 4.1.2's own 11.0.27 | Overrides removed; CI now fails on any downgrade |
| axe | Account menu button: accessible name didn't contain its visible text | Name built from the visible text |
| axe | "Administration" sidebar label and error references: too little contrast | Darker text |
| axe | Links inside sentences were distinguished by colour only | In-text links are underlined |
| axe | Result page: the score line was an invalid child of a description list | Moved out of the list |
| End-to-end | Start page said "Start a adaptive exam" | "Start an adaptive exam" |
| End-to-end | Building all images at once (`docker compose up --build`) sometimes failed: the builds corrupted their shared Maven cache | The cache is locked while in use |

## Not covered automatically

- Manual keyboard and screen-reader pass of the exam screens (NVDA or VoiceOver), especially the mock exam timer
  announcements and the question map.
- Phones: the journeys run on a desktop-sized browser; the screens were checked at phone width by hand during each
  phase.
- Live PayHere payments and refunds (needs the live merchant account; the sandbox flow was tested in Phase 11).
- An independent penetration test before taking payments at scale.

## Running the tests yourself

See `e2e/README.md` for the browser and load tests, and the README for backend and web tests.
