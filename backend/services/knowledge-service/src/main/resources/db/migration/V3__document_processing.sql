-- Document processing and review (AI extension Phase 4, spec section 5).
-- Each file version is read into pages of text (OCR only for pages without a text layer) and a proposed structure of
-- chapters, topics and subtopics. An admin reviews the structure; only then can the material be approved.

-- Approval is recorded with who and when. Only an approved material may be used for official question generation.
ALTER TABLE material
    ADD COLUMN approved_by  uuid,
    ADD COLUMN approved_at  timestamptz,
    ADD COLUMN review_note  text CHECK (review_note IS NULL OR length(review_note) <= 1000),
    ADD CONSTRAINT material_approved_has_time CHECK ((approval_status = 'APPROVED') = (approved_at IS NOT NULL)),
    ADD CONSTRAINT material_rejected_has_note CHECK (approval_status <> 'REJECTED' OR review_note IS NOT NULL);

-- What reading a version found. warnings: short plain messages for the admin (e.g. "12 scanned pages couldn't be read").
ALTER TABLE material_version
    ADD COLUMN page_count        integer CHECK (page_count IS NULL OR page_count >= 0),
    ADD COLUMN text_page_count   integer CHECK (text_page_count IS NULL OR text_page_count >= 0),
    ADD COLUMN ocr_page_count    integer CHECK (ocr_page_count IS NULL OR ocr_page_count >= 0),
    ADD COLUMN unread_page_count integer CHECK (unread_page_count IS NULL OR unread_page_count >= 0),
    ADD COLUMN warnings          jsonb   NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(warnings) = 'array'),
    -- How many times reading was started; part of the job's idempotency key, so "read again" is a new job.
    ADD COLUMN processing_runs   integer NOT NULL DEFAULT 0 CHECK (processing_runs >= 0),
    ADD COLUMN processed_at      timestamptz;

-- The text of each page (for Word files: each part of about 3,000 characters). Used by retrieval in Phase 5.
CREATE TABLE document_page (
    version_id  uuid    NOT NULL REFERENCES material_version (id) ON DELETE CASCADE,
    page_no     integer NOT NULL CHECK (page_no >= 1),
    text        text    NOT NULL CHECK (length(text) <= 200000),
    char_count  integer NOT NULL CHECK (char_count >= 0),
    ocr         boolean NOT NULL DEFAULT false,
    PRIMARY KEY (version_id, page_no)
);

-- The proposed and reviewed structure: level 1 = chapter, 2 = topic, 3 = subtopic.
CREATE TABLE document_section (
    id             uuid PRIMARY KEY,
    version_id     uuid        NOT NULL REFERENCES material_version (id) ON DELETE CASCADE,
    parent_id      uuid        REFERENCES document_section (id) ON DELETE CASCADE,
    position       integer     NOT NULL CHECK (position >= 0),
    level          smallint    NOT NULL CHECK (level BETWEEN 1 AND 3),
    title          text        NOT NULL CHECK (length(btrim(title)) BETWEEN 1 AND 300),
    -- What the reader found, kept when an admin renames it.
    original_title text        CHECK (original_title IS NULL OR length(original_title) <= 300),
    page_from      integer     CHECK (page_from IS NULL OR page_from >= 1),
    page_to        integer     CHECK (page_to IS NULL OR page_to >= 1),
    -- OUTLINE: the PDF's bookmarks; HEADING: a heading found in the text; SLIDE: a slide title; MANUAL: added by an admin.
    origin         text        NOT NULL CHECK (origin IN ('OUTLINE', 'HEADING', 'SLIDE', 'MANUAL')),
    review_status  text        NOT NULL DEFAULT 'PROPOSED'
                               CHECK (review_status IN ('PROPOSED', 'APPROVED', 'REJECTED', 'MERGED')),
    merged_into    uuid        REFERENCES document_section (id) ON DELETE CASCADE,
    reviewed_by    uuid,
    reviewed_at    timestamptz,
    version        integer     NOT NULL DEFAULT 0,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    CHECK (page_to IS NULL OR page_from IS NULL OR page_to >= page_from),
    CHECK ((review_status = 'MERGED') = (merged_into IS NOT NULL)),
    CHECK (parent_id IS NULL OR parent_id <> id),
    CHECK (merged_into IS NULL OR merged_into <> id)
);

CREATE INDEX document_section_version_idx ON document_section (version_id, position);
CREATE INDEX document_section_parent_idx ON document_section (parent_id);
