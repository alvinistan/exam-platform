-- knowledge-service foundation (AI extension Phase 2, ADR-018).
-- The AI content tables (materials, chunks, graph, providers, generation) come in later phases; this migration adds
-- the vector extension they need and the background job queue every one of them uses.

-- pgvector is not a "trusted" extension, so a service login can't install it. The database setup script
-- (infra/compose/postgres-init/01-databases.sh, or infra/scripts/add-knowledge-database.sh on an existing server)
-- installs it as the superuser. This block only creates it when the migration itself runs as a superuser (tests).
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector') THEN
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND rolsuper) THEN
            RAISE EXCEPTION 'The pgvector extension is missing in database %. Run infra/scripts/add-knowledge-database.sh as the postgres superuser first.', current_database();
        END IF;
        CREATE EXTENSION vector;
    END IF;
END $$;

-- Background jobs. Workers claim rows with FOR UPDATE SKIP LOCKED, so several instances never run the same job.
-- (type, idempotency_key) is unique: asking twice for the same work returns the first job instead of a duplicate.
CREATE TABLE job (
    id                uuid PRIMARY KEY,
    type              text        NOT NULL CHECK (type ~ '^[A-Z][A-Z0-9_]{1,63}$'),
    idempotency_key   text        NOT NULL CHECK (length(idempotency_key) BETWEEN 1 AND 200),
    status            text        NOT NULL DEFAULT 'QUEUED'
                                  CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    payload           jsonb       NOT NULL DEFAULT '{}'::jsonb,
    result            jsonb,
    progress_done     integer     NOT NULL DEFAULT 0 CHECK (progress_done >= 0),
    progress_total    integer     CHECK (progress_total IS NULL OR progress_total >= 0),
    attempts          integer     NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    max_attempts      integer     NOT NULL DEFAULT 3 CHECK (max_attempts BETWEEN 1 AND 10),
    run_after         timestamptz NOT NULL DEFAULT now(),
    locked_by         text,
    locked_until      timestamptz,
    cancel_requested  boolean     NOT NULL DEFAULT false,
    last_error        text        CHECK (last_error IS NULL OR length(last_error) <= 2000),
    created_by        uuid,
    created_at        timestamptz NOT NULL DEFAULT now(),
    started_at        timestamptz,
    finished_at       timestamptz,
    updated_at        timestamptz NOT NULL DEFAULT now(),
    UNIQUE (type, idempotency_key),
    -- A running job always has a lease; a finished job always has a finish time, and only finished jobs have one.
    CHECK (status <> 'RUNNING' OR (locked_by IS NOT NULL AND locked_until IS NOT NULL)),
    CHECK ((status IN ('SUCCEEDED', 'FAILED', 'CANCELLED')) = (finished_at IS NOT NULL))
);

CREATE INDEX job_queued_idx ON job (run_after) WHERE status = 'QUEUED';
CREATE INDEX job_running_lease_idx ON job (locked_until) WHERE status = 'RUNNING';
CREATE INDEX job_list_idx ON job (created_at DESC);
