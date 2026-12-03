# AI extension — database design

- **Rules:** additive changes only. No table is renamed or dropped. Each service owns its database (ADR-003), and links
  across services are UUIDs, not foreign keys.
- **Built** = exists as a Flyway migration; **planned** = designed, with the phase it lands in.

## 1. New database: `knowledge` (knowledge-service)

The login is `knowledge_svc`. On a new volume the database is created by `infra/compose/postgres-init/01-databases.sh`;
on an existing server, by `infra/scripts/add-knowledge-database.sh`.

The `vector` extension is installed by the postgres superuser, because pgvector isn't a trusted extension. The service
login can then use it.

### V1 — built (Phase 2)

`job`: the background queue.

| Column | Notes |
|---|---|
| `id` uuid PK | |
| `type` | `^[A-Z][A-Z0-9_]{1,63}$`, e.g. `DOCUMENT_PROCESSING` |
| `idempotency_key` | 1–200 chars; **unique with `type`** |
| `status` | `QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED`, `CANCELLED` |
| `payload`, `result` | jsonb |
| `progress_done`, `progress_total` | ≥ 0 |
| `attempts`, `max_attempts` | max 1–10 |
| `run_after` | retry wait |
| `locked_by`, `locked_until` | the lease; required while RUNNING |
| `cancel_requested` | |
| `last_error` | ≤ 2,000 chars |
| `created_by`, `created_at`, `started_at`, `finished_at`, `updated_at` | `finished_at` is set exactly when the status is final |

**Indexes:**

- `job_queued_idx (run_after) WHERE status='QUEUED'` (claiming);
- `job_running_lease_idx (locked_until) WHERE status='RUNNING'` (recovery);
- `job_list_idx (created_at DESC)`.

**Schema checks** (`backend/db-tests/schema_checks.sh`, section "knowledge"):

- the vector type and distance work;
- the same work can't be queued twice;
- a running job needs a lease;
- the finish time matches the status;
- the attempts cap holds.

### Planned

**Before Phase 3:** the existing media store currently accepts images only. Before materials land, decide whether
documents go into knowledge-service's own document store or into an extended catalog media store.

**V2 — Phase 3, material library:**

- `curriculum` (board, qualification, subject code, level; configurable, not hardcoded)
- `material` (title, type, curriculum, subject, level, author or publisher, edition, year, **source**, **licence**,
  status, approval)
- `material_version` (file key, sha256 hash, size, uploaded_by, processing status, errors)

**V3 — Phase 4, documents:**

- `document_section` (version, parent, heading, level, page_from, page_to; approval status, approved_by)
- `extracted_topic` (proposed chapter or topic, mapped to a catalog `module_id` / `topic_id` once approved)

**V4 — Phase 5, retrieval, graph and AI:**

- `chunk` (version, section, topic_id, page, text, `tsvector` (GIN), `embedding vector(n)` (HNSW), embedding model,
  content hash, approval)
- `syllabus_outcome`, `approved_fact`
- `knowledge_node`, `knowledge_edge` (from, to, relation type, weight), `node_source` (node → chunk / page)
- `ai_model` (provider, model, task, price per 1k tokens in and out, free flag, enabled)
- `ai_budget` (scope: month / day / job, limit_minor, currency)
- `ai_usage` (job, provider, model, task, tokens in and out, estimated cost, status, latency)

**V5 — Phases 7–8, generation and validation:**

- `generation_request` (curriculum, topic, difficulty mix, count, variations, models, evidence settings)
- `generated_question` (request, original or variation, variation number, structured draft, evidence chunk ids,
  model, prompt version)
- `validation_report` (question, validator model, prompt version, status PASS / PASS_WITH_WARNINGS / NEEDS_REVIEW /
  FAIL / INSUFFICIENT_EVIDENCE, issues, disagreement)

**V6 — Phase 12, images:** `annotation_set`, `annotation_revision` (normalised 0–1 coordinates, markers, labels).

## 2. Changes in existing databases (planned)

| Database | Migration | Change | Phase |
|---|---|---|---|
| catalog | V4 | `ai_provenance` (version_id → generated_question id, models, evidence, validation status, reviewer); `source_version_id` on both banks' `question_version`; exam flag `public_free` | 9 |
| catalog | V5 | Image-question link that pins `media_object` key + annotation revision | 12 |
| assessment | V4 | `guest_session` (token hash, expires_at, ip hash, attempts used); `attempt.owner_kind` (`STUDENT` / `GUEST`); `attempt.user_id` nullable only when `owner_kind = 'GUEST'` | 10 |
| identity | V3 | Role `REVIEWER` | 9 |

## 3. ER — knowledge database (target)

```mermaid
erDiagram
  CURRICULUM ||--o{ MATERIAL : groups
  MATERIAL ||--o{ MATERIAL_VERSION : versions
  MATERIAL_VERSION ||--o{ DOCUMENT_SECTION : contains
  DOCUMENT_SECTION ||--o{ CHUNK : split_into
  CHUNK }o--o{ KNOWLEDGE_NODE : "node_source"
  KNOWLEDGE_NODE ||--o{ KNOWLEDGE_EDGE : from
  KNOWLEDGE_NODE ||--o{ KNOWLEDGE_EDGE : to
  GENERATION_REQUEST ||--o{ GENERATED_QUESTION : produces
  GENERATED_QUESTION }o--o{ CHUNK : "evidence"
  GENERATED_QUESTION ||--o{ VALIDATION_REPORT : checked_by
  JOB ||--o{ AI_USAGE : spends
  AI_MODEL ||--o{ AI_USAGE : used
```

## 4. Backup and rollback

- The `knowledge` database is in the same PostgreSQL instance, so the existing database backups cover it.
- **Rollback of Phase 2:**
  1. Stop `knowledge-service`.
  2. If wanted, run `DROP DATABASE knowledge; DROP ROLE knowledge_svc;` as postgres.

  No existing table is touched. The pgvector image can stay: an extension that isn't installed in a database does
  nothing.
