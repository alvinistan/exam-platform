# ADR-022: Knowledge packages, a prompt store and lesson generation in knowledge-service

- **Status:** Accepted (owner approved 5 Dec 2026; built from Learning Phase 3). Extends ADR-018 and ADR-019.
- **Deciders:** Product owner (client), development lead

## Context

The first authoritative source is the *Cambridge Biology 9700 developer handover v1.1*. It contains:

- 19 chapter masters (Markdown);
- 19 chapter indexes;
- a registry of 19 chapters, 67 subtopics and 391 knowledge IDs;
- relationship maps, a prerequisite map and syllabus coverage;
- an authorisation policy and an access protocol;
- JSON schemas;
- the P01 / P02 prompts.

A knowledge record is a pointer: the scientific text is the master row the record names
(`authoritative_master_file` + `source_line`). The package says:

- import it as-is;
- keep its IDs;
- reject blocked sources;
- filter AS from A Level;
- never treat source approval as approval of generated content.

Other categories will bring their own packages, or none.

Today's prompts are fixed in code (`generate-mcq-v2`, `check-mcq-v2`). Only per-category notes are editable. The
Learning area needs many prompts per section, with scopes, versions and rollback.

## Decision

1. **Knowledge packages are a new registry inside knowledge-service.** They sit beside, not inside, the material
   library and knowledge map.
   - A package belongs to exactly one catalogue category.
   - It keeps its canonical IDs, line anchors, links and policy.
   - Masters are stored verbatim and read by line, never re-chunked into the student-facing index.
   - Files the package marks as history or QA are recorded by hash only.
2. **Import is a background job (`PACKAGE_IMPORT`).** It is:
   - **checked:** zip limits, manifest and file hashes, registry schema, counts, anchors, duplicate IDs, dangling
     references;
   - **all or nothing:** one transaction;
   - **idempotent:** the same code, version and manifest hash is a no-op; the same version with a different hash is
     refused.

   A newer version supersedes the old one, which can be reactivated (rollback). `verify_handover.py` is not run on
   the server. Its checks are re-implemented in Java and also run by the admin before upload.
3. **Every retrieval filters by category in SQL.** A category with no package uses only its own approved materials
   (ADR-018). A category with neither gets no generation ("no eligible sources"). There is never a fallback to another
   category's package.
4. **Prompt store.** Each learning section (by section key) has its own collection of prompts.
   - A prompt has a scope: GLOBAL, CATEGORY, CURRICULUM, QUALIFICATION, SUBJECT, CHAPTER or SUBTOPIC. With the section
     itself, that makes the eight scope levels the specification lists.
   - For a given section and prompt key, the most specific enabled prompt wins.
   - "Customise for this category" copies a prompt to a narrower scope; it never edits the broader one.
   - Prompt versions are immutable; rollback points the prompt at an older version.
   - Prompts are administrator input and are treated as untrusted:
     - they render through a small variable whitelist;
     - retrieval and authorisation are computed before rendering and cannot be changed by prompt text;
     - evidence is quoted inside delimited blocks.
5. **Lesson generation is a job (`LESSON_GENERATION`), one per selected prompt.** It uses the existing AiGateway, so
   budgets, model choice per category, usage, cost and the fake AI all apply. Output must match the prompt's output
   schema and the lesson block allowlist. Cited knowledge IDs must be a subset of what was retrieved.

   The result is kept in knowledge-service. content-service fetches it over `/internal`, with the scope
   `knowledge.lesson-output`, and turns it into a **draft** version with its provenance. Nothing is published
   automatically.
6. **The P01 shared prompt becomes one CATEGORY-scope prompt in the Learn section.** The 67 page prompts become
   per-subtopic *briefs* for it. The 27 P02 prompts are imported **disabled** until the P02 master framework v3.0
   they depend on is supplied.

## Consequences

- New tables in the `knowledge` database (V17 packages, V18 prompts, V19 lesson generation).
- One new library: a JSON Schema validator (draft 2020-12), used to validate packages and AI output.
- Exam question writing (`generate-mcq-v2`) is unchanged. It can move to the prompt store later.
- Until a provider key and a monthly budget exist, lesson generation runs only against the fake AI (ADR-019).

## Alternatives considered

- **Load the package into the existing knowledge map.** Rejected: the map renames and merges nodes by name. The
  package's IDs and links must survive unchanged.
- **One universal prompt with a section variable.** Rejected by the specification.
- **Run `verify_handover.py` on the server.** Rejected: the service images do not ship Python. An uploaded script is
  untrusted code.
