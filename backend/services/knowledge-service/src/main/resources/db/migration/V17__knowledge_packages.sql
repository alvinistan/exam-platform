-- Knowledge packages (Learning Phase 3, ADR-022): an authoritative, versioned source of knowledge records, such as
-- the Cambridge Biology 9700 developer handover, stored as delivered. Canonical ids (C01, C01-S02, C01-S02-K003) are
-- kept unchanged. A package belongs to exactly one catalogue category (no foreign key, ADR-003), and every lookup
-- filters by it. Packages sit beside the material library and knowledge map, not inside them.

CREATE TABLE knowledge_package (
    id               uuid PRIMARY KEY,
    category_id      uuid        NOT NULL,
    code             text        NOT NULL CHECK (code ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND length(code) <= 60),
    name             text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 200),
    version          text        NOT NULL CHECK (length(btrim(version)) BETWEEN 1 AND 40),
    manifest_sha256  text        NOT NULL CHECK (manifest_sha256 ~ '^[a-f0-9]{64}$'),
    -- ACTIVE: the one lookups use; SUPERSEDED: an older (or newer, after a rollback) version kept for provenance
    status           text        NOT NULL CHECK (status IN ('ACTIVE', 'SUPERSEDED')),
    policy           jsonb       NOT NULL,              -- the package's own authorisation policy, verbatim
    report           jsonb       NOT NULL,              -- the checks run on import
    chapters         integer     NOT NULL CHECK (chapters >= 0),
    subtopics        integer     NOT NULL CHECK (subtopics >= 0),
    knowledge_units  integer     NOT NULL CHECK (knowledge_units >= 0),
    imported_by      uuid        NOT NULL,
    imported_at      timestamptz NOT NULL DEFAULT now(),
    activated_at     timestamptz NOT NULL DEFAULT now(),
    UNIQUE (code, version)
);
-- one active version of a package per category
CREATE UNIQUE INDEX knowledge_package_one_active ON knowledge_package (category_id, code) WHERE status = 'ACTIVE';
CREATE INDEX knowledge_package_category ON knowledge_package (category_id);

-- Every file of the package with its hash. Files the package marks as history, QA or developer documentation are
-- RECORD_ONLY: hash kept, content not stored, never used as knowledge.
CREATE TABLE package_file (
    package_id  uuid    NOT NULL REFERENCES knowledge_package (id) ON DELETE CASCADE,
    path        text    NOT NULL CHECK (length(path) BETWEEN 1 AND 400 AND path !~ '(^/|\.\./|\\)'),
    sha256      text    NOT NULL CHECK (sha256 ~ '^[a-f0-9]{64}$'),
    size_bytes  integer NOT NULL CHECK (size_bytes >= 0),
    role        text    NOT NULL CHECK (role IN ('MASTER', 'INDEX', 'REGISTRY', 'RELATIONSHIPS', 'PREREQUISITES',
                        'COVERAGE', 'TERMINOLOGY', 'CONCEPT_INDEX', 'POLICY', 'PROTOCOL', 'SCHEMA', 'MANIFEST',
                        'PROMPT', 'RECORD_ONLY')),
    content     text,
    PRIMARY KEY (package_id, path),
    CHECK ((role = 'RECORD_ONLY') = (content IS NULL))
);

CREATE TABLE package_chapter (
    package_id      uuid    NOT NULL REFERENCES knowledge_package (id) ON DELETE CASCADE,
    chapter_id      text    NOT NULL CHECK (length(chapter_id) BETWEEN 1 AND 20),
    title           text    NOT NULL,
    position        integer NOT NULL CHECK (position >= 0),
    master_path     text    NOT NULL,
    master_version  text    NOT NULL,
    master_sha256   text    NOT NULL CHECK (master_sha256 ~ '^[a-f0-9]{64}$'),
    input_status    text    NOT NULL,
    PRIMARY KEY (package_id, chapter_id),
    FOREIGN KEY (package_id, master_path) REFERENCES package_file (package_id, path)
);

CREATE TABLE package_subtopic (
    package_id       uuid    NOT NULL REFERENCES knowledge_package (id) ON DELETE CASCADE,
    subtopic_id      text    NOT NULL CHECK (length(subtopic_id) BETWEEN 1 AND 30),
    chapter_id       text    NOT NULL,
    title            text    NOT NULL,
    position         integer NOT NULL CHECK (position >= 0),
    anchor           text,
    line             integer CHECK (line IS NULL OR line >= 1),
    approval_status  text    NOT NULL,
    PRIMARY KEY (package_id, subtopic_id),
    FOREIGN KEY (package_id, chapter_id) REFERENCES package_chapter (package_id, chapter_id)
);

-- One knowledge record. It points at the authoritative text: a line of a chapter master.
CREATE TABLE knowledge_unit (
    package_id            uuid    NOT NULL REFERENCES knowledge_package (id) ON DELETE CASCADE,
    knowledge_id          text    NOT NULL CHECK (length(knowledge_id) BETWEEN 1 AND 40),
    chapter_id            text    NOT NULL,
    subtopic_id           text    NOT NULL,
    concept_title         text    NOT NULL,
    qualification_level   text    NOT NULL,
    classification        text,
    approval_status       text    NOT NULL,
    verification_status   text,
    master_path           text    NOT NULL,
    source_line           integer NOT NULL CHECK (source_line >= 1),
    learning_unit_id      text    NOT NULL,
    section_anchor        text,
    knowledge_version     text,
    record                jsonb   NOT NULL,      -- the full original record, for lossless provenance
    PRIMARY KEY (package_id, knowledge_id),
    FOREIGN KEY (package_id, subtopic_id) REFERENCES package_subtopic (package_id, subtopic_id),
    FOREIGN KEY (package_id, master_path) REFERENCES package_file (package_id, path)
);
CREATE INDEX knowledge_unit_subtopic ON knowledge_unit (package_id, subtopic_id);

CREATE TABLE knowledge_unit_objective (
    package_id    uuid NOT NULL,
    knowledge_id  text NOT NULL,
    objective_id  text NOT NULL CHECK (length(objective_id) BETWEEN 1 AND 20),
    PRIMARY KEY (package_id, knowledge_id, objective_id),
    FOREIGN KEY (package_id, knowledge_id) REFERENCES knowledge_unit (package_id, knowledge_id) ON DELETE CASCADE
);
CREATE INDEX knowledge_unit_objective_by_objective ON knowledge_unit_objective (package_id, objective_id);

-- Links between records: within a chapter, across chapters, and prerequisites. Only curated mandatory prerequisites
-- may gate mastery (mandatory = true); everything else is context.
CREATE TABLE knowledge_link (
    package_id       uuid    NOT NULL,
    link_id          text    NOT NULL CHECK (length(link_id) BETWEEN 1 AND 200),
    kind             text    NOT NULL CHECK (kind IN ('WITHIN_CHAPTER', 'CROSS_CHAPTER', 'PREREQUISITE')),
    from_id          text    NOT NULL,
    to_id            text    NOT NULL,
    relation         text    NOT NULL,
    mandatory        boolean NOT NULL DEFAULT false,
    approval_status  text    NOT NULL,
    rationale        text,
    record           jsonb   NOT NULL,
    PRIMARY KEY (package_id, kind, link_id),
    FOREIGN KEY (package_id, from_id) REFERENCES knowledge_unit (package_id, knowledge_id) ON DELETE CASCADE,
    FOREIGN KEY (package_id, to_id) REFERENCES knowledge_unit (package_id, knowledge_id) ON DELETE CASCADE,
    CHECK (from_id <> to_id),
    CHECK (NOT mandatory OR kind = 'PREREQUISITE')
);
CREATE INDEX knowledge_link_from ON knowledge_link (package_id, from_id);
CREATE INDEX knowledge_link_to ON knowledge_link (package_id, to_id);

-- Syllabus outcomes and where the package covers them.
CREATE TABLE syllabus_coverage (
    package_id           uuid   NOT NULL REFERENCES knowledge_package (id) ON DELETE CASCADE,
    objective_id         text   NOT NULL CHECK (length(objective_id) BETWEEN 1 AND 20),
    chapter_id           text   NOT NULL,
    subtopic_ids         text[] NOT NULL,
    knowledge_ids        text[] NOT NULL,
    qualification_level  text,
    coverage_status      text,
    verification_status  text,
    record               jsonb  NOT NULL,
    PRIMARY KEY (package_id, objective_id)
);
