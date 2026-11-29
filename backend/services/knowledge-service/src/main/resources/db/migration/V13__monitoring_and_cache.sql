-- AI extension Phase 13: monitoring and saving money.
--
-- Embedding cache: the same text with the same model always gives the same vector, so it is stored and reused
-- instead of paying again (a new version of a book with mostly the same pages, the same book in two curricula,
-- the same search typed twice). Keyed by model and the SHA-256 of the exact text sent. Only embeddings are cached:
-- writing and checking questions must stay fresh, independent runs.
CREATE TABLE embedding_cache (
    model_id     uuid        NOT NULL REFERENCES ai_model (id) ON DELETE CASCADE,
    text_sha256  bytea       NOT NULL CHECK (length(text_sha256) = 32),
    PRIMARY KEY (model_id, text_sha256),
    embedding    vector(768) NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    last_used_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX embedding_cache_used_idx ON embedding_cache (last_used_at);

-- Cache hits are recorded as CACHED usage: no cost, and what the call would have cost in saved_usd.
ALTER TABLE ai_usage DROP CONSTRAINT ai_usage_status_check;
ALTER TABLE ai_usage
    ADD CONSTRAINT ai_usage_status_check
        CHECK (status IN ('RESERVED', 'SUCCEEDED', 'FAILED', 'BLOCKED', 'UNKNOWN', 'CACHED')),
    ADD COLUMN saved_usd numeric(14, 6) NOT NULL DEFAULT 0 CHECK (saved_usd >= 0),
    ADD CONSTRAINT ai_usage_cached_free CHECK (status <> 'CACHED' OR (cost_usd = 0 AND task = 'EMBEDDING')),
    ADD CONSTRAINT ai_usage_saved_only_cached CHECK (status = 'CACHED' OR saved_usd = 0);

-- For the overview: jobs by status and finish time.
CREATE INDEX job_status_finished_idx ON job (status, finished_at DESC);
