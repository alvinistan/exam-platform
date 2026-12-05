# AI extension — architecture

- **Status:** Phase 14 (all phases built), plus exam categories as workspaces and the book autopilot. **Built** means it exists in code; **planned** means it is designed here and built in the phase shown.
- Decisions: ADR-018 (knowledge-service), ADR-019 (AI providers and budgets), ADR-020 (Free Public bank).

## 1. Decisions from the client (29 Nov 2026)

| # | Question | Answer |
|---|---|---|
| D1 | AI providers | OpenAI, Gemini and others, **switchable later** → one provider layer, chosen in settings (ADR-019). No budget was given, so **paid calls stay blocked** (budget 0) until an admin sets one. |
| D2 | Trial bank vs Free Public bank | Agreed: the trial bank becomes the Free Public bank (ADR-020) |
| D3 | One new service | Agreed: `knowledge-service` (ADR-018) |
| D4 | Question types | Agreed: MCQ (single and multi) first; other types later |
| D5 | Textbooks | Admins upload the textbooks. Every upload must have a source and licence field. |

## 2. Where everything runs

```mermaid
flowchart LR
  subgraph exam path - unchanged, works without AI
    W[web app] --> G[gateway]
    G --> CA[catalog-service]
    G --> A[assessment-service]
    G --> S[subscription-service]
    G --> I[identity-service]
  end
  G -- /api/admin/ai/** --> K[knowledge-service]
  G -- /api/review/** --> CA
  K -- checked drafts + provenance, /internal/ai-drafts (Phase 9) --> CA
  K -- service token --> I
  K --> KDB[(knowledge DB + pgvector)]
  K -. HTTPS, budgeted (Phase 5) .-> P[AI providers: OpenAI, Gemini, others]
  K --> M[(media store: documents and images)]
```

- The exam path doesn't call knowledge-service at all.
- If knowledge-service is down, only the admin AI screens are affected.

## 3. Modules inside knowledge-service

Each module is a Java package, not a separate service.

| Module (spec section) | Package | Phase | Status |
|---|---|---|---|
| Background jobs (17) | `jobs` | 2 | **Built**: queue, worker, retries, cancel, lease recovery, admin API |
| Material library (4) | `materials` | 3 | **Built**: curricula, uploads checked by content, versions, duplicates refused, archive, download, admin screens |
| Document processing (5) | `documents` | 4 | **Built**: PDF, Word, PowerPoint and image reading; Tesseract OCR only for pages without a text layer; chapters and topics proposed for review; material approval |
| AI providers, budgets, usage (16) | `ai` | 5 | **Built**: OpenAI, Gemini and OpenAI-compatible adapters; model registry with prices; model per task; monthly, daily and per-job budgets checked before every call; every call recorded |
| Hybrid retrieval (6) | `retrieval` | 5 | **Built**: chunks of approved material by section and page; embeddings (768, pgvector HNSW); keyword + meaning search fused by rank; evidence with every result |
| Knowledge graph (6) | `graph` | 5b | **Built**: chapters and topics from approved materials (no AI), AI-suggested concepts kept only when the text contains them and approved by an admin, prerequisites, syllabus outcomes, checked facts with citations; search can focus on a topic |
| Past-paper extraction (7) | `papers` | 6 | **Built**: MCQs read by rules (optional AI for missed pages), answers from the mark scheme, topic suggested from textbooks, admin review, download as the **existing import template** |
| Generation and variations (8) | `generation` | 7 | **Built**: MCQs for one approved knowledge-map item, written only from evidence in approved material, cost checked first; automatic rule checks; drafts kept in the Temporary AI Bank |
| Independent validation (9) | `validation` | 8 | **Built**: a second model, not the writer and from another provider unless allowed, answers each draft blind from the pages it cites; fixed rules give PASS / PASS_WITH_WARNINGS / NEEDS_REVIEW / FAIL / INSUFFICIENT_EVIDENCE; admins settle disagreements; every check kept |
| Exam categories as workspaces | `categories` | — | **Built**: each catalogue exam category (Cambridge, Edexcel, local, school …) groups its curricula, books, papers, images and AI writing; its own writing and checking models (else site-wide), notes for the AI, guidance for admins |
| Sending to the question bank | `bank` | 9 | **Built**: checked (or admin-settled) drafts sent to the Main or Free Public bank as DRAFT questions with their provenance; a service token from identity-service; sending twice is harmless |
| Image labels (13) | `images` | 12 | **Built**: letters on a diagram's parts with names, revisions and approval; questions made from the labels without AI, sent with the letters-only picture |

Work done in other services:

- **catalog-service:** the AI provenance for each sent question, the review queue for people, and the rule that an
  AI-written question can't be published until a person has reviewed it (**built**, Phase 9).
- **identity-service:** the REVIEWER role and the `knowledge-service` client for service tokens (**built**, Phase 9).
- **assessment-service:** guest visits and guest attempts (**built**, Phase 10).
- **Adaptive levels:** the existing per-topic levels, connected to generation requests (**built**, Phase 11).

## 4. The job queue (built in Phase 2)

Every long task (processing a book, embedding chunks, generating 360 variations, validating them) is a **job**.

```mermaid
stateDiagram-v2
  [*] --> QUEUED: enqueue (type + idempotency key)
  QUEUED --> RUNNING: worker claims (SKIP LOCKED, lease)
  RUNNING --> SUCCEEDED: handler returns
  RUNNING --> QUEUED: error, attempts left (wait base x 2^n)
  RUNNING --> FAILED: permanent error, no handler, or attempts used up
  RUNNING --> CANCELLED: cancel requested, handler stops
  QUEUED --> CANCELLED: admin cancels
  RUNNING --> QUEUED: worker died, lease expired
  FAILED --> QUEUED: admin retries (same row)
  CANCELLED --> QUEUED: admin retries (same row)
```

- **No duplicate work.** `(type, idempotency_key)` is unique. Asking again returns the same job, and a retry re-runs
  the same row.
- **No double running.** Claiming uses `FOR UPDATE SKIP LOCKED`. A worker can only save results while it holds the
  lease, so a worker that was too slow can't overwrite a newer run.
- **Gentle on the server.** At most `KNOWLEDGE_JOBS_CONCURRENCY` jobs run at once (default 2). Handlers report
  progress, which also renews their 10-minute lease.
- **Safe errors.** Admins see a short message (at most 2,000 characters), never a stack trace or a provider key.

## 5. Where uploaded files live (Phase 3)

- knowledge-service keeps its own files: the `knowledgematerials` Docker volume, mounted at `/data/materials`.
  They are not in catalog's media store: that store serves question images to students, and textbooks must never
  be reachable from there.
- Each file is named by a random key, never by its uploaded name.
- Uploads are streamed to disk, so a 400 MB book doesn't use 400 MB of memory (tested with a 1,475-page, 401 MB textbook).
- A file is recognised by its content: PDF, DOCX, PPTX, PNG, JPEG or WebP. A renamed `.exe` is refused.
- The same file (same SHA-256) can't be in the library twice. The database enforces this too.
- **Back up this volume with the database.** The database rows point at these files.
- **Virus scan (Phase 4):** each upload can be sent to ClamAV before it is stored. It is **off by default**; turn it
  on with `KNOWLEDGE_VIRUS_SCAN_ENABLED=true` once a ClamAV container runs. When it is on and ClamAV doesn't answer,
  the upload is refused rather than stored unscanned.

## 5a. Reading documents (Phase 4)

- Every new file or version queues a `DOCUMENT_PROCESSING` job. One job per version and run, so asking twice does
  nothing extra.
- **PDF** (PDFBox): text per page, and the bookmarks as the first guess at chapters and topics. Pages with no text
  layer are rendered at 300 dpi and read by **Tesseract** (a separate program, with a time limit per page).
- **Word** (POI): Heading 1–3 styles. **PowerPoint**: one section per slide title. **Images**: OCR.
- When there are no bookmarks or styles, headings like "Chapter 3" or "2.1 Enzymes" are looked for in the text.
- What's found is only **proposed**. An admin approves, renames, moves, merges or rejects each section, then
  approves the material. Only approved material will be used in later phases.
- Password-protected, damaged or too-long files fail at once with a plain reason; other failures retry.
- Re-reading, a new version or any change to the structure takes the approval away again.
- Approved chapters and topics stay in the library for now. Turning them into catalog topics is a later step,
  once confirmed with the client.

## 5b. AI calls and search (Phase 5)

- **One gateway for every AI call** (`AiGateway`). It uses the model chosen for the task, never another one. For a
  model that isn't free it estimates the cost (about 4 characters per token, and the full output allowance), checks
  the monthly, daily and per-job limits, and reserves the estimate before sending, under a database lock, so two
  workers can't both spend the last of a budget. Afterwards it records the real tokens and cost. Stopped calls are
  recorded as BLOCKED with the reason.
- **Budgets start at $0**, so only models marked free can be used until an admin sets a budget. A free model that
  runs out of quota makes the job wait and retry; it never moves to a paid model.
- **Keys** come only from environment variables (`OPENAI_API_KEY`, `GEMINI_API_KEY`, `AI_COMPATIBLE_*`). Gemini's key
  goes in a header, never in a URL. Error messages never include keys or the text sent.
- **Indexing** (no AI): approving a material queues an `INDEXING` job that splits the current file's pages into
  pieces of about 1,200 characters, inside one approved chapter or topic each, with 200 characters of overlap.
- **Embeddings**: if an embedding model is chosen, an `EMBEDDING` job follows. Each piece is sent with its material
  and chapter name for context. Pieces whose text didn't change keep their embedding when indexed again.
- **Search**: PostgreSQL full-text search and pgvector cosine search, merged by reciprocal rank fusion (k = 60).
  Only the current file of approved, active materials is searched. Without an embedding model, or when the budget
  stops the question's embedding, it uses keywords only and says why.

## 5c. The knowledge graph (Phase 5b)

- **Nodes** are the chapters, topics, subtopics and concepts of one curriculum. A heading's numbering is ignored when
  matching, so "Chapter 1 Cells" in one book and "Unit 1: Cells" in another become one node with evidence from both.
- **Links:** CONTAINS (chapter → topic → subtopic), COVERS (topic → concept), PREREQUISITE (learn first) and RELATED.
  CONTAINS and PREREQUISITE can't form a loop (checked with a recursive query when a link is added or approved).
- **Evidence:** each node is linked to the search pieces that teach it. Indexing a material again replaces its pieces;
  a `GRAPH_BUILD` job (no AI) runs after every indexing and links them again.
- **AI suggestions** (`GRAPH_CONCEPTS`, started by an admin, uses the reading model and the budget): the material is
  quoted as data under fixed instructions, the reply must be JSON in a fixed shape, and a concept is kept only if its
  name appears word for word in the piece. Suggestions are PROPOSED until an admin approves them.
- **Syllabus outcomes** and **checked facts** are entered by admins. A fact must cite a piece of approved material of
  the same curriculum; the material and pages are kept even if the piece is replaced later.
- **Search focus:** with a node chosen, the pieces of that node, of what it contains, and of its approved prerequisites,
  related nodes and concepts form a third ranked list in the rank fusion. Only APPROVED nodes and links are used.

## 5d. Past papers (Phase 6)

- **Input:** a PAST_PAPER or MODEL_PAPER from the material library (read in Phase 4), and optionally its MARK_SCHEME
  from the same curriculum.
- **Rules first (free):** questions numbered in order (1., 1), Q1, or "1 Which…" after the previous question's
  options), options A–E or (1)–(5) on their own lines or on one line. Numbers out of sequence stay part of the text.
  Questions that mention a diagram, or have empty options, are flagged "needs a figure".
- **AI only where the rules failed** (method AI, reading model, budget-checked): only pages with a missing question
  number or a question with fewer than four options are sent. A question the AI returns is kept only if its text and
  every option appear in the page text. The AI is never asked for, and never gives, the correct answer.
- **Answers** come only from the mark scheme ("1 B", "1. (2)", "Q4 - D"; digits mean options A–E) or from an admin.
  The database refuses an answer whose source is AI.
- **Topics** are suggested by keyword search over the curriculum's approved textbooks, notes and syllabuses (never
  other papers), through the knowledge graph. The admin confirms or types the exam's topic name.
- **Hand-off:** approved questions download as the existing import template (CSV with BOM, or Excel). knowledge-service
  never writes the question bank: the admin imports the file, and questions arrive as drafts. A shared sample in
  `contracts/fixtures/` is written byte for byte by knowledge-service tests and imported with no errors by
  catalog-service tests, so the two can't drift apart.

## 5e. AI question writing (Phase 7)

- **Input:** one APPROVED knowledge-map item, NEW questions or VARIATIONs of a seed question, count 1–50, a
  difficulty (or mixed), and an optional note.
- **Evidence:** pieces of live, APPROVED textbooks, notes and syllabuses linked to the item and everything it contains
  (up to 8 pieces, 8,000 characters), plus its syllabus outcomes and checked facts. Past papers and mark schemes are
  never used. With no evidence, nothing is written.
- **Cost check first:** the preview names the model, the evidence, the most calls the job can make (5 questions per
  call, plus 2 retries), the tokens and a cost estimate against the month, day and job budgets. Nothing is called.
  The gateway checks the budget again before every call.
- **Fixed prompt** (`generate-mcq-v2`; v2 adds the category note): the evidence, seed, category note and admin note
  are quoted as data, and their closing tags
  are neutralised, so text in a textbook can't give the model new orders. The note can't change the rules.
- **Rule checks** (no AI) drop a question with: no text, not 4 filled options, two options the same, an invalid answer
  letter, no explanation, "all/none of the above", a need for a picture, no cited evidence, or a copy of the seed.
  The same question twice in a curriculum is dropped by the database. Warnings (kept, shown to the admin): few of
  the answer's words in the cited evidence; a difficulty other than the one asked.
- **Result:** drafts in the **Temporary AI Bank** (`generated_question`). The answer is only the writer's proposal; the
  database has no status that would let it reach students. Phase 8 checks it independently with a different model,
  and Phase 9 sends reviewed questions to the question bank.
- **Failure:** no budget or a permanent provider error stops the job (failed if nothing was written, otherwise
  completed with "Stopped early"). Temporary errors are retried by the job queue. An admin can stop a running job.

## 5f. Independent answer checks (Phase 8)

- **Who checks:** the model chosen for **Checking questions** (task VALIDATION). It must not be the model that wrote
  the questions, and must come from a different provider unless AI settings allow the same provider (the report
  records that). The admin starts checking after a cost check; nothing runs by itself.
- **Blind:** one call per question. The checker sees the question, its options and the live pages the question cites
  (same approved, current teaching material). It is never shown the writer's answer or explanation, so agreeing is
  real agreement. If the cited pages were re-indexed or removed, no call is made and the result is
  INSUFFICIENT_EVIDENCE.
- **Fixed prompt** (`check-mcq-v2`; v2 adds the category note), question, pages and category note quoted as data. The checker returns its answer, whether the
  pages prove it, a quote, its confidence, and problems by code.
- **Rules, not AI, decide** (`Verdict`):
  1. serious problem (more than one correct option, no correct option, a factual error) → FAIL;
  2. no answer → INSUFFICIENT_EVIDENCE;
  3. a different answer → NEEDS_REVIEW;
  4. same answer but the pages don't prove it → INSUFFICIENT_EVIDENCE;
  5. same answer with remarks (quote not found word for word in the pages, low confidence, a minor problem, or a
     warning from the writing checks) → PASS_WITH_WARNINGS;
  6. otherwise PASS.

  Agreement is worked out by comparing the letters; the database refuses a pass without agreement, and a clean pass
  without the quote found.
- **Disagreements:** an admin decides the answer (the writer's, the checker's or another option). The question then
  records the answer as the admin's. Checking again keeps the history.
- **Not proof:** a pass means two independent models agree on what the pages say. A person still reviews every
  question before it reaches students (Phase 9).

## 5g. Exam categories as workspaces

- **One list of categories.** The categories are the catalogue's exam categories (the ones students browse), created
  in Admin → Categories. Nothing about a category is hard-coded; Cambridge, Edexcel, Local Examinations and School
  Examinations are just data. knowledge-service keeps the category **id** only: `curriculum.category_id` and
  `category_setting.category_id`. It never copies the category or writes the catalogue.
- **What belongs to a category:** its curricula, and so every material filed under them (books, notes, syllabuses,
  past papers, mark schemes, images), the past papers read from them, and the AI writing requests and drafts for
  their topics. Lists take a `categoryId` filter. Moving a curriculum moves all of that with it.
- **AI models per category:** a category may choose its own writing and checking models. `AiStore.choice(task,
  category)` returns the category's model, else the site-wide one; the gateway, the writing and checking jobs and
  their cost checks all use it. The independence rule is unchanged: the checker can't be the writer's model, nor its
  provider unless allowed (the permission goes with whoever chose the checking model). Budgets stay site-wide.
  Reading past papers, concepts and embeddings keep the site-wide models.
- **Notes for the AI:** the category's writer and checker notes are quoted into the prompts inside `<guidance>` as
  preferences, after the fixed rules, with their closing tags neutralised. Guidance for admins is shown on the
  workspace only and never sent to AI.
- **Web:** Admin → Categories → Open shows the workspace: Overview, Curricula, Books and notes, Past papers, Image
  library, AI writing, AI and instructions.

## 5h. Human review and publishing (Phase 9)

- **Sending (knowledge-service, `bank`):** an admin sends drafts from a writing request to one exam topic and a bank:
  **Main** or **Free Public** (the trial bank, ADR-020). Only DRAFT drafts whose newest check is PASS or
  PASS_WITH_WARNINGS, or whose answer an admin settled, can go (`sendBlocker` says why not). Each goes by
  `POST /internal/ai-drafts` with a client-credentials token (scope `catalog.ai-drafts`). The draft is then marked
  SENT with the question it became; it can't be changed, rejected or sent again here. If catalog is down, the rest
  waits and the admin can send again; catalog answers 200 for a draft it already has, so nothing is made twice.
- **Arrival (catalog-service):** an ordinary DRAFT question, tagged "ai written", plus a row in
  `catalog.ai_provenance`: topic, curriculum, cited pages, writer and checker models and prompts, check result,
  checker's answer and quote, and who settled the answer. The database refuses a row whose answer was neither
  confirmed by the check nor settled by an admin.
- **Review (people):** `/api/review/ai-questions` for ADMIN or REVIEWER. The reviewer sees the question next to its
  evidence and check, and chooses **Approve** (→ REVIEWED), **Send back** (a note is required; an admin must edit the
  question first) or **Reject** (→ ARCHIVED). Every decision is audited.
- **Publishing:** ADMIN only, and only from REVIEWED. `QuestionService.transition` refuses DRAFT → PUBLISHED for an
  AI-written question, and refuses REVIEWED while it is sent back, so the existing question screens can't skip review.
  Publishing then follows the normal rules (version frozen, students see it in exams).
- **Roles:** REVIEWER is granted by an admin on the Users page. A reviewer can only use the review screens; they
  can't edit, publish or open other admin pages.

## 5i. Guest exams (Phase 10)

Guest exams don't use AI; they are here because the AI specification asked for them, and they serve the Free
Public bank that AI questions can be published to.

- **Who:** people who haven't signed in, only on published exams an administrator **opened to guests**
  (`catalog.exam.guest_access`, Admin → exam setup → step 5).
- **Which questions:** only the exam's **Free Public bank** questions (`bank_trial`, ADR-020). catalog serves them on
  `/internal/guest/…` after `SET LOCAL ROLE catalog_trial_reader`, a database role that cannot read `bank_main`
  (ADR-009). A bug in the guest path still can't return a paid question.
- **Visits (assessment-service):** `POST /api/guest/sessions` returns a random 256-bit token once; only its SHA-256 hash
  is stored (`guest_session`). Nothing about the device or address is kept. The browser sends the token as
  `X-Guest-Token`. A visit can start attempts for 2 hours, 3 attempts, up to 20 questions or 30 minutes each (all
  settings). The attempt is counted against the visit in the same transaction as its insert, so a refused start
  isn't counted. Visits and their attempts are deleted 7 days after they began.
- **Attempts:** the normal exam flow (same picker, timing, scoring, results). A guest attempt has `owner_kind =
  GUEST`, `bank = TRIAL`, and its owner id is the visit id (the database checks all three together), so every
  existing "your own attempts only" check applies. Guest attempts never call subscription-service and never touch a
  student's free attempts or progress.
- **Limits per address:** the gateway allows 10 new visits then 2 a minute, and 20 guest starts then 5 a minute, per
  address.
- **Web:** "Try it free, no sign-in" on the exam page; `/try/:slug/:mode` and `/try/attempts/:id` reuse the student
  start page, players and results, with a sign-in invitation on the result.

## 5j. Topic needs: adaptive learning feeds AI writing (Phase 11)

- **assessment-service** works out, for one published exam, which topics need questions:
  `GET /api/admin/progress/exams/{id}/topic-needs` (ADMIN). It replays each student's answers per topic with the
  students' own level rules (`TopicLevels`, ADR-016) and counts the published Main-bank questions per difficulty
  from the catalogue pool. Only counts are returned, never a student. Guests never count.
- **Rules (`TopicNeeds`, deterministic, no AI):**
  - NO_QUESTIONS: no published questions → write a mixed first set of 10.
  - WEAK_TOPIC: at least 3 students judged (5+ answers), and 30% or more of them below 50% recently → Easy questions
    with explanations of the wrong options.
  - LOW_SUPPLY: students at a level, but fewer than 20 published questions of that level's main difficulty
    (Easy / Medium / Hard) → the difference, rounded up to 5, at most 30.
- **knowledge-service** remembers the exam topic a writing request is for (`generation_request.target_*`); the Send
  dialog suggests it first.
- **Web:** Admin → Topic needs. "Write questions" opens AI writing with the exam's category curricula, the
  knowledge-map topic of the same name, difficulty, count and a note. Everything after that is the normal
  check → send → review → publish flow; nothing skips a person.

## 5k. Labelled diagrams and image questions (Phase 12)

- **Labels (knowledge-service, `images`):** an administrator opens an IMAGE material of the library (Admin →
  Categories → Image library → Label) and puts letters A–Z on its parts, each at a position given as a share of the
  width and height, with the part's name. Every save is a new, unchanging revision (`annotation_revision`); one is
  approved (`image_annotation.approved_revision`). Labels belong to one version of the image.
- **Questions without AI (`ImageLabels`):** an approved revision with at least 4 named parts, all named differently,
  makes two questions per part: "which letter shows the …?" (Easy, letters as options) and "what is the part labelled
  …?" (Medium, names as options). The other options are the next three labels in letter order. The answer is the
  administrator's label, so it is certain; ids are derived from the labels, so sending twice makes nothing twice.
- **The picture (`LabelPicture`, Java2D):** letters in white discs drawn on the image, at most 1,600 px. Students
  get the letters only; names are drawn only for the administrator's check. The description for screen readers may
  not name a labelled part.
- **Sending:** through the Phase 9 route (`POST /internal/ai-drafts`) with the picture (base64) and
  `answerSource = ADMIN`. catalog cleans and stores the picture like an upload (`media_object`), sets it as the stem
  image, tags the question "image labels", and pins the picture and label revision in `ai_provenance` (catalog V6).
  A person reviews it in the review queue; an administrator publishes it.
- **Not built:** AI-written questions about pictures (needs a vision model, the IMAGE task, and keys).

## 5l. Monitoring and costs (Phase 13)

- **Admin → AI overview** (`monitor`, `GET /api/admin/ai/overview`): spending this month and today against the
  budgets, with a warning at 80% and a stop warning at 100%; spending per UTC day (7–90 days); calls, failures,
  blocked calls, tokens, cost and average time by task and by model; background job health for the last 7 days
  (waiting, running, stuck, failed, with "Try again"); recent failures; and work waiting for a person (materials to
  approve, drafts to check, decide or send, labels to approve). Read-only, worked out from `ai_usage` and `job` on
  each request; the page refreshes every minute.
- **Embedding cache (`EmbeddingCache`, knowledge V13):** the search vector of a piece of text is kept per model,
  keyed by the SHA-256 of the text. A new edition of a book that repeats most chapters pays only for the changed
  text. A hit is recorded in `ai_usage` as `CACHED`, costs $0, and records what it would have cost (`saved_usd`).
  Only search vectors are cached: writing and answer checks are never reused, since each request must be fresh.
- **Cleanup (`UsageSweeper`, daily):** usage records older than 400 days and cache entries unused for 180 days are
  deleted. Budgets only count the current month and day, so this never changes a budget.
- **Not built:** alerts by email or chat (the warnings are on the page), and per-administrator spending.

## 5m. Testing and deployment (Phase 14)

- **Whole-stack tests:** `e2e/tests/05-ai-content.spec.ts` runs the AI layer from textbook to guest practice on the
  Docker stack, with `e2e/fake-ai` (OpenAI API, free) as both providers. The fake writes fill-in-the-word questions
  from the evidence and checks them from the evidence, so grounding, blind checking, sending and review run as with a
  real provider.
- **Plain http to self-hosted models:** provider addresses must use https, except this machine and the host names in
  `KNOWLEDGE_AI_ALLOW_HTTP_HOSTS` (empty by default), for a model on the server's own Docker network.
- **Deployment:** `infra/scripts/upgrade-ai.sh` and `docs/ai/DEPLOYMENT_AI.md` take a pre-AI server to everything in
  one go; `infra/scripts/smoke-check.sh` checks a site from outside.
- **Whole-book test** (`BOOK_TEST_BIOLOGY_2E.md`): uploads up to 500 MB; reading leaves out parts that aren't teaching
  text (`SectionRoles`, knowledge V14) and their pages aren't indexed; a service that can't be reached gives 503.

## 5n. Book autopilot

- **One start, a whole exam** (`autopilot` package, knowledge V15, `/api/admin/ai/autopilot`): from an approved,
  indexed book, the catalogue side (category if new, subject, draft exam, a module per approved chapter, a topic per
  approved chapter part; "Introduction" isn't a topic) is created through catalog-service's normal admin endpoints
  **with the admin's own token, during the request** (never stored), so the catalogue's own rules and audit apply.
- Then the `AUTOPILOT` job moves each topic along: writing (one request per difficulty of the mix) → independent answer
  checks → sending the ready drafts, a share to the Free Public bank and the rest to the Main bank. Three topics at a
  time. The job waits by going back to the queue (`ContinueLater`), which doesn't use up attempts.
- Unchanged rules: budgets, the writer/checker independence, duplicate refusal, and **a person reviews every
  question**; the exam stays a draft.
- Not built yet: picture questions from a book's figures.

## 6. Security rules for the whole AI layer

- All knowledge endpoints are admin-only (`/api/admin/ai/**`). Review endpoints (`/api/review/**`) allow ADMIN or
  REVIEWER; `/internal/**` needs a service token with the right scope. The endpoint-security test fails if a new endpoint is left
  unprotected.
- AI provider keys live only in environment variables (ADR-019).
- **Uploaded documents are untrusted data.**
  - Their text goes to models only inside a fixed prompt, as quoted evidence.
  - Output must match a strict schema.
  - Instructions found inside a document are ignored.
  - Every question still needs human approval.
- Only approved materials can be used for official generation.
- Answer keys and AI drafts never reach students or guests until they are approved and published.

## 7. What's needed from outside

| Item | Needed for | Status |
|---|---|---|
| OpenAI, Gemini or other provider keys | Meaning search (Phase 5) and everything from Phase 6 | Not yet provided; keyword search works without them |
| Monthly AI budget | Paid calls | Not set, so paid calls are blocked |
| Server memory for one more container | Deploying Phase 2 | Check `free -m` on EC2 before deploying |
