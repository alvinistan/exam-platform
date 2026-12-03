-- AI-written questions (AI extension Phase 9, ADR-020). knowledge-service sends a draft only after an independent
-- check agreed with its answer, or an administrator settled the answer. It arrives as an ordinary DRAFT question in the
-- chosen bank, with this record of where it came from. A person must move it to REVIEWED before it can be published.

CREATE TABLE catalog.ai_provenance (
    -- knowledge-service's draft id: sending the same draft twice finds this row instead of making a second question
    generated_question_id uuid PRIMARY KEY,
    bank                  text        NOT NULL CHECK (bank IN ('TRIAL', 'MAIN')),
    question_id           uuid        NOT NULL,
    UNIQUE (bank, question_id),
    request_id            uuid        NOT NULL,
    category_id           uuid,
    -- what it was written from: topic, curriculum, and the pages it cites [{title, pageFrom, pageTo}]
    topic_name            text        NOT NULL,
    curriculum            text        NOT NULL,
    evidence              jsonb       NOT NULL CHECK (jsonb_typeof(evidence) = 'array' AND jsonb_array_length(evidence) >= 1),
    writer_model          text        NOT NULL,
    writer_prompt         text        NOT NULL,
    checker_model         text,
    checker_prompt        text,
    check_status          text        CHECK (check_status IS NULL OR check_status IN
                                             ('PASS', 'PASS_WITH_WARNINGS', 'NEEDS_REVIEW', 'INSUFFICIENT_EVIDENCE')),
    check_reasons         jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(check_reasons) = 'array'),
    checker_answer        text        CHECK (checker_answer IS NULL OR checker_answer ~ '^[A-E]$'),
    checker_quote         text,
    quote_found           boolean     NOT NULL DEFAULT false,
    -- WRITER: the writing model's answer, confirmed by the check. ADMIN: settled by an administrator.
    answer_source         text        NOT NULL CHECK (answer_source IN ('WRITER', 'ADMIN')),
    answer_note           text,
    -- only drafts whose answer was confirmed by the check, or settled by an administrator, are accepted
    CHECK (answer_source = 'ADMIN' OR check_status IN ('PASS', 'PASS_WITH_WARNINGS')),
    sent_by               uuid        NOT NULL,
    sent_at               timestamptz NOT NULL DEFAULT now(),
    -- the last review decision by a person
    reviewed_by           uuid,
    reviewed_at           timestamptz,
    review_note           text        CHECK (review_note IS NULL OR length(review_note) <= 1000),
    CHECK ((reviewed_by IS NULL) = (reviewed_at IS NULL)),
    -- sent back by a reviewer: an administrator must change it before it is reviewed again
    needs_changes         boolean     NOT NULL DEFAULT false,
    CHECK (NOT needs_changes OR review_note IS NOT NULL)
);
CREATE INDEX ai_provenance_sent_idx ON catalog.ai_provenance (sent_at DESC);
CREATE INDEX ai_provenance_category_idx ON catalog.ai_provenance (category_id);
