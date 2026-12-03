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

### V2 — built (Phase 3): material library

The files themselves live in knowledge-service's own store (see ARCHITECTURE.md section 5); these tables describe
them.

| Table | Key columns | Rules |
|---|---|---|
| `curriculum` | `board`, `level`, `subject`, `subject_code`, `status`, `version` | Unique on board + level + subject + code, ignoring case and spaces |
| `material` | `curriculum_id` → curriculum, `title`, `material_type` (10 types), `author`, `publisher`, `edition`, `publication_year`, **`source`**, **`licence`**, `notes`, `status`, `approval_status`, `current_version_no`, `version` | Source and licence required (decision D5); `approval_status` starts PENDING and only Phase 4 can approve |
| `material_version` | `material_id` → material, `version_no`, `storage_key`, `original_filename`, `file_type`, `size_bytes`, `sha256`, `processing_status`, `processing_error` | Unique (material, version_no); **unique sha256** (the same file can't be in the library twice); `storage_key` must match `^[a-f0-9]{32}\.(pdf\|docx\|pptx\|png\|jpg\|webp)$`, so a key can never be a path |

- A new version becomes current and puts the material back to PENDING approval.
- Versions are never changed or deleted.
- Schema checks are in `backend/db-tests/schema_checks.sh`, section "knowledge: material library".

### V3 — built (Phase 4): reading and review

| Table | Columns | Rules |
|---|---|---|
| `material` (changed) | + `approved_by`, `approved_at`, `review_note` | APPROVED ⇔ `approved_at` set; REJECTED needs a note |
| `material_version` (changed) | + `page_count`, `text_page_count`, `ocr_page_count`, `unread_page_count`, `warnings` (jsonb array), `processing_runs`, `processed_at` | Counts not negative |
| `document_page` | `version_id`, `page_no`, `text` (≤ 200 000 chars), `char_count`, `ocr` | One row per page per version |
| `document_section` | `version_id`, `parent_id`, `position`, `level` (1 chapter, 2 topic, 3 subtopic), `title`, `original_title`, `page_from`, `page_to`, `origin` (OUTLINE / HEADING / SLIDE / MANUAL), `review_status` (PROPOSED / APPROVED / REJECTED / MERGED), `merged_into`, `reviewed_by`, `reviewed_at`, `version` | MERGED ⇔ `merged_into` set, never itself; re-reading replaces a version's rows |

Mapping approved sections to catalog modules and topics is left for a later phase (needs client confirmation).

### V4 — built (Phase 5): AI settings and search

| Table | Columns | Rules |
|---|---|---|
| `ai_model` | `provider` (OPENAI / GEMINI / COMPATIBLE), `model`, `display_name`, `for_embedding`, `for_text`, `free`, `input_price_per_mtok`, `output_price_per_mtok` (USD per million tokens), `enabled`, `notes`, `version` | One row per provider and model; used for at least one thing; prices not negative. No keys here |
| `ai_task_setting` | `task` (EMBEDDING / GENERATION / VALIDATION / EXTRACTION / IMAGE), `model_id`, `allow_same_provider`, `version` | One row per task; `allow_same_provider` only for VALIDATION |
| `ai_budget` | `scope` (MONTH / DAY / JOB), `limit_usd`, `version` | Starts at 0, which blocks every paid call; MONTH and DAY are UTC calendar periods |
| `ai_usage` | `job_id`, `task`, `model_id`, `provider`, `model`, `status` (RESERVED / SUCCEEDED / FAILED / BLOCKED / UNKNOWN), `tokens_in`, `tokens_out`, `tokens_estimated`, `cost_usd`, `latency_ms`, `error` | RESERVED, SUCCEEDED and UNKNOWN count as spent |
| `material_version` (changed) | + `chunked_at`, `chunk_count` | |
| `chunk` | `version_id`, `section_id`, `position`, `page_from`, `page_to`, `text`, `char_count`, `content_hash` (sha256), `tsv` (generated, GIN), `embedding vector(768)` (HNSW, cosine), `embedding_model_id`, `embedded_at` | One position per version; embedding ⇔ `embedded_at` |

### V5 — built (Phase 5b): knowledge graph

| Table | Columns | Rules |
|---|---|---|
| `knowledge_node` | `curriculum_id`, `kind` (CHAPTER / TOPIC / SUBTOPIC / CONCEPT), `name`, `match_key`, `description`, `status` (PROPOSED / APPROVED / REJECTED), `origin` (STRUCTURE / AI / MANUAL), `reviewed_by`, `reviewed_at`, `version` | One node per curriculum, kind and `match_key` (name without numbering, lower case) |
| `knowledge_edge` | `from_id`, `to_id`, `relation` (CONTAINS / COVERS / PREREQUISITE / RELATED), `status`, `origin`, `created_by` | One per pair and relation; never to itself; no loops (checked in code) |
| `node_source` | `node_id`, `chunk_id` | Deleted with the node or the piece |
| `syllabus_outcome` | `node_id`, `code`, `text`, `position` | |
| `approved_fact` | `node_id`, `statement`, `chunk_id` (set null when the piece is replaced), `material_id`, `page_from`, `page_to` | Always names its material and pages |
| `material_version` (changed) | + `graph_linked_at` | |

### V6 — built (Phase 6): past papers

| Table | Columns | Rules |
|---|---|---|
| `paper_extraction` | `paper_version_id`, `mark_scheme_version_id`, `method` (RULES / AI), `status` (QUEUED / RUNNING / COMPLETED / FAILED), `error`, `subject`, `module`, `source_label`, `job_id`, `warnings`, `created_by`, `finished_at`, `version` | |
| `extracted_question` | `extraction_id`, `number`, `page_from`, `page_to`, `question`, `options` (jsonb, ≤ 5), `type` (SINGLE / MULTI), `correct` (letters "B" or "A,C"), `answer_source` (MARK_SCHEME / ADMIN), `found_by` (RULES / AI / ADMIN), `needs_figure`, `topic`, `suggested_node_id`, `difficulty`, `seconds` (10–600), `warnings`, `status` (PROPOSED / APPROVED / REJECTED), `reviewed_by`, `reviewed_at`, `version` | One per number per extraction; an answer always has a source, and AI is not one |

### V7 — built (Phase 7): AI question writing (Temporary AI Bank)

| Table | Columns | Rules |
|---|---|---|
| `generation_request` | `curriculum_id`, `node_id` (knowledge-map item), `mode` (NEW / VARIATION), `seed` (jsonb), `count` (1–50), `difficulty` (SIMPLE / MEDIUM / HARD / MIXED), `subject`, `module`, `topic`, `instructions` (≤ 1000), `status` (QUEUED / RUNNING / COMPLETED / FAILED / CANCELLED), `model_id`, `model_name`, `prompt_version`, `evidence` (jsonb), `made`, `dropped`, `warnings`, `error`, `job_id`, `created_by`, `finished_at`, `version` | A seed exactly when the mode is VARIATION |
| `generated_question` | `request_id` (deleted with it), `curriculum_id`, `position`, `question`, `options` (jsonb, 4–5), `correct` (one letter A–E, the writer's proposal), `explanation`, `key_points`, `difficulty`, `evidence` (jsonb, ≥ 1: chunk, material, title, pages), `warnings`, `content_hash`, `status` (DRAFT / REJECTED), `reviewed_by`, `reviewed_at`, `review_note`, `version` | Always cites evidence; the same question never twice in a curriculum; no status that lets it reach students |

### V8 — built (Phase 8): independent answer checks

| Table | Columns | Rules |
|---|---|---|
| `validation_report` | `question_id` and `request_id` (deleted with them), `job_id`, `model_id`, `model_name`, `provider`, `writer_model`, `same_provider`, `prompt_version`, `status` (PASS / PASS_WITH_WARNINGS / NEEDS_REVIEW / FAIL / INSUFFICIENT_EVIDENCE), `proposed_answer`, `checker_answer`, `agrees`, `confidence`, `supported`, `quote`, `quote_found`, `issues`, `reasons`, `created_at` | `agrees` must equal "the two letters are the same"; a pass needs agreement; a clean pass needs the quote found. Every check is kept; the newest is the current one |
| `generated_question` (changed) | + `answer_source` (WRITER / ADMIN), `answer_decided_by`, `answer_decided_at`, `answer_note` | ADMIN exactly when a decision time is set |
| `generation_request` (changed) | + `check_status`, `check_job_id`, `check_model_name`, `check_warnings`, `check_error` | The latest checking run |

### V9 — built: exam categories as workspaces

| Table | Columns | Rules |
|---|---|---|
| `curriculum` (changed) | + `category_id` (the catalogue's exam category id, indexed; no copy of the category) | Null when not in a category |
| `category_setting` | `category_id` (key), `generation_model_id`, `validation_model_id` (set null if the model is deleted), `allow_same_provider`, `writer_instructions` (≤ 2,000), `checker_instructions` (≤ 2,000), `guidance` (≤ 20,000), `version`, `updated_by`, `updated_at` | A model left empty means the site-wide one; the two models can't be the same |

### V10 — built (Phase 9): sending to the question bank

| Table | Columns | Rules |
|---|---|---|
| `generated_question` (changed) | status + SENT; + `sent_question_id`, `sent_bank` (MAIN / TRIAL), `sent_by`, `sent_at` | SENT exactly when the question id, bank and time are set. A sent draft can't be changed here |

### V11 — built (Phase 11): writing for exam topics

| Table | Columns | Rules |
|---|---|---|
| `generation_request` (changed) | + `target_exam_id`, `target_exam_title`, `target_topic_id`, `target_topic_title` (≤ 300 each), `target_reason` (WEAK_TOPIC / LOW_SUPPLY / NO_QUESTIONS / OTHER) | All five or none. The catalogue's ids, as given by the admin page; the catalogue checks the topic when drafts are sent |

Phase 11 adds no table in assessment: Topic needs is worked out on request from `attempt`, `attempt_question` and
`response`.

### V12 — built (Phase 12): labelled diagrams

| Table | Columns | Rules |
|---|---|---|
| `image_annotation` | `id`, `material_id`, `version_no` (unique together), `latest_revision`, `approved_revision`, `approved_by`, `approved_at`, `version`, `created_by`, timestamps | The approved revision exists (1 … latest); who and when are set exactly when it is |
| `annotation_revision` | `annotation_id`, `revision_no` (key), `markers` jsonb `[{letter, x, y, text}]` (≤ 26), `alt_text` (3–300), `note` (≤ 1,000), `created_by`, `created_at` | Never updated. Letters, positions (0–1) and name lengths are checked by the service |

### V13 — built (Phase 13): monitoring and the embedding cache

| Table | Columns | Rules |
|---|---|---|
| `embedding_cache` | `model_id` (→ `ai_model`, deleted with it), `text_sha256` (32 bytes), `embedding` vector(768), `created_at`, `last_used_at` | Key (model, text hash); unused entries removed after 180 days |
| `ai_usage` | adds status `CACHED` and `saved_usd` | A CACHED row costs 0 and is always EMBEDDING; only a CACHED row has savings |

Index `job_status_finished_idx` serves the job health table.

### V14–V16 — built (whole-book test, book autopilot, book figures)

| Table | Columns | Rules |
|---|---|---|
| `document_section` | adds `skip_reason` (FRONT_BACK_MATTER, CHAPTER_EXTRAS) | Set by reading on parts that aren't teaching text (left out, REJECTED); cleared when an admin changes the section |
| `autopilot_run` | material, version, curriculum, catalogue ids (category, exam, subject), exam title, per topic, mix, public %, status, job, error | Mix adds up to 100; finished exactly when not RUNNING |
| `autopilot_topic` | run, position, book section, knowledge node, catalogue module and topic, stage, writing request ids, counts, note | Deleted with its run; stage WAITING → WRITING → CHECKING → SENDING → DONE, or SKIPPED / FAILED |
| `document_figure` (V16) | version, page, label ("4.7"), caption, storage key, PNG/JPEG, width, height | One per label per version; deleted with the version; random 32-hex storage key |
| `material_version` (V16) | adds `figures_found_at` | Figures are looked for once per version |
| `generation_request` / `generated_question` (V16) | mode `FIGURES`; `figure_id` (→ `document_figure`, set null if removed) | Picture questions made without AI |
| `autopilot_run` (V16) | adds `figures_per_topic` | 0–5 |

Catalog V7: `ai_provenance.image_figure_id`. A question's picture is either a label revision (answer decided by an
admin) or a book figure (answer confirmed by the checker or decided), never both.

## 2. Changes in existing databases

### Built (Phase 9)

| Database | Migration | Change |
|---|---|---|
| identity | V3 | Role `REVIEWER` allowed in `user_role` |
| catalog | V4 | `catalog.ai_provenance`, keyed by knowledge's draft id: `bank` (TRIAL / MAIN), `question_id` (unique per bank), `request_id`, `category_id`, `topic_name`, `curriculum`, `evidence` (≥ 1 page), writer and checker model and prompt, `check_status`, `check_reasons`, `checker_answer`, `checker_quote`, `quote_found`, `answer_source` (WRITER / ADMIN), `answer_note`, `sent_by`, `sent_at`, `reviewed_by`, `reviewed_at`, `review_note` (≤ 1,000), `needs_changes`. Rules: a WRITER answer needs PASS or PASS_WITH_WARNINGS; reviewer and time together; sent back needs a note. Moves with the question between banks |

The provenance is per question, not per version: a reviewer approves the current version, and an edit after a send
back clears `needs_changes`. Exam flag `public_free` (Phase 10) is not built yet.

### Built (Phase 10)

| Database | Migration | Change |
|---|---|---|
| catalog | V5 | `exam.guest_access` (default false); SELECT re-granted to the bank reader roles for tables added since V1, and anything on `bank_main` revoked from `catalog_trial_reader` |
| assessment | V4 | `guest_session` (`token_hash` = SHA-256, unique; `expires_at`; `attempts_used` ≤ `max_attempts`; no device data). `attempt.owner_kind` (STUDENT / GUEST) and `attempt.guest_session_id` (deleted with the visit). Rule: a GUEST attempt has a visit, its `student_id` is the visit id, and its bank is TRIAL |

Phase 12 (catalog V6): `ai_provenance.image_media_key`, `image_annotation_id`, `image_revision` — all three or
none, and only with `answer_source = ADMIN`: the stored picture and the label revision a question was made from.

`attempt.student_id` stays not null: for a guest it holds the visit id, so the existing owner checks cover guests too.

### Planned

| Database | Migration | Change | Phase |
|---|---|---|---|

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
  GENERATED_QUESTION ||--o| CATALOG_AI_PROVENANCE : "sent as (by id, other database)"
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
