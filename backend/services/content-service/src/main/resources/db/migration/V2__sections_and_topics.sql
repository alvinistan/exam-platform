-- content-service V2 (Learning Phase 4, DESIGN §3.3): learning sections, their overrides on tree items, and the topics
-- inside each section of a subtopic. Section names, order and visibility are data; nothing about them is in code.

-- Lets sections, overrides and topics prove they belong to the same category as their tree item.
ALTER TABLE learning_node ADD CONSTRAINT learning_node_id_category UNIQUE (id, category_id);

-- A category's learning sections (Learn, Memory Booster, …). Rows with no category are the global templates that a
-- category copies when Learning is set up; the admin then renames, reorders, turns off, deletes or adds sections.
CREATE TABLE section_definition (
    id               uuid PRIMARY KEY,
    category_id      uuid        REFERENCES category_learning (category_id) ON DELETE CASCADE,
    -- also the key of the section's prompt collection (ADR-022); fixed once created
    key              text        NOT NULL CHECK (key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND length(key) <= 40),
    name             text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 60),
    description      text        CHECK (description IS NULL OR length(description) <= 500),
    icon_key         text        NOT NULL DEFAULT 'book-open' CHECK (icon_key ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    position         integer     NOT NULL CHECK (position >= 0),
    -- off = hidden everywhere in this category, whatever the overrides say
    enabled          boolean     NOT NULL DEFAULT true,
    -- false = a working section only admins see
    student_visible  boolean     NOT NULL DEFAULT true,
    -- the blocks a document in this section may use (contracts/lesson-blocks.json)
    content_types    text[]      NOT NULL CHECK (cardinality(content_types) >= 1 AND content_types <@ ARRAY['heading',
                         'paragraph', 'list', 'table', 'image', 'equation', 'callout', 'summary', 'divider', 'question',
                         'download']::text[]),
    version          integer     NOT NULL DEFAULT 0,
    created_by       uuid,
    updated_by       uuid,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id, category_id)
);
CREATE UNIQUE INDEX section_definition_key ON section_definition (category_id, key) WHERE category_id IS NOT NULL;
CREATE UNIQUE INDEX section_definition_template_key ON section_definition (key) WHERE category_id IS NULL;
CREATE INDEX section_definition_category ON section_definition (category_id, position);

-- A subject, chapter or subtopic changing a section for everything below it. Null = inherit from above.
CREATE TABLE section_override (
    node_id      uuid        NOT NULL,
    section_id   uuid        NOT NULL,
    category_id  uuid        NOT NULL,
    enabled      boolean,
    position     integer     CHECK (position IS NULL OR position >= 0),
    name         text        CHECK (name IS NULL OR length(btrim(name)) BETWEEN 1 AND 60),
    updated_by   uuid,
    updated_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (node_id, section_id),
    FOREIGN KEY (node_id, category_id) REFERENCES learning_node (id, category_id) ON DELETE CASCADE,
    FOREIGN KEY (section_id, category_id) REFERENCES section_definition (id, category_id) ON DELETE CASCADE,
    -- an override that changes nothing is not stored
    CHECK (enabled IS NOT NULL OR position IS NOT NULL OR name IS NOT NULL)
);
CREATE INDEX section_override_section ON section_override (section_id);

-- The topics inside one section of one subtopic, for example Learn → Core Explanation, Key Concepts. Free text.
CREATE TABLE section_topic (
    id               uuid PRIMARY KEY,
    node_id          uuid        NOT NULL,
    section_id       uuid        NOT NULL,
    category_id      uuid        NOT NULL,
    title            text        NOT NULL CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    description      text        CHECK (description IS NULL OR length(description) <= 2000),
    position         integer     NOT NULL CHECK (position >= 0),
    enabled          boolean     NOT NULL DEFAULT true,
    student_visible  boolean     NOT NULL DEFAULT true,
    version          integer     NOT NULL DEFAULT 0,
    created_by       uuid,
    updated_by       uuid,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (node_id, category_id) REFERENCES learning_node (id, category_id) ON DELETE CASCADE,
    -- a section with topics can't be deleted (the service says so first)
    FOREIGN KEY (section_id, category_id) REFERENCES section_definition (id, category_id)
);
CREATE INDEX section_topic_node ON section_topic (node_id, section_id, position);
CREATE INDEX section_topic_section ON section_topic (section_id);

-- The nine default sections, as data (components P01–P09 of the Cambridge package; P10 Final Audit is a review
-- step, not a section). Every block type is allowed until the admin narrows it.
INSERT INTO section_definition (id, category_id, key, name, description, icon_key, position, content_types) VALUES
    ('019a0000-0000-7000-8000-000000000001', NULL, 'learn', 'Learn',
     'The subtopic''s ideas, explained step by step.', 'book-open', 0, ARRAY['heading', 'paragraph', 'list', 'table',
     'image', 'equation', 'callout', 'summary', 'divider', 'question', 'download']),
    ('019a0000-0000-7000-8000-000000000002', NULL, 'memory-booster', 'Memory Booster',
     'Quick retrieval of the facts, terms and steps worth remembering.', 'brain', 1, ARRAY['heading', 'paragraph',
     'list', 'table', 'image', 'equation', 'callout', 'summary', 'divider', 'question', 'download']),
    ('019a0000-0000-7000-8000-000000000003', NULL, 'dont-confuse', 'Don''t Confuse',
     'Side-by-side contrasts of ideas that are easy to mix up.', 'split', 2, ARRAY['heading', 'paragraph', 'list',
     'table', 'image', 'equation', 'callout', 'summary', 'divider', 'question', 'download']),
    ('019a0000-0000-7000-8000-000000000004', NULL, 'image-challenge', 'Image Challenge',
     'Work with diagrams, drawings and real observations.', 'image', 3, ARRAY['heading', 'paragraph', 'list', 'table',
     'image', 'equation', 'callout', 'summary', 'divider', 'question', 'download']),
    ('019a0000-0000-7000-8000-000000000005', NULL, 'calculation-master', 'Calculation Master',
     'Worked calculations, units and precision.', 'calculator', 4, ARRAY['heading', 'paragraph', 'list', 'table',
     'image', 'equation', 'callout', 'summary', 'divider', 'question', 'download']),
    ('019a0000-0000-7000-8000-000000000006', NULL, 'practical-master', 'Practical Master',
     'Methods, controls, results and error analysis for practical work.', 'flask-conical', 5, ARRAY['heading',
     'paragraph', 'list', 'table', 'image', 'equation', 'callout', 'summary', 'divider', 'question', 'download']),
    ('019a0000-0000-7000-8000-000000000007', NULL, 'active-recall', 'Active Recall',
     'Recall and explain without notes.', 'repeat', 6, ARRAY['heading', 'paragraph', 'list', 'table', 'image',
     'equation', 'callout', 'summary', 'divider', 'question', 'download']),
    ('019a0000-0000-7000-8000-000000000008', NULL, 'exam-practice', 'Exam Practice',
     'Exam-style questions with marking points.', 'clipboard-check', 7, ARRAY['heading', 'paragraph', 'list', 'table',
     'image', 'equation', 'callout', 'summary', 'divider', 'question', 'download']),
    ('019a0000-0000-7000-8000-000000000009', NULL, 'mistake-revision', 'Mistake Revision',
     'Common mistakes, revisited in a new context.', 'rotate-ccw', 8, ARRAY['heading', 'paragraph', 'list', 'table',
     'image', 'equation', 'callout', 'summary', 'divider', 'question', 'download']);

-- Categories set up before this migration get their own copy of the templates, as new ones do on setup.
INSERT INTO section_definition (id, category_id, key, name, description, icon_key, position, enabled, student_visible,
                                content_types)
SELECT gen_random_uuid(), c.category_id, t.key, t.name, t.description, t.icon_key, t.position, t.enabled,
       t.student_visible, t.content_types
  FROM category_learning c CROSS JOIN section_definition t
 WHERE t.category_id IS NULL;
