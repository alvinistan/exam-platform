-- Past-paper extraction (AI extension Phase 6, spec section 7). MCQs are read from a past paper's text and answers
-- from its mark scheme, reviewed by an admin, and downloaded as rows of the existing question import template. This
-- service never writes the question bank: the admin imports the file through the existing import screen.
--
-- Correct answers come only from the mark scheme or from an admin, never from AI.

CREATE TABLE paper_extraction (
    id                  uuid PRIMARY KEY,
    paper_version_id    uuid        NOT NULL REFERENCES material_version (id),
    mark_scheme_version_id uuid     REFERENCES material_version (id),
    -- RULES: numbered questions and lettered options found in the text (free). AI: the reading model is also asked
    -- about pages the rules couldn't read; what it returns is checked against the page text.
    method              text        NOT NULL CHECK (method IN ('RULES', 'AI')),
    status              text        NOT NULL DEFAULT 'QUEUED'
                                    CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    error               text        CHECK (error IS NULL OR length(error) <= 1000),
    -- defaults for the import file; each question can change its topic
    subject             text        NOT NULL CHECK (length(btrim(subject)) BETWEEN 1 AND 200),
    module              text        NOT NULL CHECK (length(btrim(module)) BETWEEN 1 AND 200),
    source_label        text        NOT NULL CHECK (length(btrim(source_label)) BETWEEN 1 AND 200),
    job_id              uuid        REFERENCES job (id) ON DELETE SET NULL,
    warnings            jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(warnings) = 'array'),
    created_by          uuid,
    created_at          timestamptz NOT NULL DEFAULT now(),
    finished_at         timestamptz,
    version             integer     NOT NULL DEFAULT 0
);
CREATE INDEX paper_extraction_time_idx ON paper_extraction (created_at DESC);

CREATE TABLE extracted_question (
    id               uuid PRIMARY KEY,
    extraction_id    uuid        NOT NULL REFERENCES paper_extraction (id) ON DELETE CASCADE,
    number           integer     NOT NULL CHECK (number BETWEEN 1 AND 999),
    page_from        integer     NOT NULL CHECK (page_from >= 1),
    page_to          integer     NOT NULL CHECK (page_to >= page_from),
    question         text        NOT NULL CHECK (length(question) <= 5000),
    -- 0 to 5 option texts, in order A to E
    options          jsonb       NOT NULL DEFAULT '[]'::jsonb
                                 CHECK (jsonb_typeof(options) = 'array' AND jsonb_array_length(options) <= 5),
    type             text        NOT NULL DEFAULT 'SINGLE' CHECK (type IN ('SINGLE', 'MULTI')),
    -- letters such as 'B' or 'A,C'; null until known
    correct          text        CHECK (correct IS NULL OR correct ~ '^[A-E](,[A-E])*$'),
    answer_source    text        CHECK (answer_source IN ('MARK_SCHEME', 'ADMIN')),
    CHECK ((correct IS NULL) = (answer_source IS NULL)),
    found_by         text        NOT NULL CHECK (found_by IN ('RULES', 'AI', 'ADMIN')),
    needs_figure     boolean     NOT NULL DEFAULT false,
    topic            text        CHECK (topic IS NULL OR length(btrim(topic)) BETWEEN 1 AND 200),
    suggested_node_id uuid       REFERENCES knowledge_node (id) ON DELETE SET NULL,
    difficulty       text        NOT NULL DEFAULT 'MEDIUM' CHECK (difficulty IN ('SIMPLE', 'MEDIUM', 'HARD')),
    seconds          integer     NOT NULL DEFAULT 90 CHECK (seconds BETWEEN 10 AND 600),
    warnings         jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(warnings) = 'array'),
    status           text        NOT NULL DEFAULT 'PROPOSED' CHECK (status IN ('PROPOSED', 'APPROVED', 'REJECTED')),
    reviewed_by      uuid,
    reviewed_at      timestamptz,
    version          integer     NOT NULL DEFAULT 0,
    UNIQUE (extraction_id, number)
);
CREATE INDEX extracted_question_extraction_idx ON extracted_question (extraction_id, number);
