# ADR-020: The Free Public Question Bank is the existing trial bank, renamed

- **Status:** Accepted (AI extension Phase 2, 29 Nov 2026). Amends ADR-009.
- **Deciders:** Product owner (client), development lead

## Context

The AI specification asks for exactly three question-bank destinations:

- the Main bank;
- a Free Public bank for guest exams and user acquisition;
- a Temporary AI bank for questions waiting for review.

It says "do not implement a Trial Bank for internal testing", and it prefers linking question versions to banks over
copying them.

The existing system already has two banks as separate database schemas, `bank_main` and `bank_trial`, with
database roles that stop the free path from ever reading the main bank (ADR-009). `bank_trial` was never an internal
testing bank: it already holds the free questions students see.

## Decision

1. **`bank_trial` is the Free Public Question Bank.** The user interface and documents call it "Free Public bank". The
   schema keeps its name, so existing data, migrations and database roles are unchanged.
2. **We keep separate schemas instead of one table with bank links.** The database-level wall between free and paid
   questions is the strongest leak protection we have, and the specification's own security rules (never expose paid
   content to guests) depend on it.
3. **Publishing a main-bank question to the Free Public bank copies the frozen version and records where it came from**
   (`source_version_id`, added in the bank phase). Every free copy can then be traced back to its main version, and
   a newer main version flags the copy for review. That meets the traceability goal without opening the wall.
4. **The Temporary AI bank is not a third schema.** It is draft question versions in the main bank that carry an AI
   provenance record. They can't be used in any exam until an administrator approves and publishes them, which the
   existing status rules already enforce.

## Consequences

- A question that is both paid and free exists as two rows (one per schema), linked by `source_version_id`. This is the
  one place the specification's "no duplicates" preference gives way to isolation.
- No data migration is needed.

## Alternatives considered

- **A single bank with a membership table and row-level security.** Viable, but it would replace a protection that is
  tested and working with a new one, and need a migration of every question.
- **A third schema for AI drafts.** Rejected: drafts already can't reach students, so a third schema adds migrations
  and no safety.
