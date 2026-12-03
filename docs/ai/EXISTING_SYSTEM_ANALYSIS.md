# Existing System Analysis — AI Examination & Learning extension

- **Date:** 29 Nov 2026
- **Scope:** Phase 1 of the "Leenax AI-Powered Adaptive Examination & Learning Platform" specification and its End-to-End Flow Story.
- **Method:** Read the repository: `backend/` (Maven, 5 services + gateway), `apps/web/`, `infra/`, `contracts/`, `docs/adr/`, Flyway migrations and tests. Branch base: `content-ol-science-past-papers` (`a92d94b`).
- **Not verified here:** the live EC2 server and its database. Everything below comes from the code. The deployed server runs the same code and migrations.

---

## 1. Summary in plain words

Leenex is already a working exam platform:

- exams built from settings, with dynamic URLs;
- subjects, modules (chapters) and topics;
- a versioned question bank with an import template;
- three exam modes, with server-side scoring and timing;
- adaptive levels per topic;
- free/premium access and PayHere payments;
- an admin dashboard;
- CI, end-to-end tests and an EC2 deployment.

The new specification adds a large **AI content layer** on top: a material library, document processing, hybrid RAG, a knowledge graph, AI question generation, independent AI validation, guest exams, and an image library with annotations.

**None of the AI layer exists today.** There are no AI providers, models, embeddings, pgvector, Redis or S3 in the code. So "reuse the existing AI provider architecture" is not possible: it has to be built once, cleanly, as the single AI configuration system.

Most of the *exam* side the spec asks for already exists and must be reused, not rebuilt:

- the exam engine;
- scoring;
- question versions;
- question validation;
- the import template;
- adaptive levels;
- subscriptions.

The audit found **four conflicts** between the spec and the real system. Each needs a decision before building (section 14).

---

## 2. Verified technology stack

| Area | Spec says | Actually in the repo |
|---|---|---|
| Java | 21 | **21** (`backend/pom.xml`) |
| Spring Boot | 3.5.7 | **4.1.2** (keep; ADR-002) |
| Gateway | – | Spring Cloud Gateway (WebFlux) |
| Frontend | React | **React 19.3, Vite 8.3, TypeScript 5.9, Tailwind 4.3, React Router 8.4, TanStack Query 5.104**, TipTap editor, KaTeX |
| Database | PostgreSQL | **PostgreSQL 16** (`postgres:16-alpine`); one database per service |
| Migrations | Flyway | **Flyway**, 16 migrations across 5 services |
| Redis | yes | **Not used.** Rate limiting is in memory at the gateway (ADR-015) |
| Object storage | S3-compatible | **Not used.** Media is on a Docker volume through `FileSystemMediaStorage`, with signed URLs (ADR-012 planned S3 later) |
| Background jobs | – | `@Scheduled` only: `AttemptSweep`, `CatalogFeedPoller`, `PaymentService`, `Housekeeping`. No job queue |
| Events | – | Transactional outbox + pull feed between services (ADR-006) |
| Auth | – | Google sign-in (OIDC) → platform JWTs (ADR-004); roles `STUDENT`, `ADMIN` |
| AI | OpenAI, Gemini, FreeLLMAPI, OmniRoute, LangChain | **None present** |
| Deploy | AWS EC2 | Single EC2 host, Docker Compose + Caddy (HTTPS), DuckDNS domain (ADR-013) |
| CI | – | GitHub Actions: build, unit + integration (Testcontainers), Playwright e2e, Trivy, dependency pin check |

**Consequence:** the stack in the spec is out of date. We keep Boot 4.1.2 and the current versions. Redis and S3 are added only if a phase really needs them (section 13).

---

## 3. Architecture today

```mermaid
flowchart LR
  B[Browser - React app] --> C[Caddy - HTTPS, CSP]
  C --> G[gateway - routing, JWT check, rate limits]
  G --> I[identity-service]
  G --> CA[catalog-service]
  G --> A[assessment-service]
  G --> S[subscription-service]
  G -.-> L[learning-service - empty]
  CA -- outbox feed --> A
  CA -- outbox feed --> S
  A -- internal REST --> CA
  A -- internal REST --> S
  I & CA & A & S --> P[(PostgreSQL 16 - 5 databases)]
  CA --> M[(media volume)]
```

| Service | Owns | Main tables |
|---|---|---|
| identity-service | users, roles, sign-in, tokens | `app_user`, `user_role`, `refresh_token`, `oauth_login_request`, `admin_bootstrap` |
| catalog-service | exams, structure, questions, media, import | `catalog.exam`, `exam_category`, `exam_slug_history`, `subject`, `module`, `topic`, `exam_subject`, `topic_prerequisite`, `exam_mode_config`, `misconception`, `media_object`, `question_import`; per bank: `question`, `question_version`, `question_option`, … |
| assessment-service | attempts, scoring, timing, **adaptive levels** | `attempt`, `attempt_question`, `response`, `answer_history`, `topic_mastery`, `level_change`, `misconception_observation`, `learning_goal`, `recommendation`, `topic_view` |
| subscription-service | free policy, plans, payments, entitlements, promotions, refunds | `free_access_policy`, `subscription_plan`, `subscription`, `entitlement`, `payment_transaction`, `webhook_event`, `campaign`, `discount_code`, `refund`, … |
| learning-service | nothing yet (adaptive moved to assessment, ADR-016) | – |

There are about 90 REST mappings across 31 controllers. The OpenAPI contract is in `contracts/`.

---

## 4. Frontend

`apps/web/src/app/routes.tsx` is one app with feature folders.

- **Public pages:** `/`, `/exams`, `/exams/:slug`, `/plans`, `/signin`.
- **Student pages:**
  - `/dashboard`, `/progress`;
  - `/exams/:slug/start/:mode`, `/attempts/:id`;
  - `/checkout/*`, `/account/*`.
- **Admin pages** (`/admin/*`):
  - exams wizard: details → subjects & topics → questions → exam types → publish;
  - categories, access, plans, promotions, finance, payments;
  - content (subjects, modules, topics);
  - questions (list, editor, import);
  - users.
- **Reusable pieces:**
  - the design system (buttons, dialogs, tables, badges, empty and error states);
  - the TipTap rich-text editor;
  - KaTeX formulas;
  - media upload with alt text;
  - the question preview;
  - `StepPlayer` (Practice and Adaptive) and the mock player.
- **New AI screens** can sit under `/admin/ai/*` using the same layout, navigation and permission guard.

---

## 5. Database ER (existing, simplified)

```mermaid
erDiagram
  EXAM_CATEGORY ||--o{ EXAM : groups
  EXAM ||--o{ EXAM_SUBJECT : uses
  SUBJECT ||--o{ EXAM_SUBJECT : "linked to"
  SUBJECT ||--o{ MODULE : has
  MODULE ||--o{ TOPIC : has
  TOPIC ||--o{ TOPIC_PREREQUISITE : requires
  EXAM ||--o{ EXAM_MODE_CONFIG : configures
  TOPIC ||--o{ QUESTION : "bank_main / bank_trial"
  QUESTION ||--o{ QUESTION_VERSION : versions
  QUESTION_VERSION ||--o{ QUESTION_OPTION : options
  QUESTION_VERSION }o--o| MEDIA_OBJECT : "stem image"
  QUESTION_OPTION }o--o| MEDIA_OBJECT : "option image"
  QUESTION_OPTION }o--o| MISCONCEPTION : "wrong-answer reason"
  ATTEMPT ||--o{ ATTEMPT_QUESTION : "snapshot of version + key"
  ATTEMPT_QUESTION ||--o| RESPONSE : answer
  TOPIC_MASTERY }o--|| TOPIC : "per student (by id)"
```

Cross-service links are by UUID only, with no cross-database foreign keys (ADR-003).

---

## 6. Question bank and the import template (must stay compatible)

- **Two banks** as separate schemas: `bank_main` and `bank_trial`. They have the same structure, built by one function, and separate read-only database roles (ADR-009).
- **Versions:** `question` → `question_version` (`stem_html`, `explanation_html`, `definitions`, `key_points`, `difficulty`, `est_seconds`, `marks`, `frozen_at`) → `question_option` (A–E, `is_correct`, optional image, misconception).
  - Published versions are **frozen by a database trigger** (ADR-008).
  - This already meets spec 10.2 (immutable published versions).
- **Statuses:** `DRAFT → REVIEWED → PUBLISHED → ARCHIVED`, plus validation, which `$.validation.valid` exposes per question.
- **Import template** (CSV/XLSX, `ImportFile`):
  - columns: `subject, module, topic, type, question, option_a…option_e, correct, explanation, key_points, definitions, difficulty, seconds, tags, marks`;
  - flow: validate first, then confirm;
  - rows become drafts;
  - topics must already exist.
  - **All AI extraction and generation must produce rows in exactly this structure** (spec 7.4).
- **Question types today:** `SINGLE` and `MULTI` only. Structured, short-answer, long-answer and calculation questions **do not exist** (see section 14, D4).

---

## 7. Exam workflow (reuse as is)

1. The student starts an attempt (`POST /api/attempts`).
2. The assessment service asks subscription-service for access, and asks catalog for delivery.
3. `QuestionPicker` chooses the questions:
   - `SecureRandom`;
   - topic balance and difficulty by adaptive level;
   - a preference for questions not seen in 7 days;
   - wrong answers repeated.
4. Each `attempt_question` stores a **snapshot of the exact question version and answer key**, so history stays reproducible.
5. Answer keys never reach the browser before the allowed moment.
6. Mock timing is enforced on the server.
7. Submitting is idempotent. A unique (attempt, question) constraint stops duplicate questions.

This already meets spec section 14 ("do not build a second exam engine") and much of 12 (adaptive). Adaptive levels per topic (`topic_mastery`, `level_change`) use documented thresholds, not an LLM.

---

## 8. Authentication and permissions

- Google OIDC sign-in only.
- Platform JWTs are checked at the gateway **and** in every service.
- Roles are `STUDENT` and `ADMIN`. **There is no Super Admin or Content Reviewer role.**
- An endpoint security matrix test covers every endpoint.
- Anonymous visitors can only read the catalogue, plans, access view and signed media.
- **Starting an attempt needs sign-in.** Free access today means "N free attempts per signed-in student".

---

## 9. Media and documents

- Images only: PNG, JPEG, WebP. They are checked by content type and size.
- Stored in `media_object` with a content hash, on a Docker volume. Served through signed, time-limited URLs.
- **No document storage** (PDF, DOCX, PPTX), no versioning of files, and no annotation layer.

---

## 10. Reusable for the new features

| New capability | Reuse |
|---|---|
| Curriculum / chapter / topic tree | `exam_category`, `subject` → `module` (= chapter) → `topic`, `topic_prerequisite` (already a small graph) |
| Temporary AI bank / review | Draft question versions + existing validation + "Mark as ready"; add AI provenance |
| Question versioning | `question_version` + frozen trigger (no change needed) |
| Publication to banks | Existing publish flow; bank membership (see D2) |
| Import compatibility | `ImportFile` row model; AI output → same rows |
| Adaptive difficulty | `topic_mastery`, `level_change`, `QuestionPicker` |
| Guest exam delivery and grading | `attempt` + snapshots + scoring; add an anonymous owner |
| Subscription conversion | Existing plans, checkout and PayHere |
| Images | `media_object`, upload validation, signed URLs |
| Jobs | Outbox pattern; `@Scheduled` workers (extend with a database-backed job table) |
| Admin UI | Admin layout, tables, wizard steps, preview, editor |

---

## 11. Technical limits found

1. There is no AI provider code, so the provider layer, keys, budgets and usage tracking are all new work.
2. `postgres:16-alpine` has **no pgvector**. The fix is to switch the image to `pgvector/pgvector:pg16`, which keeps the data volume. This needs a short planned restart on EC2.
3. No OCR or document parsing. This needs Apache PDFBox, Apache POI (already used for XLSX) and Tesseract. Tesseract adds about 100 MB to one image.
4. The single EC2 host is shared with live exams. Heavy jobs (OCR, embeddings) can slow down students, so they need a separate worker with low concurrency.
5. There are only two roles. A reviewer role needs identity and gateway changes.
6. Only MCQ (single/multi) is supported. Other question types touch catalog, assessment, the player and scoring.
7. Media lives on one disk, with no S3. That is fine for now; large textbook PDFs make S3 (or at least backups of that volume) more important.

---

## 12. Compatibility risks

| Risk | Mitigation |
|---|---|
| Changing the Postgres image breaks the deployment | Same major version (16); test on a copy of the volume; backup first |
| AI tables slow catalog queries | Put the AI layer in its own database and service (see D3) |
| Guests break the "free attempts per student" rule | A separate guest policy; guests can only use Free Public Bank exams |
| AI output that doesn't fit the template | All AI output goes through the existing validator before it is stored |
| Prompt injection from uploaded books | Treat document text as data; fixed system prompts; strict output schema; human review |
| Unexpected AI bills | Free-first, paid calls blocked by default, per-job/day/month budgets (spec 16.3) |
| Textbook copyright (e.g. Cambridge books) | License field required on every material; only approved sources used |

---

## 13. Recommended integration architecture

- **One new service, `knowledge-service`** (its own database `knowledge`, with pgvector). It covers:
  - the material library;
  - document processing;
  - chunks, embeddings and full-text search;
  - the knowledge graph (nodes, edges, sources);
  - RAG retrieval;
  - AI providers, budgets and usage;
  - generation and validation jobs;
  - the image annotation layer.
- **Why a service and not more code in catalog:** spec rule 11 says exams must keep working when AI is down. OCR and embedding work must not slow exam delivery. It also needs its own database extension. One service is the minimum; the spec's 16 modules are packages inside it, not services.
- **The knowledge graph** goes in Postgres (`knowledge_node`, `knowledge_edge`, recursive CTEs), not Neo4j.
- **Hand-off to the bank:** knowledge-service never writes bank tables. It sends finished, validated questions to catalog through an internal API that creates **draft question versions** with an `ai_provenance` record. That record holds the source chunks, models, prompt versions and validation report. Catalog's existing review and publish flow stays in charge.
- **Jobs:** a `job` table with `FOR UPDATE SKIP LOCKED` workers, retries, idempotency keys and cancel. There is no Redis or queue; Redis is added later only if caching proves necessary.
- **Files:** PDFs and other documents go into the media store through a document-kind extension (PDF/DOCX/PPTX allowed for admins only). Object storage (S3) is recommended once materials grow, but it is optional.
- **Guests:** a `guest_session` (opaque token, 2-hour expiry, rate limit) owned by assessment-service. Attempts get `owner_kind = GUEST`. Only Free Public Bank exams are allowed.

---

## 14. Conflicts and decisions needed

| # | Spec says | System has | Recommendation |
|---|---|---|---|
| **D1** | AI providers OpenAI + Gemini, "reuse existing" | No AI at all | Build one provider layer. Start with **Gemini (free tier) for generation and a different free model for validation**; paid calls stay blocked until a budget is approved. **Needs: which provider accounts and keys exist, and the monthly budget.** |
| **D2** | "No Trial Bank"; Free Public Bank links versions, no copies | `bank_trial` schema with database-level isolation, copies between banks | Rename `bank_trial` to the **Free Public Bank** in the UI and docs. Keep the schema isolation, since it is the strongest leak protection. Copies keep a `source_version_id` link, so they trace back to the main version. The Temporary AI Bank = draft versions with AI provenance. |
| **D3** | Avoid unnecessary microservices | 5 services | Add **one** `knowledge-service` (section 13) |
| **D4** | Structured, short, long, calculation questions | MCQ only | **Phase this:** MCQ-only for generation and extraction first. Other types are a later phase, as they need new marking (human or AI-assisted) |
| D5 | Super Admin, Content Reviewer roles | ADMIN only | Add `REVIEWER` (can review and approve, not publish or pay) in the bank phase |
| D6 | Guest exams without sign-in | Sign-in needed | Allow guests only on exams marked "Free public", with a set number of attempts per device and day |
| D7 | Textbook uploads | – | Confirm that the client has the right to use the textbooks they upload (license field mandatory) |

---

## 15. Database migration plan (proposed, additive only)

- **knowledge** (new database):
  - V1: `curriculum`, `material`, `material_version`, `document_section`, `chunk` (with `embedding vector(…)`, `tsvector`), `syllabus_outcome`, `approved_fact`;
  - V2: `knowledge_node`, `knowledge_edge`, `node_source`;
  - V3: `ai_provider`, `ai_model`, `ai_budget`, `ai_usage`;
  - V4: `job`, `generation_request`, `generated_question`, `validation_report`;
  - V5: `image_asset_version`, `annotation`, `annotation_revision`.
- **catalog:**
  - V4: `ai_provenance` (per question version), `source_version_id` on bank questions, `exam.public_free` flag;
  - V5: `image`–question links that pin the annotation revision.
- **assessment:** V4: `guest_session`, `attempt.owner_kind`, nullable `attempt.user_id` for guests.
- **identity:** V3: `REVIEWER` role.

No table is renamed or dropped. Every migration is tested with Testcontainers against a copy of the current schema.

---

## 16. API extension plan (follows current conventions)

- `/api/admin/ai/materials` — upload, versions, status, approve, reprocess.
- `/api/admin/ai/materials/{id}/structure` — review, rename, merge and approve chapters and topics.
- `/api/admin/ai/retrieval/search` and `/api/admin/ai/retrieval/config`.
- `/api/admin/ai/graph/nodes`, `/edges`.
- `/api/admin/ai/papers` — past-paper extraction jobs.
- `/api/admin/ai/generation-jobs` — create (with preview), progress, cancel, retry.
- `/api/admin/ai/questions` — the Temporary AI Bank: list, evidence, validation report, approve, reject, revalidate.
- `/api/admin/ai/providers`, `/models`, `/budgets`, `/usage`.
- `/api/admin/ai/images/{id}/annotations`.
- `/api/guest/sessions`, `/api/guest/exams`, `/api/guest/attempts/…` — public and rate-limited.
- `/internal/catalog/ai-drafts` — knowledge → catalog only (service token).

Every new endpoint is added to the endpoint security matrix test.

---

## 17. Implementation phases (adjusted to this codebase)

| Phase | Content | Depends on |
|---|---|---|
| 1 | This audit | – |
| 2 | Design docs (ARCHITECTURE, DATABASE_DESIGN, API_DESIGN); knowledge-service skeleton; pgvector image; job table | D1–D3 |
| 3 | Material library + document storage | 2 |
| 4 | Document processing (PDF/DOCX/PPTX text, OCR only when needed, structure → admin review) | 3 |
| 5 | Hybrid RAG + knowledge graph + AI provider layer and budgets | 4, **keys** |
| 6 | Past-paper extraction (MCQ) → import-template rows | 5 |
| 7 | AI generation + variations | 5 |
| 8 | Independent validation + disagreement handling | 7 |
| 9 | Temporary AI Bank review UI, REVIEWER role, publish to Main / Free Public | 8 |
| 10 | Guest exams | 9 (independent of AI; could go earlier) |
| 11 | Adaptive: connect weak topics to generation requests | 9 |
| 12 | Image library + annotation editor + image questions | 9 |
| 13 | Monitoring, costs, caching | all |
| 14 | Full regression + deployment | all |

**Guest exams (phase 10) do not depend on AI.** They could be built right after phase 2, if the client wants a quick user-acquisition win.

---

## 18. Risks

1. **AI cost and quota.** Free tiers have low daily limits; generating 360 variations can take days on free quotas. Mitigation: budgets, queueing, honest progress.
2. **Quality.** AI validation is not proof of correctness; human approval stays mandatory (spec 9.4, 20).
3. **Server load** on one EC2 host. Mitigation: low worker concurrency, OCR off-peak, a larger instance if needed. A larger instance means paid AWS changes, which need approval.
4. **Scope.** This spec is about as large as the original 14 phases. Each phase needs its own PR and review.
5. **Delivery.** GitHub access from this session is currently broken (403), so PRs can't be opened until GitHub is reconnected.
