-- Learning Phase 10 (DESIGN §3.2, §3.7, §3.8, decisions D3 and D9): students' lesson progress and bookmarks, the
-- link from a subtopic to exam topics for Exam Practice, and this service's first outgoing events.

-- A topic with its category and with its subtopic, so progress stays in the topic's category and a bookmark's topic
-- always belongs to its subtopic (and follows it when moved).
ALTER TABLE section_topic ADD CONSTRAINT section_topic_id_category UNIQUE (id, category_id);
ALTER TABLE section_topic ADD CONSTRAINT section_topic_id_node UNIQUE (id, node_id);

-- A student finished a topic. version_number is the published version they read, so a newer one can say "updated
-- since you read it". Section and subtopic completion are counted from these rows, never stored.
CREATE TABLE topic_progress (
    student_id        uuid        NOT NULL,
    section_topic_id  uuid        NOT NULL,
    category_id       uuid        NOT NULL,
    version_number    integer     NOT NULL CHECK (version_number >= 1),
    completed_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (student_id, section_topic_id),
    FOREIGN KEY (section_topic_id, category_id) REFERENCES section_topic (id, category_id) ON DELETE CASCADE
);
CREATE INDEX topic_progress_topic ON topic_progress (section_topic_id);

-- A saved subtopic, or one topic on it.
CREATE TABLE bookmark (
    id                uuid        PRIMARY KEY,
    student_id        uuid        NOT NULL,
    category_id       uuid        NOT NULL,
    node_id           uuid        NOT NULL,
    section_topic_id  uuid,
    created_at        timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (node_id, category_id) REFERENCES learning_node (id, category_id) ON DELETE CASCADE,
    FOREIGN KEY (section_topic_id, node_id) REFERENCES section_topic (id, node_id) ON DELETE CASCADE ON UPDATE CASCADE
);
CREATE UNIQUE INDEX bookmark_once ON bookmark (student_id, node_id, coalesce(section_topic_id, node_id));
CREATE INDEX bookmark_student ON bookmark (student_id, created_at DESC);
CREATE INDEX bookmark_node ON bookmark (node_id);
CREATE INDEX bookmark_topic ON bookmark (section_topic_id) WHERE section_topic_id IS NOT NULL;

-- Exams a subtopic links to (catalogue ids, no FK across services). Copied when an admin links one and kept current
-- from catalog-service's event feed; an exam deleted from the catalogue takes its links with it.
CREATE TABLE linked_exam (
    exam_id      uuid        PRIMARY KEY,
    category_id  uuid        NOT NULL,
    title        text        NOT NULL CHECK (length(title) BETWEEN 1 AND 300),
    slug         text        NOT NULL CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    status       text        NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    modes        text[]      NOT NULL DEFAULT '{}',
    -- the catalogue's time for what is stored; older feed events never overwrite newer data
    as_of        timestamptz NOT NULL,
    UNIQUE (exam_id, category_id)
);

-- D3: a subtopic's exam topics. The exam is in the same catalogue category as the subtopic.
CREATE TABLE node_exam_topic (
    node_id      uuid        NOT NULL,
    category_id  uuid        NOT NULL,
    exam_id      uuid        NOT NULL,
    topic_id     uuid        NOT NULL,
    topic_title  text        NOT NULL CHECK (length(topic_title) BETWEEN 1 AND 300),
    position     integer     NOT NULL CHECK (position >= 0),
    created_by   uuid,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (node_id, exam_id, topic_id),
    FOREIGN KEY (node_id, category_id) REFERENCES learning_node (id, category_id) ON DELETE CASCADE,
    FOREIGN KEY (exam_id, category_id) REFERENCES linked_exam (exam_id, category_id) ON DELETE CASCADE
);
CREATE INDEX node_exam_topic_exam ON node_exam_topic (exam_id);

-- Reading catalog-service's feed (ADR-006): where we are, and the events already applied.
CREATE TABLE feed_cursor (
    source      text        PRIMARY KEY,
    last_seq    bigint      NOT NULL CHECK (last_seq >= 0),
    updated_at  timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE processed_event (
    event_id      uuid        PRIMARY KEY,
    source        text        NOT NULL,
    processed_at  timestamptz NOT NULL DEFAULT now()
);

-- Events this service publishes (ADR-006), read by other services from GET /internal/events. The first is
-- LessonTopicCompleted, for learning-service to use later.
CREATE TABLE outbox_event (
    seq             bigserial   PRIMARY KEY,
    id              uuid        NOT NULL UNIQUE,
    aggregate_type  text        NOT NULL,
    aggregate_id    text        NOT NULL,
    event_type      text        NOT NULL,
    payload         jsonb       NOT NULL,
    occurred_at     timestamptz NOT NULL DEFAULT now()
);
