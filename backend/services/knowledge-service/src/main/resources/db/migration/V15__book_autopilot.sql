-- Book autopilot: one start makes an exam from an approved, indexed book. The exam, its subject, its chapters (as
-- modules) and topics are created in the catalogue with the admin's own sign-in when the run starts; then a job writes
-- questions for every topic at a mix of difficulties, has them checked by the second model, and sends the ready ones
-- to the Free Public and Main banks as drafts. A person still reviews every question before students see it.
-- Ids of the catalogue's category, exam, subject, modules and topics are stored as given; this database doesn't own
-- them.
CREATE TABLE autopilot_run (
    id               uuid PRIMARY KEY,
    material_id      uuid        NOT NULL REFERENCES material (id),
    version_id       uuid        NOT NULL REFERENCES material_version (id),
    curriculum_id    uuid        NOT NULL REFERENCES curriculum (id),
    category_id      uuid        NOT NULL,
    exam_id          uuid        NOT NULL,
    exam_title       text        NOT NULL CHECK (length(btrim(exam_title)) BETWEEN 2 AND 160),
    subject_id       uuid        NOT NULL,
    per_topic        integer     NOT NULL CHECK (per_topic BETWEEN 1 AND 30),
    mix_simple       integer     NOT NULL CHECK (mix_simple BETWEEN 0 AND 100),
    mix_medium       integer     NOT NULL CHECK (mix_medium BETWEEN 0 AND 100),
    mix_hard         integer     NOT NULL CHECK (mix_hard BETWEEN 0 AND 100),
    public_percent   integer     NOT NULL CHECK (public_percent BETWEEN 0 AND 100),
    status           text        NOT NULL DEFAULT 'RUNNING'
                                 CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    job_id           uuid        REFERENCES job (id) ON DELETE SET NULL,
    error            text        CHECK (error IS NULL OR length(error) <= 2000),
    created_by       uuid        NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now(),
    finished_at      timestamptz,
    CHECK (mix_simple + mix_medium + mix_hard = 100),
    CHECK ((status = 'RUNNING') = (finished_at IS NULL))
);
CREATE INDEX autopilot_run_material_idx ON autopilot_run (material_id, created_at DESC);

-- One exam topic of a run. WAITING → WRITING → CHECKING → SENDING → DONE, or SKIPPED (nothing to write from) /
-- FAILED (the reason is kept; the rest of the run carries on).
CREATE TABLE autopilot_topic (
    id               uuid PRIMARY KEY,
    run_id           uuid        NOT NULL REFERENCES autopilot_run (id) ON DELETE CASCADE,
    position         integer     NOT NULL CHECK (position >= 0),
    section_id       uuid        NOT NULL, -- the book section it was made from (a later re-read may replace it)
    node_id          uuid        REFERENCES knowledge_node (id) ON DELETE SET NULL,
    module_id        uuid        NOT NULL,
    module_title     text        NOT NULL,
    topic_id         uuid        NOT NULL,
    topic_title      text        NOT NULL,
    stage            text        NOT NULL DEFAULT 'WAITING'
                                 CHECK (stage IN ('WAITING', 'WRITING', 'CHECKING', 'SENDING', 'DONE', 'SKIPPED', 'FAILED')),
    request_ids      uuid[]      NOT NULL DEFAULT '{}',
    written          integer     NOT NULL DEFAULT 0 CHECK (written >= 0),
    sent_public      integer     NOT NULL DEFAULT 0 CHECK (sent_public >= 0),
    sent_main        integer     NOT NULL DEFAULT 0 CHECK (sent_main >= 0),
    not_sent         integer     NOT NULL DEFAULT 0 CHECK (not_sent >= 0),
    note             text        CHECK (note IS NULL OR length(note) <= 2000),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    UNIQUE (run_id, position),
    UNIQUE (run_id, topic_id)
);
CREATE INDEX autopilot_topic_run_stage_idx ON autopilot_topic (run_id, stage);
