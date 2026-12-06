# Learning area — Phase 0 audit (5 Dec 2026)

Full report with diagrams: https://claude.ai/artifact/4vSNetUxcy4KbUHnUc7ASo. This file keeps the facts the design
relies on.

## Source package

The *Cambridge Biology 9700 developer handover v1.1* (released 2 Dec 2026, 96 files) was uploaded by the owner. It
is not committed to this repository.

- `python verify_handover.py` (run isolated) → `PASS: 19 masters, 19 indexes, 67 subtopics, 391 source anchors and
  all global manifest hashes.`
- **Counts:**
  - 19 chapters (C01–C19); 67 subtopics (2–5 per chapter; C01 has 4); 391 knowledge IDs.
  - All 391 records are `AUTHORIZED_FINAL`: 254 AS, 137 A_LEVEL.
  - 259 syllabus outcomes are mapped; clause-level checks are still open (GQI-002).
  - Independent scientific QA was waived by the owner (GQI-001).
- **Knowledge records are pointers** (`authoritative_master_file` + `source_line` + `source_learning_unit_id`). The
  science is in the 19 Markdown masters (8,662 lines, 1.2 MB).
- **Prompts:** P01 = 1 shared prompt + 67 page briefs; P02 = 27 prompts for C01–C08.
- **Missing:** the P02 master framework and roadmap v3.0, P02 for C09–C19, the syllabus PDF (link only) and images.
- `dmjesua/Cambridge-Biology-9700` is private and was not read. The guide makes the v1.1 zip the only authoritative
  source.

## Repository baseline (main `1b252db`)

- **Web:** `npm run typecheck`, `npm run lint` and `npx vitest run` pass (32 files, 201 tests).
- **Backend:** `mvn -B -DskipTests test-compile` passes. GitHub CI on `1b252db` is green: backend tests, migrations,
  e2e/axe/load, OpenAPI lint, scans and 9 images.
- **Reusable:**
  - Google sign-in and roles (STUDENT, ADMIN, REVIEWER);
  - catalogue categories (also AI workspaces);
  - AiGateway with budgets, providers, usage and the fake AI;
  - the job queue and hybrid search;
  - image storage with signed URLs;
  - the outbox event feed and audit;
  - TipTap and KaTeX;
  - the e2e and axe suites.
- **Not present:**
  - a lesson tree, sections, section topics or lesson documents;
  - per-chapter display settings;
  - a prompt store (prompts are fixed in code);
  - a package registry;
  - a Learn area.
- `/api/learning/**` is already learning-service's route.
