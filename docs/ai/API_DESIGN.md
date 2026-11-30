# AI extension — API design

The full contract is in `contracts/openapi/knowledge-service.yaml` (checked by `redocly lint` in CI). The APIs follow
the existing conventions:

- problem+json errors with `code` and `correlationId`;
- `{ items, page }` paging with sizes 10, 25, 50 or 100;
- UUIDs;
- `If-Match` versions for edits.

## Built (Phase 2)

| Method and path | Who | What |
|---|---|---|
| `GET /api/admin/ai/jobs?status&type&page&size` | ADMIN | List jobs, newest first |
| `GET /api/admin/ai/jobs/{jobId}` | ADMIN | One job: progress, attempts, last error, result |
| `POST /api/admin/ai/jobs/{jobId}/cancel` | ADMIN | Queued → cancelled now; running → asked to stop. 409 if already finished |
| `POST /api/admin/ai/jobs/{jobId}/retry` | ADMIN | Failed or cancelled → queued again (same job). 409 otherwise |

- The gateway routes `/api/admin/ai/**` to knowledge-service.
- Students get 403, and callers without a token get 401. Every endpoint is checked by `EndpointSecurityTests`.

## Built (Phase 3): material library

| Method and path | What |
|---|---|
| `GET /api/admin/ai/curricula?includeArchived` | Curricula, sorted by board, level, subject |
| `POST /api/admin/ai/curricula` | Add one. 409 if the same board, level, subject and code exist |
| `PUT /api/admin/ai/curricula/{id}` + `If-Match` | Edit. 409 if someone else saved first |
| `POST /api/admin/ai/curricula/{id}/archive` `{archived}` | Archive or restore |
| `GET /api/admin/ai/materials?curriculumId&type&status&approval&q&page&size` | List and search |
| `POST /api/admin/ai/materials` (multipart: `details` JSON + `file`) | Add a material at version 1. 415 for a file type that isn't accepted, 409 with `duplicateOf` for a file already in the library |
| `GET /api/admin/ai/materials/{id}` | One material with every version |
| `PUT /api/admin/ai/materials/{id}` + `If-Match` | Edit details (not the file) |
| `POST /api/admin/ai/materials/{id}/versions` (multipart `file`) | New version, which becomes current |
| `POST /api/admin/ai/materials/{id}/archive` `{archived}` | Archive or restore |
| `GET /api/admin/ai/materials/{id}/versions/{n}/file` | Download, as an attachment and never cached |

## Built (Phase 4): reading and review

All under `/api/admin/ai/materials/{id}`. Every change returns the whole structure.

| Method and path | What |
|---|---|
| `GET /structure?versionNo` | Chapters and topics of the current (or given) version, counts, and what blocks approval |
| `GET /versions/{n}/pages/{p}` | One page of text as read, and whether it came from OCR |
| `PUT /sections/{sectionId}` + `If-Match` | Rename, move, change level, approve or reject. 409 if someone else saved first |
| `POST /sections` `{section, afterSectionId}` | Add a missed section (starts approved). 201 |
| `POST /sections/merge` `{targetId, sourceIds}` | Merge sections into one |
| `POST /sections/approve-proposed` | Approve every section still to review |
| `POST /reprocess` | Read the file again. 202 with the job; 409 while reading |
| `POST /approve` | Approve the material. 409 CONFLICT with `blockers` when it isn't ready |
| `POST /reject` `{note}` | Reject, with a reason (3–1000 characters) |

## Built (Phase 5): AI settings and search

| Method and path | What |
|---|---|
| `GET /api/admin/ai/providers` | Each provider: name, key set or not (never the key), base URL |
| `GET /api/admin/ai/providers/{provider}/models` | The provider's own model list. 409 without a key; 502 `AI_PROVIDER_ERROR` with the provider's reason |
| `GET/POST /api/admin/ai/models`, `PUT /api/admin/ai/models/{id}` + `If-Match` | Model registry. A paid model needs its prices |
| `GET /api/admin/ai/settings/tasks`, `PUT /api/admin/ai/settings/tasks/{task}` + `If-Match` `{modelId, allowSameProvider}` | Model per task. Validation needs a different provider from generation unless allowed |
| `GET /api/admin/ai/budgets`, `PUT /api/admin/ai/budgets/{MONTH\|DAY\|JOB}` + `If-Match` `{limitUsd}` | Limits and what was spent |
| `GET /api/admin/ai/usage?page&size` | This month's totals and every call, newest first |
| `POST /api/admin/ai/retrieval/search` `{query, curriculumId, materialId, limit}` | Test search with evidence; `mode` HYBRID or KEYWORD_ONLY with a `notice` |
| `GET /api/admin/ai/materials/{id}/index` | Pieces, embeddings, model |
| `POST /api/admin/ai/materials/{id}/index` | Index again (202). 409 unless approved |
| `POST /api/admin/ai/materials/{id}/embed` | Make missing embeddings (202). 409 without a model |
| `POST /api/admin/ai/retrieval/embed-all` | Queue embeddings for every approved material missing some (202) |

## Built (Phase 5b): knowledge graph

| Method and path | What |
|---|---|
| `GET /api/admin/ai/graph?curriculumId` | Every node and link of a curriculum, and how many wait for review |
| `POST /api/admin/ai/graph/approve-proposed?curriculumId` | Approve all proposed nodes, and links whose ends are approved |
| `POST /api/admin/ai/graph/nodes` | Add a node (approved). 409 if the name is taken |
| `GET /api/admin/ai/graph/nodes/{id}` | Node, links, evidence (up to 20 pieces), outcomes, facts |
| `PUT /api/admin/ai/graph/nodes/{id}` + `If-Match` `{name, description, status}` | Rename, approve, reject |
| `POST /api/admin/ai/graph/nodes/{id}/merge` `{sourceIds}` | Merge nodes of the same kind into this one |
| `POST /api/admin/ai/graph/edges` `{fromId, toId, relation}` | Add a link (rules and loop check) |
| `PUT /api/admin/ai/graph/edges/{id}` `{status}`, `DELETE …/edges/{id}` | Approve, reject or remove a link |
| `POST /api/admin/ai/graph/nodes/{id}/outcomes`, `DELETE …/outcomes/{id}` | Syllabus outcomes |
| `POST /api/admin/ai/graph/nodes/{id}/facts` `{statement, chunkId}`, `DELETE …/facts/{id}` | Checked facts with a citation |
| `POST /api/admin/ai/materials/{id}/concepts` | Ask the reading model for concepts (202). 409 without a reading model |
| `POST /api/admin/ai/retrieval/search` + `nodeId` | Focus search on a node; hits get `graphRank` |

## Built (Phase 6): past papers

| Method and path | What |
|---|---|
| `GET /api/admin/ai/papers` | Papers read, newest first |
| `POST /api/admin/ai/papers` `{paperMaterialId, markSchemeMaterialId, method, subject, module, sourceLabel}` | Start reading (202). 400 for the wrong material types or an unread file; 409 for method AI without a reading model |
| `GET /api/admin/ai/papers/{id}` | The extraction and its questions, each with its `problems` |
| `PUT /api/admin/ai/papers/{id}/questions/{questionId}` + `If-Match` | Fix, answer, approve, reject. 409 with `blockers` when not ready |
| `POST /api/admin/ai/papers/{id}/questions` `{number, page, question}` | Add a missed question |
| `POST /api/admin/ai/papers/{id}/approve-ready` | Approve every ready question |
| `GET /api/admin/ai/papers/{id}/export?format=xlsx\|csv` | Approved questions as the import template. 409 when none |

## Built (Phase 7): AI question writing

| Method and path | What |
|---|---|
| `GET /api/admin/ai/generation` | Writing requests, newest first |
| `POST /api/admin/ai/generation/preview` `{nodeId, mode, seed, count, difficulty, subject, module, topic, instructions}` | Model, evidence, number of calls, tokens and cost estimate, budget left, and `blockedReason`. Nothing is called |
| `POST /api/admin/ai/generation` (same body) | Start writing (202). 400 for an unknown or unapproved item; 409 with no writing model. No evidence or no budget: the job fails with the reason |
| `GET /api/admin/ai/generation/{id}` | The request and its questions |
| `PUT /api/admin/ai/generation/{id}/questions/{questionId}` + `If-Match` `{status: DRAFT\|REJECTED, note}` | Reject (a reason is required) or restore a draft |

Stop a running request with the existing `POST /api/admin/ai/jobs/{jobId}/cancel`.

## Built (Phase 8): independent answer checks

| Method and path | What |
|---|---|
| `POST /api/admin/ai/generation/{id}/check/preview` `{scope: UNCHECKED\|ALL\|QUESTION, questionId}` | Checking model, number of questions, tokens, cost estimate, budget left and `blockedReason`. Nothing is called |
| `POST /api/admin/ai/generation/{id}/check` (same body) | Start checking (202). 409 with no checking model, the writing model or its provider (unless allowed), writing or checking still running, nothing to check, or a rejected question. No budget: the job fails with the reason |
| `GET /api/admin/ai/generation/{id}/questions/{questionId}/checks` | Every check of a question, newest first |
| `PUT /api/admin/ai/generation/{id}/questions/{questionId}/answer` + `If-Match` `{correct, note}` | The admin settles the answer |

Each question in `GET /api/admin/ai/generation/{id}` carries its newest `check`, `answerSource` and `answerNote`; the
request carries its latest checking run in `check`. Stop a running check with `POST /api/admin/ai/jobs/{jobId}/cancel`.

## Built: exam categories as workspaces

| Method and path | What |
|---|---|
| `GET /api/admin/ai/categories/{categoryId}` | The category's settings (version 0 before the first save), the models writing and checking will use (`fromCategory`), and counts |
| `PUT /api/admin/ai/categories/{categoryId}/settings` + `If-Match` `{generationModelId, validationModelId, allowSameProvider, writerInstructions, checkerInstructions, guidance}` | Save. 400 when a model is unknown, off, not a text model, the same for both, or the same provider without permission |
| `GET /api/admin/ai/curricula?categoryId=` · `GET /api/admin/ai/materials?categoryId=&type=A,B` · `GET /api/admin/ai/papers?categoryId=` · `GET /api/admin/ai/generation?categoryId=` | Lists of one category (materials accept several types) |
| `POST/PUT /api/admin/ai/curricula` + `categoryId` | File a curriculum under a category (PUT replaces all fields, so send the category) |

The category itself (name, address, order, archive) is still managed in catalog-service (`/api/admin/catalog/categories`).

## Built (Phase 9): sending, review and publishing

knowledge-service (ADMIN):

| Method and path | What |
|---|---|
| `GET /api/admin/ai/question-bank/status` | Whether sending is set up (`configured`); false until the service client secret is set |
| `POST /api/admin/ai/generation/{id}/send` `{questionIds (optional), topicId, bank: MAIN\|TRIAL}` | Send ready drafts (all ready ones when no ids). Returns `sent`, `skipped` (with reasons), `stoppedBecause`. 503 when not set up or catalog is down; 400 for an unknown topic |

Each draft carries `sendBlocker` (why it can't be sent, or null), and `sentQuestionId`, `sentBank`, `sentAt` once sent.

catalog-service:

| Method and path | Who | What |
|---|---|---|
| `POST /internal/ai-drafts` | service token, scope `catalog.ai-drafts` | Create the DRAFT question and its provenance. 201, or 200 with the same question when the draft was already received. 400 when the answer wasn't confirmed or settled |
| `GET /api/review/ai-questions?state=TO_REVIEW\|NEEDS_CHANGES\|REVIEWED\|PUBLISHED\|REJECTED\|ALL&categoryId=&page=&size=` | ADMIN, REVIEWER | The review queue |
| `GET /api/review/ai-questions/{questionId}` | ADMIN, REVIEWER | The question with its options, answer, explanation, evidence and check |
| `POST /api/review/ai-questions/{questionId}/decision` `{decision: APPROVE\|SEND_BACK\|REJECT, note}` | ADMIN, REVIEWER | Approve (→ REVIEWED), send back (note required) or reject (→ ARCHIVED). 409 if it isn't waiting for review |
| `POST /api/review/ai-questions/{questionId}/publish` | ADMIN | Publish a REVIEWED question (403 for a reviewer) |

The existing `POST /api/admin/catalog/questions/{id}/transition` refuses DRAFT → PUBLISHED for an AI-written question
(409), and REVIEWED while it is sent back.

identity-service (ADMIN): `PUT` and `DELETE /api/admin/users/{id}/roles/REVIEWER` grant and remove the role.

## Built (Phase 10): guest exams

assessment-service (no sign-in; every call but the first carries `X-Guest-Token`):

| Method and path | What |
|---|---|
| `POST /api/guest/sessions` | Start a visit: `token` (returned once), `expiresAt`, `attemptsLeft`, `maxAttempts`, `maxQuestions`, `maxMinutes` |
| `GET /api/guest/session` | The visit (no token). 401 GUEST_SESSION_INVALID when unknown or removed |
| `POST /api/guest/attempts` | Start a guest attempt (same body as students). 403 GUEST_LIMIT_REACHED; 404 when the exam isn't open to guests |
| `GET /api/guest/attempts` · `GET /api/guest/attempts/{id}` · `PUT …/answers/{n}` · `POST …/submit` | As the student endpoints, for this visit's attempts only |

catalog-service: `PUT /api/admin/catalog/exams/{id}/guest-access {enabled}` (ADMIN, audited); `guestAccess` on exam
views; internal `GET /internal/guest/exams/{id}/question-pool` and `POST /internal/guest/question-versions`
(Free Public bank only). The design's `GET /api/guest/exams` wasn't needed: the catalogue's exam views carry
`guestAccess`.

## Built (Phase 11): topic needs

| Service | Method and path | What |
|---|---|---|
| assessment | `GET /api/admin/progress/exams/{examId}/topic-needs` (ADMIN) | Per topic: students (active, judged, at each level, need work, strong, answers), published questions per difficulty, and needs (kind, difficulty, count, students affected, why). 404 EXAM_UNAVAILABLE when not published |
| knowledge | `POST /api/admin/ai/generation` and `/preview` | Optional `target {examId, examTitle, topicId, topicTitle, reason}` |
| knowledge | `GET /api/admin/ai/generation?examId=` | Requests written for one exam |

## Built (Phase 12): labelled diagrams

knowledge-service (ADMIN), under `/api/admin/ai/images/{materialId}/labels`:

| Method and path | What |
|---|---|
| `GET` | The newest revision's markers, the approved revision, the history, and why it can't make questions yet |
| `PUT` (If-Match) `{markers, altText, note}` | Save a new revision |
| `POST /approve` (If-Match) `{revision}` | Approve a revision that can make questions |
| `GET /{revision}/picture.png?names=` | The picture with letters (names only for checking) |
| `GET /{revision}/questions` | The questions the labels make |
| `POST /{revision}/send` `{topicId, bank, kinds}` | Send the approved revision's questions to the question bank (`sent`, `already`) |

catalog-service: `POST /internal/ai-drafts` takes an optional `image {base64, alt, annotationId, revision}` (ADMIN
answers only); `ai_provenance.image` in the review detail.

## Built (Phase 13): monitoring and costs

| Service | Endpoint | What |
|---|---|---|
| knowledge | `GET /api/admin/ai/overview?days=` (ADMIN) | Month and day budgets with percent and warnings, savings from the cache, spending per UTC day (7–90, default 30), by task and by model, job health for the last 7 days, recent failures, work waiting |
| knowledge | `GET /api/admin/ai/usage` | Status may now be `CACHED` (free, with `savedUsd`) |

Jobs are retried with the existing `POST /api/admin/ai/jobs/{id}/retry`.

## Built: book autopilot

| Service | Endpoint | What |
|---|---|---|
| knowledge | `POST /api/admin/ai/autopilot/preview` | The plan (chapters, topics, questions), estimated writing cost and blockers; creates and calls nothing |
| knowledge | `POST /api/admin/ai/autopilot` | 202: creates the category (if new), subject, draft exam, modules and topics in the catalogue as the caller, then starts the run; 409 with `blockers` |
| knowledge | `GET /api/admin/ai/autopilot?materialId=`, `GET /api/admin/ai/autopilot/{id}`, `POST /api/admin/ai/autopilot/{id}/cancel` | Runs, one run with each topic's stage, stop |
| knowledge | `GET /api/admin/ai/materials/{id}/figures`, `GET /api/admin/ai/figures/{id}/image` | A book's figures found for picture questions, and one figure's PNG |
| catalog | `GET /api/admin/catalog/categories/{id}/deletion`, `POST …/delete` | What deleting a category removes and what stops it; delete it (name typed) |
| assessment | `GET /api/admin/progress/exam-usage?examIds=` | Attempts per exam (asked before a deletion) |
| subscription | `GET /api/admin/billing/exam-usage?examIds=&categoryId=` | Students who used or bought the exams; plans and offers with them |
| knowledge | `POST /api/admin/ai/categories/{id}/detach` | Curricula leave a deleted category; its AI settings go |
| catalog | `POST /internal/ai-drafts` (changed) | `image.figureId` for a picture question from a book figure |

## Planned

All `/api/admin/ai/**` endpoints are ADMIN only, except where REVIEWER is listed.

| Phase | Endpoints |
|---|---|
| later | `GET/PUT /api/admin/ai/retrieval/config` (search tuning), if needed |
| later | Bulk approve or publish in the review queue, if needed |

## Rules every new endpoint follows

1. It is added to that service's `EndpointSecurityTests` list. Only the guest endpoints may be public.
2. Answer keys, AI drafts and validation reports are never in a student or guest response.
3. Requests that start AI work return a job: `202` plus a job id, which the caller polls through `/api/admin/ai/jobs/{id}`.
4. Batch limits are checked on the server: at most 100 original questions × 10 variations per request.
