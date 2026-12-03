-- AI question generation (AI extension Phase 7, spec section 8). Questions are written by the GENERATION model from
-- evidence in approved material only, and kept in the Temporary AI Bank (these tables) until they are independently
-- checked (Phase 8) and reviewed (Phase 9). Nothing here is shown to students.

CREATE TABLE generation_request (
    id              uuid PRIMARY KEY,
    curriculum_id   uuid        NOT NULL REFERENCES curriculum (id),
    node_id         uuid        NOT NULL REFERENCES knowledge_node (id),
    -- NEW: questions about the topic. VARIATION: new versions of one seed question (same idea, different
    -- numbers, wording or context).
    mode            text        NOT NULL CHECK (mode IN ('NEW', 'VARIATION')),
    seed            jsonb       CHECK (seed IS NULL OR jsonb_typeof(seed) = 'object'),
    CHECK ((mode = 'VARIATION') = (seed IS NOT NULL)),
    count           integer     NOT NULL CHECK (count BETWEEN 1 AND 50),
    difficulty      text        NOT NULL CHECK (difficulty IN ('SIMPLE', 'MEDIUM', 'HARD', 'MIXED')),
    -- names for the question import (Phase 9 sends them to the bank)
    subject         text        NOT NULL CHECK (length(btrim(subject)) BETWEEN 1 AND 200),
    module          text        NOT NULL CHECK (length(btrim(module)) BETWEEN 1 AND 200),
    topic           text        NOT NULL CHECK (length(btrim(topic)) BETWEEN 1 AND 200),
    instructions    text        CHECK (instructions IS NULL OR length(instructions) <= 1000),
    status          text        NOT NULL DEFAULT 'QUEUED'
                                CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    -- what was used, kept as it was when the job ran
    model_id        uuid        REFERENCES ai_model (id) ON DELETE SET NULL,
    model_name      text,
    prompt_version  text,
    evidence        jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(evidence) = 'array'),
    made            integer     NOT NULL DEFAULT 0 CHECK (made >= 0),
    dropped         integer     NOT NULL DEFAULT 0 CHECK (dropped >= 0),
    warnings        jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(warnings) = 'array'),
    error           text        CHECK (error IS NULL OR length(error) <= 1000),
    job_id          uuid        REFERENCES job (id) ON DELETE SET NULL,
    created_by      uuid,
    created_at      timestamptz NOT NULL DEFAULT now(),
    finished_at     timestamptz,
    version         integer     NOT NULL DEFAULT 0
);
CREATE INDEX generation_request_time_idx ON generation_request (created_at DESC);

CREATE TABLE generated_question (
    id           uuid PRIMARY KEY,
    request_id   uuid        NOT NULL REFERENCES generation_request (id) ON DELETE CASCADE,
    curriculum_id uuid       NOT NULL REFERENCES curriculum (id),
    position     integer     NOT NULL CHECK (position >= 0),
    question     text        NOT NULL CHECK (length(btrim(question)) BETWEEN 1 AND 5000),
    options      jsonb       NOT NULL CHECK (jsonb_typeof(options) = 'array' AND jsonb_array_length(options) BETWEEN 4 AND 5),
    -- the writing model's proposed answer: checked independently in Phase 8 before anyone relies on it
    correct      text        NOT NULL CHECK (correct ~ '^[A-E]$'),
    explanation  text        NOT NULL CHECK (length(btrim(explanation)) BETWEEN 1 AND 3000),
    key_points   jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(key_points) = 'array'),
    difficulty   text        NOT NULL CHECK (difficulty IN ('SIMPLE', 'MEDIUM', 'HARD')),
    -- the evidence pieces it cites: [{chunkId, materialId, title, pageFrom, pageTo}]
    evidence     jsonb       NOT NULL CHECK (jsonb_typeof(evidence) = 'array' AND jsonb_array_length(evidence) >= 1),
    -- automatic checks that passed with a remark, in plain words
    warnings     jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(warnings) = 'array'),
    -- lower-case letters and digits of the question: the same question is never kept twice in a curriculum
    content_hash text        NOT NULL CHECK (content_hash ~ '^[a-f0-9]{64}$'),
    status       text        NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'REJECTED')),
    reviewed_by  uuid,
    reviewed_at  timestamptz,
    review_note  text        CHECK (review_note IS NULL OR length(review_note) <= 1000),
    created_at   timestamptz NOT NULL DEFAULT now(),
    version      integer     NOT NULL DEFAULT 0,
    UNIQUE (request_id, position),
    UNIQUE (curriculum_id, content_hash)
);
CREATE INDEX generated_question_request_idx ON generated_question (request_id, position);
