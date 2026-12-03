-- Independent answer checks (AI extension Phase 8, spec section 9). A second model, chosen for VALIDATION, answers
-- each draft blind (it is not shown the writer's answer or explanation) from the pages the draft cites. Fixed rules,
-- not the AI, turn its reply into a status. Every check is kept; the newest one is the question's current result.
-- AI checking is not proof: a person still reviews every question (Phase 9).

CREATE TABLE validation_report (
    id              uuid PRIMARY KEY,
    question_id     uuid        NOT NULL REFERENCES generated_question (id) ON DELETE CASCADE,
    request_id      uuid        NOT NULL REFERENCES generation_request (id) ON DELETE CASCADE,
    job_id          uuid        REFERENCES job (id) ON DELETE SET NULL,
    -- the checking model as it was when it ran, and whether it came from the writer's provider (only when allowed)
    model_id        uuid        REFERENCES ai_model (id) ON DELETE SET NULL,
    model_name      text        NOT NULL,
    provider        text        NOT NULL,
    writer_model    text,
    same_provider   boolean     NOT NULL,
    prompt_version  text        NOT NULL,
    status          text        NOT NULL
                                CHECK (status IN ('PASS', 'PASS_WITH_WARNINGS', 'NEEDS_REVIEW', 'FAIL', 'INSUFFICIENT_EVIDENCE')),
    -- the writer's answer when the check ran, and the checker's own answer
    proposed_answer text        NOT NULL CHECK (proposed_answer ~ '^[A-E]$'),
    checker_answer  text        CHECK (checker_answer IS NULL OR checker_answer ~ '^[A-E]$'),
    -- worked out from the two answers, never taken from the AI
    agrees          boolean     NOT NULL,
    CHECK (agrees = coalesce(checker_answer = proposed_answer, false)),
    confidence      text        CHECK (confidence IS NULL OR confidence IN ('LOW', 'MEDIUM', 'HIGH')),
    supported       boolean,
    -- the words the checker says prove the answer, and whether they really are in the cited pages
    quote           text        CHECK (quote IS NULL OR length(quote) <= 1000),
    quote_found     boolean     NOT NULL DEFAULT false,
    issues          jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(issues) = 'array'),
    -- why the rules gave this status, in plain words
    reasons         jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(reasons) = 'array'),
    -- a pass always means the two models agree; a clean pass also needs the proof found in the material
    CHECK (status NOT IN ('PASS', 'PASS_WITH_WARNINGS') OR agrees),
    CHECK (status <> 'PASS' OR quote_found),
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX validation_report_question_idx ON validation_report (question_id, created_at DESC);
CREATE INDEX validation_report_job_idx ON validation_report (job_id);

-- An admin can settle the answer (after a disagreement, for example): the writer's answer is then no longer the
-- only source.
ALTER TABLE generated_question
    ADD COLUMN answer_source     text        NOT NULL DEFAULT 'WRITER' CHECK (answer_source IN ('WRITER', 'ADMIN')),
    ADD COLUMN answer_decided_by uuid,
    ADD COLUMN answer_decided_at timestamptz,
    ADD COLUMN answer_note       text        CHECK (answer_note IS NULL OR length(answer_note) <= 1000),
    ADD CONSTRAINT generated_question_answer_decided CHECK ((answer_source = 'ADMIN') = (answer_decided_at IS NOT NULL));

-- The latest checking run of a request.
ALTER TABLE generation_request
    ADD COLUMN check_status     text  CHECK (check_status IS NULL
                                             OR check_status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    ADD COLUMN check_job_id     uuid  REFERENCES job (id) ON DELETE SET NULL,
    ADD COLUMN check_model_name text,
    ADD COLUMN check_warnings   jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(check_warnings) = 'array'),
    ADD COLUMN check_error      text  CHECK (check_error IS NULL OR length(check_error) <= 1000);
