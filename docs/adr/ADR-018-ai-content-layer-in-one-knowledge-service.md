# ADR-018: The AI content layer lives in one new service, knowledge-service

- **Status:** Accepted (AI extension Phase 2, 29 Nov 2026)
- **Deciders:** Product owner (client), development lead

## Context

The AI extension specification adds:

- a material library and document processing (PDF, DOCX and PPTX text, OCR when needed);
- hybrid RAG: vectors, full-text search and a knowledge graph;
- AI providers with budgets;
- question generation and independent validation;
- an image annotation layer.

None of this existed (see `docs/ai/EXISTING_SYSTEM_ANALYSIS.md`). The specification also says:

- exams must keep working when AI providers are down (rule 11);
- no unnecessary microservices;
- no new databases or infrastructure without a reason.

The work is heavy: OCR, embedding batches and hundreds of AI calls for one generation job. It runs on the same EC2
host as live exams.

## Decision

1. **One new service, `knowledge-service`, with its own database, `knowledge`** (ADR-003 still holds: no cross-database
   foreign keys). Every AI module in the specification is a package inside it, not a separate service.
2. **pgvector inside the existing PostgreSQL 16.** No separate vector database. The knowledge graph uses plain tables
   and recursive queries; Neo4j is only considered if those prove too slow.
3. **We build our own Postgres image (`infra/docker/postgres.Dockerfile`) = `postgres:16-alpine` + pgvector 0.8.1.**
   We don't use the official Debian-based pgvector image, because the live data volume was created on Alpine and
   moving it to Debian can silently break text indexes (different collation libraries).
4. **All long work runs as background jobs** in a `job` table. Workers claim jobs with `FOR UPDATE SKIP LOCKED` and
   hold a time-limited lease. Each job has:
   - an idempotency key (asking twice gives the same job);
   - limited retries with a growing wait;
   - cancellation;
   - recovery when a worker dies.

   There is no Redis and no message broker.
5. **knowledge-service never writes question-bank tables.** Finished, validated questions go to catalog-service
   through an internal API as **draft question versions**, with their AI provenance. Catalog's existing review,
   validation, versioning and publishing stay in charge.
6. **Nothing depends on knowledge-service.** The gateway, exams and payments start and run without it. Its routes
   (`/api/admin/ai/**`) are for administrators only.

## Consequences

- The site needs one more container (about 300–400 MB of memory) and one more database.
- Job concurrency is low by default (2), so AI work can't slow students down.
- Existing servers need a one-time step: `infra/scripts/add-knowledge-database.sh`. The compose setup only creates
  databases on an empty volume.
- If AI work ever needs to scale apart from the rest, this service can move to its own host without touching
  exams.

## Alternatives considered

- **Put it all in catalog-service.** Rejected: heavy jobs and a new database extension would sit next to live exam
  delivery.
- **Several AI services** (RAG, generation, validation, images). Rejected: more moving parts with no benefit at
  today's size.
- **The official Debian pgvector image.** Rejected for the collation risk above. It is fine on a fresh database, so
  the CI database job uses it.
- **Redis or RabbitMQ for jobs.** Rejected for now. PostgreSQL already gives safe claiming and is backed up with
  everything else.
