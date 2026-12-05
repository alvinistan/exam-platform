-- Material library (AI extension Phase 3, spec section 4).
-- Administrators upload textbooks, notes, papers, mark schemes and images, sorted by curriculum. Every file is kept as
-- a version, so a corrected edition never overwrites the old one. Uploading does NOT approve anything: the approval
-- state is set in Phase 4, after a document has been processed and its structure reviewed.

-- One subject of one exam board and level, e.g. "Cambridge International / AS & A Level / Biology (9700)".
-- Configured by admins, never hardcoded.
CREATE TABLE curriculum (
    id            uuid PRIMARY KEY,
    board         text        NOT NULL CHECK (length(btrim(board)) BETWEEN 2 AND 120),
    level         text        NOT NULL CHECK (length(btrim(level)) BETWEEN 1 AND 120),
    subject       text        NOT NULL CHECK (length(btrim(subject)) BETWEEN 2 AND 120),
    subject_code  text        CHECK (subject_code IS NULL OR length(btrim(subject_code)) BETWEEN 1 AND 40),
    status        text        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    version       integer     NOT NULL DEFAULT 0,
    created_by    uuid,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);

-- The same board + level + subject (+ code) can't be added twice, whatever the capitals or spaces.
CREATE UNIQUE INDEX curriculum_unique_idx ON curriculum (
    lower(btrim(board)), lower(btrim(level)), lower(btrim(subject)), lower(coalesce(btrim(subject_code), '')));

CREATE TABLE material (
    id                  uuid PRIMARY KEY,
    curriculum_id       uuid        NOT NULL REFERENCES curriculum (id),
    title               text        NOT NULL CHECK (length(btrim(title)) BETWEEN 2 AND 200),
    material_type       text        NOT NULL CHECK (material_type IN (
                            'TEXTBOOK', 'NOTES', 'SYLLABUS', 'PAST_PAPER', 'MODEL_PAPER', 'MARK_SCHEME',
                            'ANSWER_SCRIPT', 'QUESTION_BANK', 'IMAGE', 'OTHER')),
    author              text        CHECK (author IS NULL OR length(author) <= 200),
    publisher           text        CHECK (publisher IS NULL OR length(publisher) <= 200),
    edition             text        CHECK (edition IS NULL OR length(edition) <= 60),
    publication_year    integer     CHECK (publication_year IS NULL OR publication_year BETWEEN 1900 AND 2100),
    -- Where the file came from and the right to use it (client decision D5): both are required.
    source              text        NOT NULL CHECK (length(btrim(source)) BETWEEN 2 AND 500),
    licence             text        NOT NULL CHECK (length(btrim(licence)) BETWEEN 2 AND 500),
    notes               text        CHECK (notes IS NULL OR length(notes) <= 2000),
    status              text        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    -- Only APPROVED material may ever be used for official question generation (set in Phase 4).
    approval_status     text        NOT NULL DEFAULT 'PENDING' CHECK (approval_status IN ('PENDING', 'APPROVED', 'REJECTED')),
    current_version_no  integer     NOT NULL DEFAULT 1 CHECK (current_version_no >= 1),
    version             integer     NOT NULL DEFAULT 0,
    created_by          uuid,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX material_curriculum_idx ON material (curriculum_id, status);
CREATE INDEX material_list_idx ON material (updated_at DESC, id DESC);

CREATE TABLE material_version (
    id                 uuid PRIMARY KEY,
    material_id        uuid        NOT NULL REFERENCES material (id),
    version_no         integer     NOT NULL CHECK (version_no >= 1),
    -- Random key chosen by the server; never derived from the uploaded file name.
    storage_key        text        NOT NULL UNIQUE CHECK (storage_key ~ '^[a-f0-9]{32}\.(pdf|docx|pptx|png|jpg|webp)$'),
    original_filename  text        NOT NULL CHECK (length(original_filename) BETWEEN 1 AND 255),
    file_type          text        NOT NULL CHECK (file_type IN ('PDF', 'DOCX', 'PPTX', 'PNG', 'JPEG', 'WEBP')),
    size_bytes         bigint      NOT NULL CHECK (size_bytes > 0),
    sha256             text        NOT NULL CHECK (sha256 ~ '^[a-f0-9]{64}$'),
    -- Document processing (Phase 4) moves this along; until then a version stays UPLOADED.
    processing_status  text        NOT NULL DEFAULT 'UPLOADED'
                                   CHECK (processing_status IN ('UPLOADED', 'QUEUED', 'PROCESSING', 'COMPLETED', 'FAILED')),
    processing_error   text        CHECK (processing_error IS NULL OR length(processing_error) <= 2000),
    uploaded_by        uuid,
    uploaded_at        timestamptz NOT NULL DEFAULT now(),
    UNIQUE (material_id, version_no)
);

-- The same file can't be in the library twice (duplicate detection). Also stops two uploads of one file racing.
CREATE UNIQUE INDEX material_version_sha256_idx ON material_version (sha256);
