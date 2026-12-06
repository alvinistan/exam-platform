-- Learning Phase 8 (DESIGN §5.3): writing a lesson topic with AI. One click makes a batch with one request per
-- prompt that applies to the topic's section. Everything the model sees is decided and frozen when the request is
-- made (the prompt version, the evidence, the rendered texts), so a request can be audited and repeated exactly. The
-- output is only ever a draft in content-service; publishing needs review (Phase 9).

CREATE TABLE lesson_generation_request (
    id                    uuid        PRIMARY KEY,
    batch_id              uuid        NOT NULL,
    category_id           uuid        NOT NULL,
    -- where in the lesson tree (content-service ids, checked with content-service when the request was made)
    subject_node_id       uuid,
    chapter_node_id       uuid,
    subtopic_node_id      uuid        NOT NULL,
    subtopic_external_id  text,
    section_key           text        NOT NULL CHECK (section_key ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    section_topic_id      uuid        NOT NULL,
    topic_title           text        NOT NULL CHECK (length(topic_title) BETWEEN 1 AND 200),
    -- the prompt version that applied, frozen; a prompt with requests can only be archived
    prompt_id             uuid        NOT NULL REFERENCES prompt (id),
    prompt_version_id     uuid        NOT NULL REFERENCES prompt_version (id),
    prompt_key            text        NOT NULL,
    output_format         text        NOT NULL CHECK (output_format IN ('LESSON_BLOCKS', 'JSON')),
    knowledge_scope       text        NOT NULL CHECK (knowledge_scope IN ('TARGET_SUBTOPIC', 'WITHIN_CHAPTER',
                                                                          'CROSS_CHAPTER', 'SYLLABUS_SYNTHESIS')),
    qualification         text        CHECK (qualification IS NULL OR qualification IN ('AS', 'A_LEVEL')),
    -- the evidence: the category's own active package only (never another category's)
    package_id            uuid        REFERENCES knowledge_package (id) ON DELETE SET NULL,
    package_code          text,
    package_version       text,
    retrieved_ids         text[]      NOT NULL DEFAULT '{}',
    objective_ids         text[]      NOT NULL DEFAULT '{}',
    evidence_chars        integer     NOT NULL DEFAULT 0 CHECK (evidence_chars BETWEEN 0 AND 12000),
    -- the section's blocks when the request was made; the output may use only these
    allowed_blocks        text[]      NOT NULL,
    system_text           text,
    user_text             text        NOT NULL,
    max_output_tokens     integer     NOT NULL CHECK (max_output_tokens BETWEEN 256 AND 32000),
    max_output_chars      integer     NOT NULL CHECK (max_output_chars BETWEEN 1000 AND 200000),
    temperature           numeric(3, 2) CHECK (temperature IS NULL OR temperature BETWEEN 0 AND 2),
    status                text        NOT NULL DEFAULT 'QUEUED'
                                      CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED_VALIDATION', 'FAILED',
                                                        'CANCELLED')),
    -- SUCCEEDED: {doc, citations, objectives} (or {json}); FAILED_VALIDATION: what came back, to inspect
    output                jsonb,
    validation            jsonb       NOT NULL DEFAULT '[]',
    tokens_in             integer     CHECK (tokens_in IS NULL OR tokens_in >= 0),
    tokens_out            integer     CHECK (tokens_out IS NULL OR tokens_out >= 0),
    cost_usd              numeric(12, 6) NOT NULL DEFAULT 0 CHECK (cost_usd >= 0),
    provider              text,
    model                 text,
    job_id                uuid        REFERENCES job (id) ON DELETE SET NULL,
    error                 text        CHECK (error IS NULL OR length(error) <= 2000),
    requested_by          uuid        NOT NULL,
    created_at            timestamptz NOT NULL DEFAULT now(),
    started_at            timestamptz,
    finished_at           timestamptz,
    -- only a successful request has output that can be used; a failed check keeps what came back for inspection
    CHECK (status <> 'SUCCEEDED' OR output IS NOT NULL),
    CHECK ((status IN ('SUCCEEDED', 'FAILED_VALIDATION', 'FAILED', 'CANCELLED')) = (finished_at IS NOT NULL)),
    -- a request that used a package names it, so the evidence can be traced after the package is replaced
    CHECK (package_id IS NULL OR package_code IS NOT NULL)
);
CREATE INDEX lesson_generation_topic ON lesson_generation_request (section_topic_id, created_at DESC);
CREATE INDEX lesson_generation_batch ON lesson_generation_request (batch_id);
CREATE INDEX lesson_generation_prompt ON lesson_generation_request (prompt_id);
