# Learning area — architecture and data model (Phase 1)

_Status: accepted 5 Dec 2026; Phase 2 built (see §12 for what changed while building). Decisions: [ADR-021](../adr/ADR-021-learning-content-in-a-new-content-service.md),
[ADR-022](../adr/ADR-022-knowledge-packages-and-a-prompt-store-in-knowledge-service.md). Audit:
[PHASE_0_AUDIT.md](PHASE_0_AUDIT.md). API draft: [`contracts/openapi/content-service.yaml`](../../contracts/openapi/content-service.yaml)._

The Learning area adds a **Learn** entry to the main navigation. Students go Category → Subject → Chapter →
Subtopic and study configurable learning sections there. Every name, level, section and prompt is data. The only
fixed values in code are lifecycle states and display modes, enforced by `CHECK` constraints.

## 1. Owner decisions this design follows

| # | Decision | Source |
|---|---|---|
| D1 | New `content-service` with its own `content` database | Phase 0 default, accepted |
| D2 | First chapter of each subject free to signed-in students; the rest by plans | Owner, 5 Dec |
| D3 | A subtopic can link to exam topics; Exam Practice starts a real Practice attempt | Phase 0 default |
| D4 | Leenex Labs brand (primary #0B3EFB, Figtree), not the prompt's purple | Owner, 5 Dec |
| D5 | REVIEWER or ADMIN approves; only ADMIN publishes | Phase 0 default |
| D6 | Fake AI until a provider key and a monthly budget are set | Phase 0 default |
| D7 | P02 prompts imported disabled until the P02 framework v3.0 arrives | Phase 0 default |
| D8 | **New:** existing plans get Learning scope `NONE`; an admin opts each plan in | This design (ADR-021 §4) |
| D9 | **New:** lesson progress and bookmarks live in content-service, not learning-service | This design (ADR-021 §1) |

D8 and D9 are new; the owner can change either before Phase 2.

## 2. Services and data flow

```mermaid
flowchart LR
  web[Web app: /learn, /admin/lessons] --> gw[Gateway]
  gw -->|/api/lessons/**, /api/admin/lessons/**| content[content-service]
  gw -->|/api/admin/ai/**| knowledge[knowledge-service]
  content -->|POST /internal/learning-access-decisions| sub[subscription-service]
  content -->|GET /internal/lesson-generations/id| knowledge
  knowledge -->|POST /api/admin/lessons/categories/id/tree-import, admin token| content
  content -->|reads /internal/events| catalog[catalog-service]
  catalog -->|usage check + purge before category delete| content
  content -->|POST attempts, Exam Practice link| assessment[assessment-service]
```

- **content-service** owns the tree, sections, topics, documents, versions, display settings, lesson media,
  review/publication, delivery, progress and bookmarks.
- **knowledge-service** owns knowledge packages, the prompt store and generation jobs.
- **subscription-service** answers Learning access for locked chapters.
- **catalog-service** stays the owner of categories, exams and exam topics.

Service tokens (ADR-005), new client scopes. Category deletion does not need one: catalog calls content-service with the signed-in admin's own token, like the other usage checks.

| Client | Scope | Used for |
|---|---|---|
| content-service | `billing.learning-access` | access decisions |
| content-service | `knowledge.lesson-output` | reading generation results |
| content-service | `catalog.internal` | event feed, category/exam topic reads |

## 3. content-service data model (database `content`, schema `public`, as the other single-schema services)

```mermaid
erDiagram
  category_learning ||--o{ node_type : defines
  category_learning ||--o{ learning_node : holds
  category_learning ||--o{ section_definition : "configures"
  node_type ||--o{ learning_node : "typed as"
  learning_node ||--o{ learning_node : parent
  learning_node ||--o| display_setting : "chapter layout"
  learning_node ||--o{ section_override : "subject/chapter/subtopic overrides"
  section_definition ||--o{ section_override : overridden
  learning_node ||--o{ section_topic : "subtopic holds"
  section_definition ||--o{ section_topic : "in section"
  section_topic ||--|| content_document : has
  content_document ||--o{ document_version : versions
  document_version ||--o{ version_event : "review trail"
  learning_node ||--o{ node_exam_topic : "Exam Practice link"
  section_topic ||--o{ topic_progress : "student done"
  learning_node ||--o{ bookmark : "student saved"
  media_asset }o--o{ document_version : "referenced by key"
```

Common columns everywhere: `id uuid` (UUIDv7), `created_at`, `updated_at`, `version integer` (optimistic lock), and
`created_by` / `updated_by uuid` where an admin acts. Lifecycle values are text with `CHECK` constraints.

### 3.1 Category settings and node types

**`category_learning`** — one row per catalogue category that uses Learning.

| Column | Type | Rule |
|---|---|---|
| `category_id` | uuid PK | catalogue id, no FK (ADR-003) |
| `enabled` | boolean | Learn hidden for the category when false |
| `free_chapter_count` | integer, default 1 | D2; 0 = nothing free; ≤ 50 |
| `default_display_mode` | text | `SCROLL` or `ACCORDION`, default `SCROLL` |
| `default_accordion_single_open` | boolean | default false |
| `status` | text | `ACTIVE` or `ARCHIVED` |

**`node_type`** — the levels a category's tree uses, for example Subject → Chapter → Subtopic, or Grade → Unit.

| Column | Type | Rule |
|---|---|---|
| `category_id` | uuid | FK `category_learning` |
| `key` | text | slug, unique per category |
| `name`, `plural_name` | text | shown to students ("Chapter", "Chapters") |
| `parent_type_id` | uuid null | FK `node_type`; null = top level |
| `holds_display_settings` | boolean | the "chapter" role: free rule and Scroll/Accordion apply here |
| `holds_sections` | boolean | the "subtopic" role: learning sections live here |

Database rules:

- at most one `holds_sections` type per category (partial unique index);
- one `holds_display_settings` type per category.

Service rules:

- the display-settings type is the section type or an ancestor of it;
- types form a single chain, so a level's depth is unambiguous;
- a type in use cannot be deleted.

### 3.2 The tree

**`learning_node`**

| Column | Type | Rule |
|---|---|---|
| `category_id` | uuid | FK `category_learning`, copied for filtering |
| `type_id` | uuid | FK `node_type`; must be the child type of the parent's type |
| `parent_id` | uuid null | FK `learning_node` |
| `title`, `slug`, `description` | text | slug unique among siblings |
| `position` | integer | order among siblings |
| `external_id` | text null | canonical id from a package (`C01`, `C01-S02`); unique per category when set |
| `state` | text | `DRAFT` (admins only), `PUBLISHED`, `HIDDEN`, `ARCHIVED` |
| `free_override` | boolean null | null = follow the free rule; true = always free; false = always paid |

Indexes: `(category_id, parent_id, position)` and `(category_id, external_id)`.

**`node_exam_topic`** (D3): `node_id` FK, `exam_id`, `topic_id`, both catalogue ids, no FK. Exam Practice offers the
linked topics. `ExamDeleted` events remove the rows.

### 3.3 Sections, overrides and section topics

**`section_definition`** — a category's learning sections. `category_id` null = global template.

| Column | Type | Rule |
|---|---|---|
| `category_id` | uuid null | null = global template |
| `key` | text | slug, unique per category; also the prompt-collection key (ADR-022) |
| `name`, `description`, `icon_key` | text | icon from a fixed Lucide allowlist |
| `position` | integer | default order |
| `enabled` | boolean | off = hidden everywhere in this category |
| `student_visible` | boolean | false = admin-only working section |
| `content_types` | text[] | allowed blocks, from the block allowlist (§3.5) |

- The nine defaults (Learn … Mistake Revision) are **global template rows inserted by migration V2 as data**. They
  are not in frontend code.
- Enabling Learning for a category copies the templates into category rows. The admin then renames, reorders,
  disables, deletes or adds sections. Another category can define a completely different set.

**`section_override`** — subject, chapter or subtopic overrides. Key `(node_id, section_id)`. Columns `enabled`,
`position` and `name` are all nullable: null means "inherit".

How a subtopic's sections are resolved:

1. Start from the category's definitions.
2. Walk the node's ancestors from the top down. For each field, the override on the nearest node wins.
3. Drop sections that are not enabled, or that students may not see. Sort by the effective position.

The chapter's **Learning Display Settings** screen edits section order and visibility as overrides on the chapter
node. It does not store a copy.

**`section_topic`** — topics inside one section of one subtopic, for example Learn → Core Explanation, Key Concepts.

| Column | Type | Rule |
|---|---|---|
| `node_id` | uuid | FK `learning_node`; its type must hold sections |
| `section_id` | uuid | FK `section_definition` of the same category |
| `title`, `description` | text | free text; never an enum |
| `position` | integer | order inside the section |
| `enabled`, `student_visible` | boolean | |

### 3.4 Display settings (per chapter)

**`display_setting`** — keyed by `node_id` (PK). The node's type must hold display settings.

| Column | Type | Rule |
|---|---|---|
| `mode` | text null | `SCROLL` or `ACCORDION`; null = inherit the category default |
| `accordion_single_open` | boolean null | null = inherit |
| `default_expanded_section_id` | uuid null | FK `section_definition`; Accordion only |
| `config_version` | integer | increases on every save; shown as "version n" |

- The effective setting is the chapter row, then the category default, then `SCROLL` (for older chapters with no
  row).
- **Inheritance is explicit.**
  - Saving the Display Settings screen stores real values for that chapter.
  - A chapter inherits only when the admin picks "Use category default" (stored as null), or when it was never
    configured.
  - Changing the category default shows how many chapters inherit it and asks for confirmation before saving. One
    chapter's save never touches another chapter's row.
- The setting changes presentation only. Its table has no link to documents, prompts, knowledge or versions, so
  saving it cannot change them. A test checks this.

### 3.5 Documents and versions

**`content_document`** — one per section topic (`section_topic_id` unique). It points at
`published_version_id` (null until published) and `draft_version_id` (null when there is no open draft).

**`document_version`**

| Column | Type | Rule |
|---|---|---|
| `document_id`, `number` | | unique; number increases |
| `status` | text | `DRAFT`, `IN_REVIEW`, `APPROVED`, `PUBLISHED`, `SUPERSEDED`, `ARCHIVED`, `REJECTED` |
| `body` | jsonb | TipTap document, checked against the allowlist on every write; ≤ 512 KB |
| `body_text` | text | plain text for search; generated on save |
| `base_version_id` | uuid null | the version it was edited from |
| `source_type` | text | `MANUAL`, `AI`, `IMPORT`, `MIXED` |
| `generation_request_ids` | uuid[] | knowledge-service requests whose output went in; verified over `/internal` |
| `prompt_refs` | jsonb | `[{promptId, promptVersion}]` copied from those requests |
| `model_refs` | jsonb | `[{provider, model}]` |
| `knowledge_ids` | text[] | union of cited IDs |
| `package_version` | text null | for example `CAMBRIDGE-9700@1.1` |
| `validation_status` | text | `NOT_CHECKED`, `PASSED`, `WARNINGS`, `FAILED` |
| `validation_report` | jsonb | the last checks |
| `cost_usd` | numeric(12,6) | sum over its generation requests |

Database rules:

- partial unique indexes: at most one `DRAFT` and at most one `PUBLISHED` per document;
- only `DRAFT` rows can change (trigger); every other status is frozen, which is the ADR-008 pattern;
- `validation_status = FAILED` cannot move to `IN_REVIEW` (`CHECK`, through a guard column).

Lifecycle and roles (D5):

```mermaid
stateDiagram-v2
  [*] --> DRAFT: create / edit published / insert AI output
  DRAFT --> IN_REVIEW: submit (validation not FAILED)
  IN_REVIEW --> APPROVED: approve (REVIEWER or ADMIN)
  IN_REVIEW --> DRAFT: send back with note
  IN_REVIEW --> REJECTED: reject with reason
  APPROVED --> PUBLISHED: publish (ADMIN)
  PUBLISHED --> SUPERSEDED: a newer version is published
  SUPERSEDED --> PUBLISHED: roll back (ADMIN) — the current one becomes SUPERSEDED
  PUBLISHED --> ARCHIVED: unpublish (ADMIN)
```

Every transition writes **`version_event`**: version id, action, note, actor, time, `from_status`, `to_status`.
Version comparison is a text and block diff of two `body` values, computed in the browser.

**Block allowlist** (server and editor share one list in `contracts/lesson-blocks.json`):

- headings 1–6 (heading 1 is kept for the page title, so documents use 2–6);
- paragraph, bold, italic, underline, sub/sup, code, link (`https:` and `mailto:` only), bullet and ordered lists;
- table (header row, ≤ 20 × 20, cells with inline content);
- image (`mediaKey`, `alt` required, `caption`);
- equation (LaTeX, typeset with KaTeX as in ADR-017);
- callout (`info`, `tip`, `warning`, `misconception`);
- summary block, divider;
- question:
  - MCQ or short answer;
  - the answer, hint and feedback sit in hidden child nodes that open on request;
  - the content is learning material, not exam bank content.
- download (`mediaKey` of a PDF ≤ 10 MB).

Anything else is refused with `LESSON_BODY_INVALID`. AI output is converted to these blocks and checked the same way.

### 3.6 Lesson media

**`media_asset`** (key PK)

| Column | Rule |
|---|---|
| `content_type` | PNG, JPEG, WebP or SVG (SVG is sanitised and its scripts removed), or PDF for downloads |
| `size_bytes`, `sha256` | images ≤ 5 MB, PDFs ≤ 10 MB |
| `alt_text`, `caption` | |
| `attribution`, `rights_status` | `OWNED`, `LICENSED`, `CC_BY`, `CC_BY_SA`, `CC_BY_NC_SA`, `PUBLIC_DOMAIN`, `UNKNOWN`; plus `licence_note` |
| `knowledge_ids` | text[] |
| `category_id` | |
| `review_status` | `UNCHECKED` or `CHECKED` |

- Files live in a new `contentmedia` volume, with the ADR-012 design: an index row, signed short-lived URLs, type
  checked by content, not by extension.
- Publishing a version that uses an image with `rights_status = UNKNOWN` or `review_status = UNCHECKED` is refused.
  The specification says not to assume generated diagrams are correct.

### 3.7 Student progress and bookmarks (D9)

- `topic_progress`: `student_id`, `section_topic_id`, `completed_at`, `version_number`. The version number shows
  "updated since you read it".
- `bookmark`: `student_id`, `node_id`, `section_topic_id` (null for a whole subtopic), `created_at`.
- Section and subtopic completion are computed from topic rows; nothing is stored twice.
- An outbox event `LessonTopicCompleted` (ADR-006) is published for learning-service to use later.

### 3.8 Audit and outbox

`audit_event` and `outbox_event` follow the existing services. Audited:

- settings, tree, section and display changes;
- every version transition;
- media rights changes;
- category purges.

## 4. Access rules (D2, ADR-021 §4)

To serve a subtopic, content-service checks:

1. **Visibility.** The node and all its ancestors are `PUBLISHED`, and the category has Learning `enabled`.
   Otherwise the answer is 404 (no hint that it exists).
2. **Sign-in.** Learning pages need a student token. Guests get 401.
3. **Free rule.** Take the subtopic's display-settings ancestor (its chapter). It is free if `free_override = true`,
   or if `free_override` is null and its position among the published chapters of its parent subject is less than
   `free_chapter_count`. Chapters are counted in order of `position`.
4. **Paid.** Otherwise, `POST /internal/learning-access-decisions {studentId, categoryId}` answers allowed, or not
   with a reason.
   - It is allowed when the student holds an active entitlement whose Learning scope is `ALL`, or is `CATEGORIES`
     and includes the category.
   - The call has a 2 s timeout. If it fails, the chapter stays locked (fail closed).
5. **Locked response.** Titles, the section list and topic titles only, with `access: LOCKED` and `reason`. Bodies,
   media URLs and question answers are never sent.

Admins and reviewers see every state, through `/api/admin/lessons/**` only.

subscription-service changes (migration V8):

- `plan.learning_scope` (`NONE`, `ALL`, `CATEGORIES`; default `NONE`, D8) and `plan_learning_category`;
- the same copy on `entitlement` and in `plan_snapshot`, so a plan change never alters bought access (Phase 11B
  rule);
- the Admin → Plans form gets a "Learning access" field.

## 5. knowledge-service additions (ADR-022)

### 5.1 Package registry (migration V17)

| Table | Key columns |
|---|---|
| `knowledge_package` | `id`, `category_id`, `code` (`CAMBRIDGE-9700`), `version` (`1.1`), `manifest_sha256`, `status` (`IMPORTING`, `ACTIVE`, `SUPERSEDED`, `FAILED`), `policy jsonb` (the P00 policy, verbatim), `report jsonb`, `imported_by/at`; unique `(code, version)`; one `ACTIVE` per category and code |
| `package_file` | `package_id`, `path`, `sha256`, `role` (`MASTER`, `INDEX`, `REGISTRY`, `RELATIONSHIPS`, `PREREQUISITES`, `COVERAGE`, `TERMINOLOGY`, `CONCEPT_INDEX`, `POLICY`, `SCHEMA`, `MANIFEST`, `PROMPT`, `RECORD_ONLY`), `content text` (null for `RECORD_ONLY`) |
| `package_chapter` | `package_id`, `chapter_id` (`C01`), `title`, `master_path`, `master_version`, `master_sha256` |
| `package_subtopic` | `package_id`, `subtopic_id` (`C01-S02`), `chapter_id`, `title`, `anchor`, `line`, `approval_status` |
| `knowledge_unit` | `package_id`, `knowledge_id` (`C01-S02-K003`), `chapter_id`, `subtopic_id`, `concept_title`, `qualification_level`, `classification`, `approval_status`, `verification_status`, `master_path`, `source_line`, `learning_unit_id`, `section_anchor`, `knowledge_version`, `reference_lines jsonb`, `record jsonb` (the full original record, for lossless provenance); PK `(package_id, knowledge_id)` |
| `knowledge_unit_objective` | `package_id`, `knowledge_id`, `objective_id` (`1.1.3`) |
| `knowledge_link` | `package_id`, `from_id`, `to_id`, `kind` (`WITHIN_CHAPTER`, `CROSS_CHAPTER`, `PREREQUISITE`), `mandatory`, `relation`, `approval_status`, `rationale` |
| `syllabus_coverage` | `package_id`, `objective_id`, `chapter_id`, `subtopic_ids text[]`, `knowledge_ids text[]`, `qualification_level`, `coverage_status`, `verification_status` |

**Import checks.** They mirror `verify_handover.py` and the package guide. Any failure aborts the import, and the
report lists every problem.

- Zip: ≤ 50 MB, ≤ 500 entries, no absolute paths or `..`, no symlinks; the expanded total is ≤ 100 MB.
- The registry validates against `GLOBAL_KNOWLEDGE_SCHEMA.json`.
- The counts match the registry: 19 / 67 / 391 for this package; the counts come from the files, not code.
- Every chapter master and index SHA-256 matches; every manifest output hash matches.
- Every knowledge record:
  - has an allowed approval status (from the package's own policy);
  - its `source_learning_unit_id` suffix appears on its `source_line` in its master.
- No duplicate IDs.
- Every link and prerequisite points at an existing knowledge ID in the package.
- `AUDIT_HISTORY/`, QA, issue, progress, test and developer-guide files are stored as `RECORD_ONLY`, never indexed.

**Admin flow** (Admin → Learning → *category* → Knowledge packages; see §12, Phase 3):

1. Upload the zip.
2. Read the report.
3. Optionally **Create chapters and subtopics**. This calls content-service
   `POST /api/admin/lessons/categories/{id}/tree-import` with the admin's own token. It is idempotent by
   `external_id`: existing nodes are updated in title only, never re-ordered or deleted.

### 5.2 Prompt store (migration V18)

| Table | Key columns |
|---|---|
| `prompt` | `id`, `section_key`, `key` (slug, for example `core-explanation`), `name`, `description`, `scope_level` (`GLOBAL`, `CATEGORY`, `CURRICULUM`, `QUALIFICATION`, `SUBJECT`, `CHAPTER`, `SUBTOPIC`), `category_id`, `scope_ref` (package **code**, qualification code or node id, depending on level), `enabled`, `status` (`ACTIVE`, `ARCHIVED`), `current_version_id`, `copied_from_id`, `source` (`ADMIN`, `PACKAGE`), `source_package_code` |
| `prompt_version` | `prompt_id`, `number`, `system_instruction`, `user_template`, `variables text[]`, `output_format` (`LESSON_BLOCKS`, `JSON`), `output_schema jsonb`, `model_id` (null = the category's GENERATION model), `temperature`, `max_output_tokens`, `max_output_chars`, `knowledge_scope` (`TARGET_SUBTOPIC`, `WITHIN_CHAPTER`, `CROSS_CHAPTER`, `SYLLABUS_SYNTHESIS`), `qualification_filter`, `note`, `created_by/at`; immutable |
| `prompt_brief` | `prompt_id`, `node_external_id` (`C01-S02`), `text` — the 67 P01 page prompts |

Rules:

- **Uniqueness.** `(section_key, key, scope_level, category_id, scope_ref)` is unique.
- **Precedence.** For one section and key, choose SUBTOPIC > CHAPTER > SUBJECT > QUALIFICATION > CURRICULUM >
  CATEGORY > GLOBAL. Only enabled, active prompts whose scope matches the request take part.
- **Isolation.** A CATEGORY-or-narrower prompt only applies inside its category.
- **The collection** shown for a section is the set of keys, each resolved this way.
- **Deleting.** Safe deletion is allowed only for a prompt that no generation request or document version
  references. Otherwise the admin archives it.

### 5.3 Lesson generation (migration V19)

**`lesson_generation_request`**

| Column | Rule |
|---|---|
| `id`, `batch_id` | one batch per click; one request per prompt |
| `category_id`, `node_ids` | subject, chapter and subtopic ids from content-service, checked over `/internal` |
| `section_key`, `section_topic_id` | |
| `prompt_id`, `prompt_version_id` | the resolved version, frozen at start |
| `knowledge_scope`, `qualification` | |
| `status` | `QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED_VALIDATION`, `FAILED`, `CANCELLED` |
| `output jsonb`, `validation jsonb` | |
| `retrieved_ids text[]` | |
| `evidence_chars` | |
| `tokens_in/out`, `cost_usd`, `provider`, `model` | |
| `error`, `requested_by` | |

Pipeline (the specification's 20 steps):

1. **Who and where (spec steps 1–3).** Authenticate, check the role (ADMIN; REVIEWER read-only), and validate the
   category and node chain with content-service.
2. **Which prompt (spec steps 4–5).** Resolve the prompt and its version by precedence.
3. **What evidence (spec steps 6–9).**
   - Take the category's ACTIVE package and filter knowledge units by the package policy.
   - Apply the qualification filter: for AS, drop A_LEVEL units and any link that touches one.
   - Apply the scope. TARGET_SUBTOPIC means the units of the subtopic. Wider scopes add linked units whose link and
     both ends are allowed.
   - Read the master row at `source_line` and its `reference_lines`.
   - A category with no package searches its own approved materials (ADR-018).
   - No eligible evidence means the request stops with `NO_ELIGIBLE_SOURCES`.
4. **Reuse first (spec step 10).** If the same topic already has a PUBLISHED or APPROVED version made from the same
   prompt version, the UI offers to reuse it. A new generation needs an explicit confirmation.
5. **Bounded context (spec step 11).**
   - ≤ 12 knowledge units and ≤ 12,000 evidence characters, quoted inside `<evidence id=…>` blocks;
   - the brief, the objectives and the level limits;
   - the prompt's template variables, from a whitelist only.
6. **AI call (spec steps 12–13).** Use `AiGateway.complete(GENERATION, categoryId, …)`. That applies the budget,
   model choice, usage, cost and FakeAi. Ask for JSON.
7. **Checks (spec steps 14–16).**
   - The output matches the prompt's output schema.
   - Blocks match the allowlist.
   - The text is no longer than `max_output_chars`.
   - Cited knowledge IDs ⊆ `retrieved_ids`.
   - Objective IDs ⊆ the subtopic's objectives.
   - No A_LEVEL citation in an AS request.
8. **Record and draft (spec steps 17–20).** Store the prompt, model and cost. The studio shows the output, and the
   admin chooses one of four ways to use it. content-service writes a **DRAFT** either way; publishing needs review.

| Action | Where it runs |
|---|---|
| Replace selection, Insert at cursor | in the editor, then saved |
| Append | on the server |
| New draft | on the server |

Failures:

- a provider error retries up to 2 times (job retries);
- a validation failure stores the output with `FAILED_VALIDATION`, so it can be inspected but not inserted;
- a budget block answers `AI_BUDGET_BLOCKED` as today.

## 6. API outline

Full draft: `contracts/openapi/content-service.yaml`. It is filled in phase by phase.

| Area | Endpoints (prefix) |
|---|---|
| Student catalogue | `GET /api/lessons/categories` · `GET /api/lessons/categories/{categoryId}` (subjects → chapters, free flags) · `GET /api/lessons/chapters/{id}` — public, like the exam catalogue (built) |
| Student pages | `GET /api/lessons/chapters/{id}` (subtopics + effective display setting) · `GET /api/lessons/subtopics/{id}` (sections + topic titles + access) · `GET /api/lessons/categories/{id}/access` (built, Phase 5) · `GET /api/lessons/subtopics/{id}/sections/{sectionId}` (published topic bodies; Accordion loads on expand, Scroll loads every section; built, Phase 9) |
| Student progress | `PUT/DELETE /api/lessons/topics/{id}/progress` · `GET /api/lessons/chapters/{id}/progress` · `GET/POST /api/lessons/bookmarks` · `DELETE /api/lessons/bookmarks/{id}` · `GET /api/lessons/subtopics/{id}/practice` (linked exam topics) · admin `GET/PUT /api/admin/lessons/nodes/{id}/exam-topics` · `GET /internal/events` (built, Phase 10) |
| Admin settings | `GET /api/admin/lessons/categories` · `GET/PUT …/categories/{id}/settings` · `GET/PUT …/categories/{id}/levels` (the whole list at once) · `GET …/usage` · `POST …/purge` (built) · `GET/POST …/categories/{id}/sections` · `PUT …/sections/order` · `POST …/sections/defaults` · `PUT/DELETE /api/admin/lessons/sections/{id}` (built, Phase 4) |
| Admin tree | `GET …/categories/{id}/tree` · `POST …/categories/{id}/nodes` · `PUT/DELETE /api/admin/lessons/nodes/{id}` · `POST …/nodes/{id}/move` (built) · `GET /api/admin/lessons/nodes/{id}/sections` · `PUT /api/admin/lessons/nodes/{id}/section-overrides` (built, Phase 4) · `GET/PUT/DELETE /api/admin/lessons/nodes/{id}/display` (DELETE = back to inherit) · `GET /api/admin/lessons/nodes/{id}/preview` (built, Phase 5) |
| Admin topics and documents | `GET/POST /api/admin/lessons/nodes/{id}/topics` · `POST …/topics/copy` · `PUT/DELETE /api/admin/lessons/topics/{id}` · `POST …/topics/{id}/move` (built, Phase 4) · `GET /api/admin/lessons/topics/{id}/document` · `POST /api/admin/lessons/topics/{id}/draft` · `GET /api/admin/lessons/nodes/{id}/documents` · `PUT/DELETE /api/admin/lessons/documents/{id}/draft` (If-Match) · `GET …/documents/{id}/versions/{n}` (built, Phase 7) · `POST /api/admin/lessons/topics/{id}/generated` (built, Phase 8) · `POST /api/admin/lessons/documents/{id}/submit` (If-Match) · `POST …/versions/{n}/publish\|rollback` · `POST …/documents/{id}/unpublish` · `GET /api/admin/lessons/nodes/{id}/sections/{sectionId}/preview` · review (ADMIN or REVIEWER): `GET /api/review/lessons/queue` · `GET …/documents/{id}/versions/{n}` · `POST …/versions/{n}/approve\|send-back\|reject` (built, Phase 9) |
| Admin media | `GET/POST /api/admin/lessons/categories/{id}/media` · `GET/PUT/DELETE /api/admin/lessons/media/{key}` · `GET /api/lessons/media/{key}?expires=…&sig=…` (built, Phase 7) |
| Review | `GET /api/admin/lessons/review-queue` (REVIEWER, ADMIN) |
| knowledge-service | `/api/admin/ai/packages[/{id}[/activate\|/tree-import\|/subtopics/{s}/knowledge]]` · `/api/admin/ai/categories/{c}/knowledge/{k}` · `/api/admin/ai/prompt-variables` · `/api/admin/ai/prompts[/resolve\|/{id}[/versions[/{v}]\|/rollback\|/archive\|/restore\|/copy\|/briefs[/{externalId}]\|/preview]]` · `POST /api/admin/ai/packages/{id}/prompts` (built, Phase 6) · `POST /api/admin/ai/lesson-generations[/plan]` · `GET /api/admin/ai/lesson-generations?topicId=` · `GET …/lesson-generations/{id}[/prompt]` · `POST …/{id}/cancel` (built, Phase 8) |
| Internal | `POST /internal/learning-access-decisions` (subscription) · `GET /internal/lesson-generations/{id}` (knowledge) · `GET /internal/lessons/nodes/{id}/chain` · `GET /internal/lessons/category-usage/{id}` · `POST /internal/lessons/categories/{id}/purge` (content) |

Errors use the shared Problem type. New codes:

- `LESSON_LOCKED`
- `LESSON_BODY_INVALID`
- `LESSON_VALIDATION_FAILED`
- `NODE_TYPE_MISMATCH`
- `DISPLAY_NOT_ON_CHAPTER`
- `MEDIA_RIGHTS_UNCHECKED`
- `PACKAGE_INVALID`
- `PACKAGE_VERSION_CONFLICT`
- `PROMPT_SCOPE_INVALID`
- `NO_ELIGIBLE_SOURCES`

## 7. Web app

**Student**

- Navbar: Dashboard, Exams, **Learn**, Plans. Learn shows only when `GET /api/lessons/categories` returns at least
  one category.
- Routes:

| Route | Shows |
|---|---|
| `/learn` | categories |
| `/learn/:category` | subjects and chapters, with Free and locked badges |
| `/learn/:category/:chapterId` | subtopics with completion |
| `/learn/:category/:chapterId/:subtopicId` | the learning page |

- There is no nine-card grid anywhere.
- **Scroll.** Sections run vertically, each with a heading and separators. Desktop has a sticky section index; mobile
  has a horizontal chip bar. Progress comes from topic completion. Sections load in order as they come near the
  screen.
- **Accordion.**
  - Headings are `<button aria-expanded aria-controls>`; Enter and Space toggle; Up and Down move between headings.
  - Several sections can be open at once, or one at a time if configured.
  - The default expanded section is honoured.
  - A section's content loads on its first expand.
- Previous and next topic or subtopic navigation, and bookmarks. Locked chapters show titles with a lock and a link
  to the plans, never blurred bodies.

**Admin** (Admin → Learning)

- category settings and node types;
- the tree builder (drag to reorder, with keyboard alternatives);
- sections;
- per-chapter Learning Display Settings: mode cards that preview Scroll and Accordion, section order and visibility,
  accordion behaviour, default section, Save / Reset, an unsaved-changes guard, and Preview as a student;
- topics;
- the Content Studio, a three-panel layout:
  - left: the tree;
  - centre: the TipTap editor, with tables, images, links, callouts, equations and questions;
  - right: prompts, generation, knowledge refs, validation, versions and publish.

  Panels fold on tablets and phones. Autosave runs after 3 s idle with If-Match. Draft recovery comes from the server
  draft plus an in-memory copy;
- the review queue;
- the media library.

New web dependencies (Phase 7): `@tiptap/extension-table` (+ row, cell, header), `@tiptap/extension-link`, all on the
same major version as the TipTap packages in use.

## 8. Migration plan

| Phase | Service | Migration | Adds |
|---|---|---|---|
| 2 | content (new) | V1 | `category_learning`, `node_type`, `learning_node`, `audit_event` (built) |
| 2 | — | infra | `infra/scripts/add-content-database.sh`, compose service, gateway route, CI image, db-tests runner entry, identity client `content-service` |
| 3 | knowledge | V17 | package tables (§5.1) |
| 4 | content | V2 | `section_definition` (+ the nine global template rows), `section_override`, `section_topic` |
| 5 | content | V3 | `display_setting` |
| 5 | subscription | V8 | plan and entitlement Learning scope (§4) |
| 6 | knowledge | V18 | prompt tables (§5.2) |
| 7 | content | V4 | `content_document`, `document_version`, `version_event`, `media_asset` (+ volume `contentmedia`) |
| 8 | knowledge | V19 | `lesson_generation_request` |
| 9 | content | V5 | allowed version moves, one version in progress (built) |
| 10 | content | V6 | `topic_progress`, `bookmark`, `linked_exam`, `node_exam_topic`, `feed_cursor`, `processed_event`, `outbox_event` (built) |

Every migration only adds. Each has a db-tests check:

- constraints;
- the one-draft and one-published indexes;
- the frozen-version trigger;
- grants to the service login.

Numbers are reserved per phase; if a phase splits, the numbers move but stay in order.

## 9. Backward compatibility

- **Existing tables.** No existing table changes, except subscription `plan` and `entitlement`. They gain columns with
  defaults (`NONE`), so current plans and bought access behave exactly as before.
- **Existing routes.** No route, event or contract changes. New events are added to feeds; consumers ignore types
  they do not know.
- **Exams.** Exams, guests, payments and AI work run without content-service. The catalog category-delete flow treats
  an unreachable content-service like the other services: 503 with Retry-After, nothing deleted.
- **Older chapters.** A chapter with no display setting renders Scroll. A category with no Learning row is simply not
  in Learn.
- **Deployment.** Upgrades follow the existing pattern (`DEPLOYMENT_*.md` per phase plus one upgrade script). Nothing
  needs manual SQL.

## 10. Test plan (mapped to the specification)

| Area | Tests | Phase |
|---|---|---|
| Categories | create, edit, disable, node types; a second category with Grade → Unit; others unchanged | 2 |
| Knowledge | valid import; re-import is a no-op; bad schema; duplicate ID; dangling link; wrong hash; zip slip; version conflict; rollback by reactivation; category isolation | 3 |
| Sections | different sets per category; reorder; disable hides from students; overrides at three levels; multiple topics | 4 |
| Display | Scroll renders every enabled section; Accordion expand and collapse; multi- and single-open; default expanded; per-chapter independence; persistence after reload; keyboard (Testing Library + Playwright); axe WCAG 2.2; 375 / 768 / 1280 px | 5 |
| Display isolation | saving a display setting leaves document versions, prompt versions, knowledge IDs and publication state unchanged (row hashes before and after) | 5 |
| Access | first chapter free; chapter 2 locked without entitlement, open with an `ALL` or matching `CATEGORIES` plan; expired entitlement locked; subscription down → locked; no body in a locked response | 5 |
| Prompts | CRUD; several per section; precedence at each level; category isolation; copy never edits the parent; version rollback; safe delete refused when referenced | 6 |
| Studio | create, edit, autosave, reload, If-Match conflict, block allowlist (XSS cases), version history, rollback, media insert | 7 |
| Generation | authorised; REVIEWER and student refused; correct-category retrieval; no cross-category leak (two packages); AS filter; schema failure → FAILED_VALIDATION; provider failure and retry; budget block; prompt version and cost recorded; independent jobs per prompt | 8 |
| Publication | a draft is invisible to students; a reviewer cannot publish; the previous version is kept; rollback; FAILED validation cannot be submitted; unchecked media blocks publish | 9 |
| Media and progress | upload type checks; rights metadata; signed URLs; progress persists; references stay valid after a new version | 10 |
| Pilot | C01-S01…S04 end to end with P01 and P02 (P02 needs the framework); tool and local dry run built in Phase 11, see PILOT_C01.md | 11 |
| Multi-category | a test category with another tree and sections; no Cambridge leakage | 13 |

## 11. Open items

- The P02 master framework and roadmap v3.0 are missing. P02 prompts stay disabled (D7).
- There is no provider key or budget. Generation is tested with the fake AI only (D6).
- The Cambridge syllabus PDF is stored as a link, not a file. Licence permission is needed for a paid site.
- D8 (plans opt in to Learning) and D9 (progress in content-service) need the owner's confirmation.

## 12. Changes made while building

**Phase 2 (content-service)**

- **Levels.** They are saved as one ordered list (`PUT …/levels`), not as individual node-type records. The deepest
  level always holds the sections. Once the tree has items only names can change, so no item can end up on the wrong
  level.
- **Category deletion.** catalog asks with the admin's own token (`GET …/usage`, `POST …/purge`), as it does with
  assessment, subscription and knowledge. There is no `content.category-admin` scope.
- **Public catalogue.**
  - `/api/lessons/categories/{categoryId}` and `/api/lessons/chapters/{id}` are public, like the exam catalogue, so the
    Learn link and chapter lists work for visitors.
  - Lesson content (Phase 5) still needs a student sign-in.
  - The web app resolves category slugs through the catalogue's public category list.
- **Moved tables.** `node_exam_topic` and `outbox_event` move to the phase that first uses them (V5), so V1 holds no
  unused tables.
- **Free flag.** It is computed and returned for chapters now (`free`). Locking paid chapters waits for lesson
  content (Phase 5).

**Phase 3 (knowledge packages)**

- **Synchronous import.** A package is checked and stored in one request (the Cambridge package takes a few
  seconds), not as a background job. There are no `IMPORTING` or `FAILED` rows: a package that fails a check is not
  stored at all, and the 400 problem carries the full report. `status` is only `ACTIVE` or `SUPERSEDED`.
- **Upload limit.** The upload is at most 50 MB; inside the zip, at most 500 entries, 20 MB per file and 100 MB in all.
- **Tree import.** knowledge-service calls content-service's admin endpoint
  `POST /api/admin/lessons/categories/{id}/tree-import` with the admin's own token, the same way catalog asks other
  services before deleting a category. There is no `content.tree-import` scope and no internal route. Chapters go on
  the chapter level under the item the admin chooses (for example the "Biology" subject); subtopics go under their
  chapter.
- **Where the screens are.** The package card sits in Admin → Learning → *category*, next to the levels and the tree,
  rather than in Admin → Categories.
- **Record lookup.** `GET /api/admin/ai/categories/{c}/knowledge/{k}` reads only the category's active package and
  returns the line of the chapter master the record points at, with its links in both directions. No other
  category's package is ever searched.
- **Table changes.** `knowledge_unit.reference_lines` is not stored separately (it stays in `record`).
  `knowledge_link` keeps a `link_id` (for prerequisites, `from>to`) and the full original record.

**Phase 4 (sections and section topics)**

- **Same-category keys.** `section_override` and `section_topic` carry `category_id`, with composite foreign keys to
  `learning_node (id, category_id)` and `section_definition (id, category_id)`. The database itself refuses a section
  or topic from another category.
- **Templates.** Setting up Learning copies the nine templates into the category. V2 does the same for categories set
  up before it. `POST …/sections/defaults` adds back any default the category is missing, so a deleted default can be
  restored. Templates are edited only by migration for now.
- **Keys.** A section's key is fixed once created, because it names the section's prompts (Phase 6).
- **Deleting.** A section with topics can't be deleted (turn it off instead); its overrides go with it. Deleting a
  tree item removes its overrides and topics, since nothing is written in topics yet (Phase 7 adds a rule once they
  hold documents).
- **Overrides.** They are saved as the whole list for one item. Values equal to what the item inherits are not stored,
  so the item keeps following later changes above it. They are edited from the tree (**Sections** on any item). The
  chapter Display Settings screen (Phase 5) will edit the same overrides on the chapter.
- **Topics.** Each subtopic has an admin page: `/admin/learning/{category}/items/{id}`. `POST …/topics/copy` copies
  one subtopic's topics to others on the same level (for example the rest of its chapter), skipping titles already in
  the section. Without it, setting up 67 subtopics would mean typing the same topics 67 times.
- **Block list.** `contracts/lesson-blocks.json` is created now, because sections already choose from it. A test keeps
  the file, `SectionCatalog` and the database check equal.
- **Student pages.** No student endpoint changes yet; the subtopic page with its sections arrives with the display
  settings (Phase 5).

**Phase 5 (display settings, the student page and paid chapters)**

- **Who may ask.** content-service has its own identity client, `content-service`, with scope
  `billing.learning-access` and secret `CONTENT_SERVICE_CLIENT_SECRET`. Without the secret every paid chapter stays
  locked (reason `UNAVAILABLE`), as when subscription-service doesn't answer within 2 s.
- **Decision.** `POST /internal/learning-access-decisions {studentId, categoryId}` answers `{allowed, reason, until}`.
  The reason is `NO_PLAN` (no active entitlement) or `PLAN_EXCLUDES_LEARNING` (a plan without this category's
  lessons). content-service asks only for chapters outside the free rule, and on every page; nothing is cached.
- **Manual grants.** Admin → Access → "Give Premium" now has "Also open every paid chapter in Learn", on by default,
  because a manual grant already covers every exam. Entitlements made before V8 keep `NONE` (D8).
- **Which plans.** A plan always covers exams; Learning is an addition to it (`NONE`, `ALL` or `CATEGORIES`). There is
  no lessons-only plan yet. Pricing shows "Every lesson in Learn" or "Lessons in n categories".
- **Category access.** `GET /api/lessons/categories/{id}/access` (signed in) lets the category and chapter pages mark
  paid chapters "With a plan" only for students whose plan doesn't open them.
- **Locked page.** `access: LOCKED` sends section names and topic titles only; topic descriptions are left out too.
  The page explains why and links to Plans, or says the plan couldn't be checked.
- **Topic bodies.** Each topic shows "The lesson for this topic is being written" until documents arrive (Phase 7),
  rather than invented text.
- **Display Settings.** The page is `/admin/learning/{category}/chapters/{id}/display`, linked as **Layout** on chapter
  rows. It has mode cards, accordion choices, the section open at first, the chapter's sections (the same overrides as
  the tree's dialog), Save, Reset, an unsaved-changes guard and Preview. Changing the category default asks first,
  saying how many chapters follow it (`inheritingChapters`).
- **Section open at first.** Accordion only. It must be a section students see in the chapter when saved, and it is
  dropped (back to the first section) if that section is later hidden or deleted (`ON DELETE SET NULL`).
- **Preview.** `GET /api/admin/lessons/nodes/{id}/preview` builds the same page from every item of any state, with no
  access check, shown at `/admin/learning/{category}/items/{id}/preview`.
- **Student routes.** `/learn/{category}/chapters/{chapter}/subtopics/{subtopic}` (the design's shorter
  `/learn/:category/:chapter/:subtopic` would clash with the existing chapter route). Previous and next run through
  every published subtopic of the category in reading order, across chapters.

**Phase 6 (the prompt store)**

- **Package reference.** A CURRICULUM prompt's `scope_ref` is the package **code** (`cambridge-biology-9700`), not a
  package id, so it keeps applying when a new version of the package is activated. It matches the category's active
  package.
- **Columns, not `params`.** Temperature and max output tokens are columns with database checks, and `variables` is a
  `text[]` of the whitelisted names the texts use.
- **History.** knowledge-service has no audit table. The immutable versions (with `created_by`, `created_at` and an
  optional note) are the prompt's history; settings changes record `updated_by`. A database trigger refuses any update
  to a version.
- **Variables.** The whitelist is `subject_title`, `chapter_id`, `chapter_title`, `subtopic_id`, `subtopic_title`,
  `section_name`, `topic_title`, `topic_description`, `qualification`, `brief`, `objectives`, `level_limits` and
  `evidence`. Unknown `{{names}}` are refused on save. Rendering is plain substitution, with no expressions, and values
  are never rendered again, so a value containing `{{…}}` stays text.
- **Briefs.** Briefs are editable and not versioned: they are per-subtopic data used through `{{brief}}`, and they may
  not contain `{{`. The generation request (Phase 8) records the brief text it used.
- **Turning on.** A prompt can be turned on only when it is active and its current version has a system instruction.
  An archived prompt is always off.
- **Customise.** Customise copies the current version and the briefs to a strictly narrower scope in the same
  category, and records `copied_from_id`. The original is never edited.
- **Checks against content.** The section must exist in the category, and a SUBJECT, CHAPTER or SUBTOPIC scope must
  point at an item of that level. Both are asked of content-service with the admin's own token, so the checks follow
  content-service's rules.
- **Deleting.** Nothing references prompts yet, so any prompt can be deleted for now. Phases 7–8 add the references
  (generation requests and document versions) that turn delete into archive-only.
- **Package import.** `POST /api/admin/ai/packages/{id}/prompts` reads the package's own files and is safe to repeat:
  a new version is added only where the text changed.
  - **P01** becomes one CATEGORY prompt (`learn` / `learn-page`). Its shared prompt is the system instruction,
    unchanged. The user template asks for the subtopic with `{{subtopic_id}}`, `{{brief}}`, `{{objectives}}`,
    `{{level_limits}}` and `{{evidence}}`. The 67 `### Cxx-Syy · Title` blocks become briefs.
  - The shared prompt's request for "student preview + JSON + editorial note" is imported as written. Phase 8 adds
    the lesson-block output contract that the generator actually enforces.
  - **P02:** each file becomes a SUBTOPIC prompt (`memory-booster` / `memory-booster-page`) with no system
    instruction, so it is **off** until the P02 master framework v3.0 is supplied (decision D7). Files whose subtopic
    isn't in the lesson tree yet are listed as skipped; import the tree first.
- **Preview.** It renders a version for one subtopic with the values known now (titles, ids, brief, objectives from the
  active package, level limits). `{{evidence}}` and the section topic are shown as placeholders; they are filled at
  generation (Phase 8).
- **Screens.**
  - `/admin/learning/{category}/prompts?section=key` shows each section's prompts grouped by key, and "Which prompt
    applies" for a subtopic and qualification.
  - `/admin/learning/{category}/prompts/{id}` has settings, versions with "Use version n", the new-version editor,
    briefs, preview, Customise, Archive and Delete.
  - Links reach them from the category page, from each section row, and through "Import prompts" on the package
    card.

**Phase 7 (documents, drafts, the Content Studio and lesson media)**

- **Scope.** Phase 7 opens, saves and discards drafts. Submitting, review, publishing and the students' topic bodies
  are Phase 9, so students still see "being written". V4 already holds every state and its rules, so Phase 9 adds no
  reshaping.
- **Body.**
  - A body is a TipTap document. content-service (`LessonBody`) checks it node by node and **rebuilds** it from what
    passes, so unknown attributes are dropped rather than stored.
  - Each block must be one the topic's section allows. Paragraphs inside lists, tables, callouts and summaries need
    no permission of their own.
  - Limits: 512 KB, 20,000 nodes, nesting depth 12, tables ≤ 20 × 20 with text cells and no merged cells.
  - Node names are TipTap's (`bulletList`, `horizontalRule`, …), mapped to the allowlist keys.
- **Questions.** A question is one atom node whose attributes hold the kind, prompt, options, answer, hint and
  feedback; the design said hidden child nodes. It is simpler to check and edit, and students will still open the
  answer on request.
- **Equations.** Equations are blocks only. Inline formulas aren't in the allowlist.
- **Errors.** A refused body answers `VALIDATION_FAILED` with `bodyProblems` (`[{path, message}]`); a stale If-Match
  answers `CONFLICT` with `currentEditVersion`. The planned codes `LESSON_BODY_INVALID` and `MEDIA_RIGHTS_UNCHECKED`
  aren't separate codes: the shared Problem codes with details cover them, as packages did in Phase 3.
- **Validation report.** Saved bodies are `PASSED` or `WARNINGS`: an empty lesson, or media whose rights are unknown
  or that isn't checked. A draft copied from a version that no longer fits its section (its blocks changed) is
  opened as `FAILED` with the reasons, to be fixed.
- **Autosave.** Saves come 3 s after the last change (or on "Save now"), with If-Match on `edit_version`. The latest
  body stays in memory until the server has it:
  - after a conflict the admin chooses **Keep mine** (save again with the current version) or **Load theirs**;
  - after a network failure it retries every 10 s;
  - leaving with unsaved changes asks first.
  Autosaves aren't audited one by one; `updated_by` and `updated_at` record the last.
- **Version numbers** are never reused, not even a discarded draft's: the next number also counts `version_event`.
  `version_event` is append-only. When a draft is discarded its event stays, with `version_id` cleared.
- **Frozen versions.** A trigger refuses content changes to any version that has left DRAFT, and refuses deleting it.
  Only the category purge deletes such versions, by setting `content.purge` for its transaction. Deleting a topic or
  item is refused while it holds such versions; a draft-only topic goes with its draft.
- **Media.**
  - Accepted: PNG, JPEG or WebP images (≤ 5 MB, ≤ 4096 px a side), re-encoded as PNG or JPEG; PDFs (≤ 10 MB).
  - **SVG isn't accepted yet.** Sanitising SVG safely needs a vetted library; it can follow when a diagram needs it.
  - PDFs that announce JavaScript, launch actions, embedded files, rich media or XFA are refused. Objects in
    compressed streams aren't inspected, so PDFs are also served only as attachments with nosniff and a sandboxing
    CSP.
  - Files belong to a category, and a body may use only its category's files of the right kind.
  - `media_keys` on each version tells which files are in use; a file in use can't be deleted. Files are removed
    after the transaction commits, including by the category purge.
  - Marking an image checked needs alt text. Rights and check changes are audited.
- **Signing key.** `CONTENT_MEDIA_SIGNING_KEY` is optional: without it a key is made at start-up. Links last minutes,
  so a restart only interrupts links already on screen. Files live in the new `contentmedia` volume.
- **Studio.**
  - `/admin/learning/{category}/studio?node=…&topic=…`. Left: the tree, the chosen subtopic's topics and their draft
    and published state. Centre: the editor, whose schema and toolbar hold only the section's blocks, so pasted
    content can't bring others in. Right: checks, versions and history, and the subtopic's approved knowledge
    records (read only, from the active package).
  - Prompts and generation arrive in the right-hand panel in Phase 8.
  - The media library is `/admin/learning/{category}/media`. Topics pages have **Write** on each topic, and the
    category page links to the studio and media.
- **Web dependencies.** `@tiptap/extension-table`, `-subscript`, `-superscript` and `-list` (3.31.2, the same as the
  other TipTap packages). Link and underline come with the starter kit.

**Phase 8 (AI lesson generation, drafts only)**

- **Who reads what.**
  - knowledge-service reads the topic (title, section blocks, versions) and the tree from content-service with the
    admin's own token, as in Phases 3 and 6.
  - content-service confirms a generation by reading it back from knowledge-service, also with the admin's token
    (`GET /api/admin/ai/lesson-generations/{id}`). The planned `/internal` route and `knowledge.lesson-output` scope
    weren't needed, so there is no new identity client or secret. Only an admin who may see a request can use its
    output.
- **Frozen at start.** A request stores the prompt version, the evidence ids, the subtopic's objective ids, the
  section's blocks, and the rendered system and user texts (`GET …/{id}/prompt` shows them). The job only makes the AI
  call and runs the checks, so it needs no content-service call and can be repeated exactly.
- **Evidence.**
  - Only the category's own ACTIVE package that holds the subtopic is read. Every unit of an active package already
    passed its package policy on import.
  - TARGET_SUBTOPIC uses the subtopic's records. WITHIN_CHAPTER adds within-chapter links and prerequisites in the
    same chapter. CROSS_CHAPTER adds those of any chapter. SYLLABUS_SYNTHESIS also follows a second link. Mandatory
    prerequisites come first.
  - AS drops A Level records and every link that touches one.
  - Each record is quoted as its master row plus up to four of its `chapter_reference_lines`, in
    `<evidence id title level objectives>` blocks. Text that would close a block is neutralised.
  - At most 12 records and 12,000 characters.
  - The evidence is always given: when a prompt's texts don't use `{{evidence}}`, it is appended to the user text.
- **No package, no generation.** A category without an eligible package is blocked ("No eligible approved
  knowledge"). Searching a category's own approved materials (ADR-018) for lessons isn't built yet; there is never a
  fallback to another category.
- **Output contract.** For LESSON_BLOCKS prompts the platform appends an output section to the system instruction.
  The model replies `{blocks, citations, objectives}` in simple JSON blocks, which are easier to write correctly
  than editor JSON:
  - kinds: heading 2–4, paragraph, list, table, equation, callout, summary, divider, question;
  - inline text may use `**bold**`, `*italic*` and `` `code` ``;
  - AI never writes images, downloads or links, which need people.
  knowledge-service checks the reply and converts it to TipTap blocks. content-service checks it again (LessonBody)
  when it goes into a draft.
  The P01 shared prompt's own request for "student preview + JSON + editorial note" is overridden by this contract.
- **Checks.** A reply fails (`FAILED_VALIDATION`) when:
  - it isn't one JSON object, or a block is malformed or not allowed by the section;
  - its text is longer than `max_output_chars` (default 30,000);
  - it cites nothing, cites an id not in the evidence, or cites an A Level record in an AS request;
  - it claims an objective that isn't the subtopic's.
  The reply is kept as `raw` for inspection and can't be inserted. JSON-format prompts are checked against their
  schema; their output can be read but not inserted into a lesson.
- **Failures.** A retryable provider error is retried (3 attempts in all). A budget block or an unconfigured model
  fails at once with the gateway's message. The plan shows those problems before anything starts.
- **Reuse first.** Starting is refused (409 with `reuse`) when an APPROVED or PUBLISHED version of the topic came
  from a request with the same prompt version, until the admin confirms. content-service's version headers now carry
  `generationRequestIds` for this.
- **Using output.** In the studio:
  - Insert at cursor and Replace selection run in the editor; the next save sends `generationRequestIds`.
  - Add to end of draft (`APPEND`, with the edit version) and Start a draft with it (`NEW_DRAFT`) run on the server.
  Either way the draft records the request ids, prompt references, models, cited knowledge ids, `package@version`
  and summed cost, each request once. `LESSON_AI_OUTPUT_USED` is audited.
- **Source type.** `AI` means AI output not yet edited. Any later save by a person, or combining AI output with
  existing text, makes it `MIXED`. Publishing still needs review (Phase 9).
- **Prompts in use.** A prompt with generation requests can't be deleted (archive instead). The database refuses it
  too.

**Phase 9 (review and publication)**

- **Moves.** DRAFT → IN_REVIEW (submit) → APPROVED (approve) → PUBLISHED (publish); IN_REVIEW → DRAFT (send back)
  or REJECTED (reject, final); PUBLISHED → SUPERSEDED when a newer one is published, or ARCHIVED (unpublish);
  SUPERSEDED or ARCHIVED → PUBLISHED (roll back, or publish again). content-service V5 has a trigger that refuses
  every other move, so a skipped review fails in the database too.
- **One version in progress.** A document has at most one DRAFT, IN_REVIEW or APPROVED version (V5 unique index).
  A new draft waits until the version in review is published, sent back or rejected; the studio says which.
- **Who.** Submitting, publishing, rolling back and unpublishing are ADMIN (`/api/admin/**`). Approving, sending back
  and rejecting are ADMIN or REVIEWER (`/api/review/**`, the platform rule the AI question review already uses). The
  gateway routes `/api/review/lessons/**` to content-service, ahead of catalog's `/api/review/**`. An admin may
  review a version they wrote; with one administrator (D5) there is nobody else. Each event records who acted.
- **Submit** takes the draft's edit version (If-Match), so what goes to review is what the admin last saw, and checks
  the draft again: a body with errors, or an empty one, stays a draft (400 with `checks`). Warnings go along.
- **Notes.** Sending back and rejecting need a note, and so does unpublishing; approving and publishing may have one.
  Notes are kept on the version events (2,000 characters). A draft that came back shows the reviewer's note.
- **Publishing and media.** Publishing (and rolling back) is refused with PUBLISH_BLOCKED and `mediaProblems` while a
  file the version uses has unknown rights, isn't checked, or is gone. Warnings let a draft reach review; they stop
  it reaching students.
- **Audit.** Every move is a `version_event` and an audit record (`LESSON_SUBMITTED`, `LESSON_APPROVED`, …).
- **Students** read a section's published lessons from `GET /api/lessons/subtopics/{id}/sections/{sectionId}` with the
  page's access rule (403 SUBSCRIPTION_REQUIRED with `reason` when locked; nothing of the lessons is sent). Topics
  for admins only are left out. Files come with their signed links and only what students need (no rights, review
  or knowledge fields). The web draws the body without the editor: only the allowlisted blocks, links only for https
  and mailto, KaTeX for equations, and practice questions whose answers open on request (learning material, not exam
  bank content; nothing is recorded). Lesson headings sit two levels below the section heading.
- **Preview.** The admin preview reads `…/sections/{sectionId}/preview`: the newest version of each topic in any state
  (draft first, then in review or approved, then published), labelled when it isn't published.
- **Review screens.** `/review/lessons` lists versions to review and approved ones waiting; `/review/lessons/{document}/{n}`
  shows the lesson, a block-by-block comparison with the published version computed in the browser, where AI
  output came from, and the history. The studio shows the version in review or approved (read only, with Publish),
  Unpublish on a published lesson, and Put back on replaced and archived versions.

**Phase 10 (progress, bookmarks, Exam Practice, media rule)**

- **Migration number.** Phase 9 used V5, so these tables are V6. `section_topic` gains unique `(id, category_id)` and
  `(id, node_id)` so progress and bookmarks can't cross categories and a bookmark's topic is always on its page (and
  follows a moved topic, `ON UPDATE CASCADE`).
- **Progress (D9).** `PUT /api/lessons/topics/{id}/progress` records the published version read, only for a topic the
  student may read now (same access rule as the page) that has a published lesson. Marking again after a newer version
  records the newer one; the web shows "Updated since you read it" when the lesson's version is higher. Page and
  chapter counts are computed from topic rows over the sections students see, never stored. `DELETE` clears it.
- **Event.** Each change publishes `LessonTopicCompleted` {studentId, categoryId, nodeId, nodeExternalId, topicId,
  sectionKey, versionNumber, completedAt, examTopicIds} to content's own outbox, read from `GET /internal/events`
  (service tokens only, ADR-006). No consumer yet; learning-service can use it later.
- **Bookmarks.** A page or a topic on it; saving again returns the same one; at most 500 per student; locked pages may
  be saved (titles only). The list leaves out pages and topics students can no longer see, but keeps the rows.
- **Exam Practice (D3).** Admins link a subtopic to topics of exams in the same catalogue category (Topics page →
  Exam practice). content checks the exam and topics with catalog-service using the admin's own token and copies the
  titles into `linked_exam` and `node_exam_topic`. Students see published exams only, with a link to the exam's
  Practice start with those topics chosen (`?topics=`), or to the exam page when Practice is off.
- **Kept current from the catalogue feed.** content-service reads catalog-service's `GET /internal/events` with its
  own token. The identity client `content-service` now also has scope `catalog.internal` (no new secret). Exam
  events update linked exams only when newer (`as_of`); `ExamDeleted`, or an exam moving to another category, removes
  its links. Without the secret the feed isn't read and links keep the titles they had.
- **Media.** A file shown by a published lesson can't be set to unknown rights or unchecked (409); unpublish first.
  The other media rules (types, rights, signed links, references kept across versions) were built in Phases 7 and 9.
- **Purge.** A category purge also removes its `linked_exam` rows; progress, bookmarks and links go with the tree.

**Phase 11 (pilot, C01-S01…S04)**

- **Tool.** `tools/learning-pilot/pilot.py` (standard-library Python, admin token from the environment) runs the pilot
  against a server: `prepare` sets up what is missing, writes each Learn topic with AI and sends it for review;
  `verify` reads the lessons as a student and tries progress and saving; `report` prints each topic's state. It never
  approves or publishes. `local/run_local.sh` runs the same steps against the two services from their jars with
  stand-ins for identity, catalogue, billing and the model; only there does `review_local.py` play the people.
- **Output contract.** It now overrides the prompt's own instructions about files, deliverables and format (P01 asks
  for files the model doesn't have and for a preview, a JSON copy and a note), and accepts an optional
  `editorialNote` (≤ 4,000 characters) for the reviewer. The note is stored in the generation output and copied into
  the draft version's `prompt_refs` entry when the output is used; it is shown in Write with AI and Review lessons and
  never enters the lesson body. No migration.
- **Results** of the local dry run, the findings and what the real pilot needs are in `docs/learning/PILOT_C01.md`.

**Phase 12 (production readiness)**

- **Multi-category isolation.** `CategoryIsolationTests` runs a second category (Module › Lesson, its own Reading
  section) beside a Cambridge-style one and checks that sections, topics, media, the review queue, student pages,
  saved lessons and purging never cross between them. No code change was needed.
- **Rate limit.** The gateway limits a student's lesson writes (mark done or not done, save, remove a saved lesson) to
  60 a minute together (`lesson-progress`, per user).
- **Accessibility.** The e2e axe audit now covers the Learn pages (catalogue, category, chapter, subtopic, saved
  lessons), the Learning admin screens, the Content Studio and lesson review, with a published lesson and a version
  in review made through the API.
- **Documents.** `SECURITY_REVIEW.md` (each control with its code and test, and the open items) and `RELEASE.md` (the
  single upgrade from no Learning to Phase 12, secrets, smoke checks, rollback).
