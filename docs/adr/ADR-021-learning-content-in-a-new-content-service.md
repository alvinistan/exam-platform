# ADR-021: Learning content lives in a new service, content-service

- **Status:** Accepted (owner approved 5 Dec 2026; built from Learning Phase 2). Amends ADR-007 (adds a Learning access decision).
- **Deciders:** Product owner (client), development lead

## Context

The Learning-area specification adds a second product beside the exams. Students open
Category → Subject → Chapter → Subtopic and read learning sections (Learn, Memory Booster, … — all configurable),
each holding topics with rich documents. Administrators build the tree, configure sections and the per-chapter
Scroll / Accordion layout, write or generate documents, review and publish them.

Nothing of this exists today (see `docs/learning/PHASE_0_AUDIT.md`). The exam side has Subject → Module → Topic for
question selection, and the knowledge map has chapters and subtopics for AI work only. Neither is a student-facing
lesson tree.

Owner decisions (5 Dec 2026):

- the first chapter is free to signed-in students; the rest follows the plans;
- the Learning pages keep the Leenex Labs brand.

The defaults below were proposed in Phase 0 and accepted without change on "Start Phase 1".

## Decision

1. **One new service, `content-service`, with its own database, `content`** (ADR-003 still holds). It owns:
   - per-category Learning settings and node types;
   - the learning tree;
   - section definitions and overrides;
   - section topics;
   - documents and their versions;
   - per-chapter display settings;
   - lesson media;
   - review and publication;
   - student delivery, progress and bookmarks.
2. **Routes:** `/api/lessons/**` (students) and `/api/admin/lessons/**` (administrators and reviewers).
   `/api/learning/**` already belongs to learning-service and is not reused.
3. **Categories stay in catalog-service.** content-service stores the catalogue category id with no foreign key. It
   learns about deletions in two ways:
   - catalog asks it before deleting a category (the same usage check as assessment and subscription);
   - it reads `CategoryDeleted` / `ExamDeleted` from catalog's event feed (ADR-006).
4. **Access (amends ADR-007).** subscription-service stays the only place that decides paid access. It gains
   `POST /internal/learning-access-decisions {studentId, categoryId}`. Plans and entitlements gain a Learning scope:
   - `NONE`: the default for existing plans;
   - `ALL`;
   - `CATEGORIES`, a fixed list.

   content-service applies the free rule itself, from data: in each category, the first *N* published chapters of
   every subject are free to signed-in students, where *N* = `category_learning.free_chapter_count`, default 1. A
   per-chapter override can mark a chapter free or paid. It asks subscription-service only for locked chapters. No
   decision is cached across requests.
5. **Lesson bodies are TipTap JSON with an allowlist**, checked on every save. They are rendered by React from the
   JSON, never as HTML strings. Images are referenced by media key only.
6. **Published versions are immutable.** Editing creates a new draft version; publishing supersedes the old version,
   which stays for rollback.
7. **Nothing depends on content-service.** Exams, payments and AI keep working when it is down. Learn links appear
   only when it answers with published content.

## Consequences

- One more container (about 300 MB) and one more database. Existing servers need a one-time
  `infra/scripts/add-content-database.sh`, like the knowledge database.
- catalog's category deletion gains one more check (content usage) and one more clean-up call.
- Plans get a new setting. Existing plans do **not** unlock Learning until an administrator sets their Learning
  scope, so nobody gains or loses paid access by surprise.
- Lesson progress lives next to the lessons. learning-service can later read `LessonCompleted` events for
  recommendations.

## Alternatives considered

- **Put the tree and documents in catalog-service.** Rejected:
  - catalog is already the largest service and serves live exams;
  - lessons have their own lifecycle, editor and access rule.
- **Put them in knowledge-service.** Rejected: knowledge-service is admin-only and may be down (ADR-018 §6), but
  students must always be able to read published lessons.
- **Reuse the knowledge map's chapters and subtopics as the lesson tree.** Rejected:
  - those nodes come from book structure and AI proposals;
  - the lesson tree is curated, ordered and published per category.

  The two are linked by canonical external ids (for example `C01-S02`) instead.
