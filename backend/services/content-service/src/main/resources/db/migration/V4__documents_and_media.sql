-- Learning Phase 7 (DESIGN §3.5, §3.6): each section topic's lesson document, its versions, the events that move a
-- version between states, and lesson media. Phase 7 writes drafts only; submit, review and publish arrive in Phase 9,
-- but the states and their rules are set here so the data never needs reshaping.

-- Lesson media (ADR-012 design): an index row per file; the bytes live in the contentmedia volume and are served only
-- through short-lived signed URLs. Images are re-encoded on upload; PDFs are checked and served as downloads.
CREATE TABLE media_asset (
    key            text        PRIMARY KEY CHECK (key ~ '^[a-f0-9]{32}\.(png|jpg|pdf)$'),
    category_id    uuid        NOT NULL REFERENCES category_learning (category_id) ON DELETE CASCADE,
    content_type   text        NOT NULL CHECK (content_type IN ('image/png', 'image/jpeg', 'application/pdf')),
    size_bytes     integer     NOT NULL,
    sha256         bytea       NOT NULL CHECK (length(sha256) = 32),
    width          integer,
    height         integer,
    file_name      text        CHECK (file_name IS NULL OR length(file_name) BETWEEN 1 AND 200),
    alt_text       text        CHECK (alt_text IS NULL OR length(btrim(alt_text)) BETWEEN 1 AND 500),
    caption        text        CHECK (caption IS NULL OR length(caption) <= 1000),
    attribution    text        CHECK (attribution IS NULL OR length(attribution) <= 500),
    rights_status  text        NOT NULL DEFAULT 'UNKNOWN'
                               CHECK (rights_status IN ('OWNED', 'LICENSED', 'CC_BY', 'CC_BY_SA', 'CC_BY_NC_SA',
                                                        'PUBLIC_DOMAIN', 'UNKNOWN')),
    licence_note   text        CHECK (licence_note IS NULL OR length(licence_note) <= 1000),
    knowledge_ids  text[]      NOT NULL DEFAULT '{}',
    -- nobody has confirmed the picture is correct and may be used (generated diagrams are never assumed correct)
    review_status  text        NOT NULL DEFAULT 'UNCHECKED' CHECK (review_status IN ('UNCHECKED', 'CHECKED')),
    version        integer     NOT NULL DEFAULT 0,
    uploaded_by    uuid,
    updated_by     uuid,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    UNIQUE (key, category_id),
    -- images: at most 5 MB, with their size; PDFs: at most 10 MB, no size
    CHECK (CASE WHEN content_type = 'application/pdf'
                THEN size_bytes BETWEEN 1 AND 10485760 AND width IS NULL AND height IS NULL
                ELSE size_bytes BETWEEN 1 AND 5242880 AND coalesce(width, 0) BETWEEN 1 AND 4096
                     AND coalesce(height, 0) BETWEEN 1 AND 4096 END),
    -- the key's extension says what it is
    CHECK ((content_type = 'application/pdf') = (key LIKE '%.pdf'))
);
CREATE INDEX media_asset_category ON media_asset (category_id, created_at DESC);

-- One document per section topic.
CREATE TABLE content_document (
    id                    uuid        PRIMARY KEY,
    section_topic_id      uuid        NOT NULL UNIQUE,
    category_id           uuid        NOT NULL,
    created_by            uuid,
    created_at            timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id, category_id),
    FOREIGN KEY (section_topic_id) REFERENCES section_topic (id) ON DELETE CASCADE
);

CREATE TABLE document_version (
    id                     uuid        PRIMARY KEY,
    document_id            uuid        NOT NULL REFERENCES content_document (id) ON DELETE CASCADE,
    number                 integer     NOT NULL CHECK (number >= 1),
    status                 text        NOT NULL DEFAULT 'DRAFT'
                                       CHECK (status IN ('DRAFT', 'IN_REVIEW', 'APPROVED', 'PUBLISHED', 'SUPERSEDED',
                                                         'ARCHIVED', 'REJECTED')),
    -- a TipTap document checked against contracts/lesson-blocks.json on every write
    body                   jsonb       NOT NULL,
    body_text              text        NOT NULL DEFAULT '',
    -- the media the body uses, kept so a file in use can't be deleted
    media_keys             text[]      NOT NULL DEFAULT '{}',
    base_version_id        uuid        REFERENCES document_version (id) ON DELETE SET NULL,
    source_type            text        NOT NULL DEFAULT 'MANUAL' CHECK (source_type IN ('MANUAL', 'AI', 'IMPORT', 'MIXED')),
    -- filled from Phase 8 (knowledge-service generation requests)
    generation_request_ids uuid[]      NOT NULL DEFAULT '{}',
    prompt_refs            jsonb       NOT NULL DEFAULT '[]',
    model_refs             jsonb       NOT NULL DEFAULT '[]',
    knowledge_ids          text[]      NOT NULL DEFAULT '{}',
    package_version        text,
    cost_usd               numeric(12, 6) NOT NULL DEFAULT 0 CHECK (cost_usd >= 0),
    validation_status      text        NOT NULL DEFAULT 'NOT_CHECKED'
                                       CHECK (validation_status IN ('NOT_CHECKED', 'PASSED', 'WARNINGS', 'FAILED')),
    validation_report      jsonb       NOT NULL DEFAULT '[]',
    -- optimistic locking for autosave (If-Match)
    edit_version           integer     NOT NULL DEFAULT 0,
    created_by             uuid,
    updated_by             uuid,
    created_at             timestamptz NOT NULL DEFAULT now(),
    updated_at             timestamptz NOT NULL DEFAULT now(),
    UNIQUE (document_id, number),
    CHECK (jsonb_typeof(body) = 'object' AND body ->> 'type' = 'doc'),
    CHECK (octet_length(body::text) <= 524288),
    -- a version that failed its checks can't go to review
    CHECK (status <> 'IN_REVIEW' OR validation_status <> 'FAILED')
);
-- at most one draft and one published version per document
CREATE UNIQUE INDEX document_one_draft ON document_version (document_id) WHERE status = 'DRAFT';
CREATE UNIQUE INDEX document_one_published ON document_version (document_id) WHERE status = 'PUBLISHED';
CREATE INDEX document_version_media ON document_version USING gin (media_keys);

-- Only a draft's content changes. Other versions may only move between states (Phase 9), and a version that has left
-- DRAFT is deleted only with its whole category (purge sets content.purge for its transaction).
CREATE FUNCTION document_version_frozen() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.status <> 'DRAFT' AND coalesce(current_setting('content.purge', true), '') <> 'on' THEN
            RAISE EXCEPTION 'document version % is % and cannot be deleted', OLD.id, OLD.status;
        END IF;
        RETURN OLD;
    END IF;
    IF NEW.document_id <> OLD.document_id OR NEW.number <> OLD.number THEN
        RAISE EXCEPTION 'a document version keeps its document and number';
    END IF;
    IF OLD.status <> 'DRAFT' AND (NEW.body IS DISTINCT FROM OLD.body OR NEW.body_text IS DISTINCT FROM OLD.body_text
            OR NEW.media_keys IS DISTINCT FROM OLD.media_keys OR NEW.source_type IS DISTINCT FROM OLD.source_type
            OR NEW.generation_request_ids IS DISTINCT FROM OLD.generation_request_ids
            OR NEW.prompt_refs IS DISTINCT FROM OLD.prompt_refs OR NEW.model_refs IS DISTINCT FROM OLD.model_refs
            OR NEW.knowledge_ids IS DISTINCT FROM OLD.knowledge_ids
            OR NEW.package_version IS DISTINCT FROM OLD.package_version OR NEW.cost_usd IS DISTINCT FROM OLD.cost_usd
            OR NEW.validation_status IS DISTINCT FROM OLD.validation_status
            OR NEW.validation_report IS DISTINCT FROM OLD.validation_report) THEN
        RAISE EXCEPTION 'document version % is % and its content cannot change; save a new draft', OLD.id, OLD.status;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER document_version_frozen BEFORE UPDATE OR DELETE ON document_version
    FOR EACH ROW EXECUTE FUNCTION document_version_frozen();

-- Every change of a version's state, and creating and discarding drafts. Kept when a draft is discarded.
CREATE TABLE version_event (
    id              uuid        PRIMARY KEY,
    document_id     uuid        NOT NULL REFERENCES content_document (id) ON DELETE CASCADE,
    version_id      uuid        REFERENCES document_version (id) ON DELETE SET NULL,
    version_number  integer     NOT NULL CHECK (version_number >= 1),
    action          text        NOT NULL CHECK (action IN ('DRAFT_CREATED', 'DRAFT_DISCARDED', 'SUBMITTED', 'APPROVED',
                                                           'SENT_BACK', 'REJECTED', 'PUBLISHED', 'ROLLED_BACK',
                                                           'UNPUBLISHED')),
    from_status     text,
    to_status       text,
    note            text        CHECK (note IS NULL OR length(note) <= 2000),
    actor_id        uuid,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX version_event_document ON version_event (document_id, created_at);

CREATE FUNCTION version_event_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        -- the one change allowed: a discarded draft's link is cleared (ON DELETE SET NULL)
        IF NEW.version_id IS NULL AND OLD.version_id IS NOT NULL
           AND (to_jsonb(NEW) - 'version_id') = (to_jsonb(OLD) - 'version_id') THEN
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'version events are append-only';
    END IF;
    -- events go only with their document (a topic or category being removed)
    IF NOT EXISTS (SELECT 1 FROM content_document WHERE id = OLD.document_id) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'version events are append-only';
END $$;
CREATE TRIGGER version_event_append_only BEFORE UPDATE OR DELETE ON version_event
    FOR EACH ROW EXECUTE FUNCTION version_event_append_only();
