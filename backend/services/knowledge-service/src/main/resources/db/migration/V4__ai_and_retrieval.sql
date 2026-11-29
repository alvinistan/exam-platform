-- AI providers, budgets and usage (ADR-019), and retrieval over approved materials (AI extension Phase 5, spec
-- sections 6 and 16). Provider API keys are never stored here: they come only from environment variables.

-- The models an admin has registered. Prices are per million tokens, in US dollars, as the providers publish them.
-- A model that isn't free and has no price can't be used: its cost couldn't be checked against the budget.
CREATE TABLE ai_model (
    id                   uuid PRIMARY KEY,
    provider             text          NOT NULL CHECK (provider IN ('OPENAI', 'GEMINI', 'COMPATIBLE')),
    model                text          NOT NULL CHECK (model ~ '^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$'),
    display_name         text          NOT NULL CHECK (length(btrim(display_name)) BETWEEN 1 AND 120),
    for_embedding        boolean       NOT NULL DEFAULT false,
    for_text             boolean       NOT NULL DEFAULT false,
    free                 boolean       NOT NULL DEFAULT false,
    input_price_per_mtok  numeric(12, 4) CHECK (input_price_per_mtok IS NULL OR input_price_per_mtok >= 0),
    output_price_per_mtok numeric(12, 4) CHECK (output_price_per_mtok IS NULL OR output_price_per_mtok >= 0),
    enabled              boolean       NOT NULL DEFAULT true,
    notes                text          CHECK (notes IS NULL OR length(notes) <= 1000),
    version              integer       NOT NULL DEFAULT 0,
    created_at           timestamptz   NOT NULL DEFAULT now(),
    updated_at           timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (provider, model),
    CHECK (for_embedding OR for_text)
);

-- Which model does each task. Changing a provider is a settings change, not a release.
-- allow_same_provider: for VALIDATION only; by default it must use a different provider from GENERATION.
CREATE TABLE ai_task_setting (
    task                text        PRIMARY KEY
                                    CHECK (task IN ('EMBEDDING', 'GENERATION', 'VALIDATION', 'EXTRACTION', 'IMAGE')),
    model_id            uuid        REFERENCES ai_model (id),
    allow_same_provider boolean     NOT NULL DEFAULT false,
    version             integer     NOT NULL DEFAULT 0,
    updated_by          uuid,
    updated_at          timestamptz NOT NULL DEFAULT now(),
    CHECK (task = 'VALIDATION' OR NOT allow_same_provider)
);
INSERT INTO ai_task_setting (task) VALUES ('EMBEDDING'), ('GENERATION'), ('VALIDATION'), ('EXTRACTION'), ('IMAGE');

-- Spending limits in US dollars. 0 (the default) blocks every paid call; free models are never blocked by a budget.
-- MONTH and DAY are calendar periods in UTC; JOB is the most one background job may spend.
CREATE TABLE ai_budget (
    scope      text           PRIMARY KEY CHECK (scope IN ('MONTH', 'DAY', 'JOB')),
    limit_usd  numeric(12, 4) NOT NULL DEFAULT 0 CHECK (limit_usd >= 0),
    version    integer        NOT NULL DEFAULT 0,
    updated_by uuid,
    updated_at timestamptz    NOT NULL DEFAULT now()
);
INSERT INTO ai_budget (scope) VALUES ('MONTH'), ('DAY'), ('JOB');

-- Every AI call, and every call the budget stopped. A call is RESERVED (with its estimated cost) before it is sent,
-- so two workers can't both spend the last of a budget, then becomes SUCCEEDED or FAILED with what it really used.
-- UNKNOWN: the service stopped while the call was out, so the provider may or may not have charged for it.
CREATE TABLE ai_usage (
    id           uuid PRIMARY KEY,
    created_at   timestamptz    NOT NULL DEFAULT now(),
    finished_at  timestamptz,
    job_id       uuid           REFERENCES job (id) ON DELETE SET NULL,
    task         text           NOT NULL CHECK (task IN ('EMBEDDING', 'GENERATION', 'VALIDATION', 'EXTRACTION', 'IMAGE')),
    model_id     uuid           REFERENCES ai_model (id) ON DELETE SET NULL,
    provider     text           NOT NULL,
    model        text           NOT NULL,
    status       text           NOT NULL CHECK (status IN ('RESERVED', 'SUCCEEDED', 'FAILED', 'BLOCKED', 'UNKNOWN')),
    tokens_in    integer        NOT NULL DEFAULT 0 CHECK (tokens_in >= 0),
    tokens_out   integer        NOT NULL DEFAULT 0 CHECK (tokens_out >= 0),
    -- true when the provider didn't report tokens and they were estimated from the text length
    tokens_estimated boolean    NOT NULL DEFAULT false,
    cost_usd     numeric(14, 6) NOT NULL DEFAULT 0 CHECK (cost_usd >= 0),
    latency_ms   integer        CHECK (latency_ms IS NULL OR latency_ms >= 0),
    error        text           CHECK (error IS NULL OR length(error) <= 1000)
);
CREATE INDEX ai_usage_time_idx ON ai_usage (created_at DESC);
CREATE INDEX ai_usage_job_idx ON ai_usage (job_id) WHERE job_id IS NOT NULL;
CREATE INDEX ai_usage_reserved_idx ON ai_usage (created_at) WHERE status = 'RESERVED';

-- Searchable pieces of approved materials. Each chunk keeps its pages and the chapter or topic it came from, so every
-- answer can show its evidence. Embeddings are 768 numbers (every supported embedding model is asked for 768).
ALTER TABLE material_version
    ADD COLUMN chunked_at  timestamptz,
    ADD COLUMN chunk_count integer CHECK (chunk_count IS NULL OR chunk_count >= 0);

CREATE TABLE chunk (
    id                 uuid PRIMARY KEY,
    version_id         uuid        NOT NULL REFERENCES material_version (id) ON DELETE CASCADE,
    section_id         uuid        REFERENCES document_section (id) ON DELETE SET NULL,
    position           integer     NOT NULL CHECK (position >= 0),
    page_from          integer     NOT NULL CHECK (page_from >= 1),
    page_to            integer     NOT NULL CHECK (page_to >= page_from),
    text               text        NOT NULL CHECK (length(text) BETWEEN 1 AND 20000),
    char_count         integer     NOT NULL CHECK (char_count >= 1),
    -- sha256 of the text: when a material is indexed again, unchanged chunks keep their embedding (no second charge)
    content_hash       text        NOT NULL CHECK (content_hash ~ '^[a-f0-9]{64}$'),
    tsv                tsvector    GENERATED ALWAYS AS (to_tsvector('english', text)) STORED,
    embedding          vector(768),
    embedding_model_id uuid        REFERENCES ai_model (id) ON DELETE SET NULL,
    embedded_at        timestamptz,
    created_at         timestamptz NOT NULL DEFAULT now(),
    UNIQUE (version_id, position),
    CHECK ((embedding IS NULL) = (embedded_at IS NULL))
);
CREATE INDEX chunk_tsv_idx ON chunk USING gin (tsv);
CREATE INDEX chunk_embedding_idx ON chunk USING hnsw (embedding vector_cosine_ops);
CREATE INDEX chunk_version_idx ON chunk (version_id, position);
CREATE INDEX chunk_section_idx ON chunk (section_id) WHERE section_id IS NOT NULL;
