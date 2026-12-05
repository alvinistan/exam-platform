-- content-service V1 (Learning Phase 2, ADR-021): per-category Learning settings, the levels a category's tree uses,
-- the lesson tree itself, and the audit log. Categories belong to catalog-service; their ids are stored without a
-- foreign key (ADR-003). Sections, documents and display settings arrive in later migrations (docs/learning/DESIGN.md §8).

CREATE FUNCTION forbid_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
END $$;

-- One row per catalogue category that uses Learning.
CREATE TABLE category_learning (
    category_id                    uuid PRIMARY KEY,
    enabled                        boolean     NOT NULL DEFAULT false,
    -- the first N published chapters of every subject are free to signed-in students (owner, 5 Dec 2026)
    free_chapter_count             integer     NOT NULL DEFAULT 1 CHECK (free_chapter_count BETWEEN 0 AND 50),
    default_display_mode           text        NOT NULL DEFAULT 'SCROLL' CHECK (default_display_mode IN ('SCROLL', 'ACCORDION')),
    default_accordion_single_open  boolean     NOT NULL DEFAULT false,
    version                        integer     NOT NULL DEFAULT 0,
    created_by                     uuid,
    updated_by                     uuid,
    created_at                     timestamptz NOT NULL DEFAULT now(),
    updated_at                     timestamptz NOT NULL DEFAULT now()
);

-- The levels of a category's tree, top first: for example Subject → Chapter → Subtopic, or Grade → Unit. Names are
-- data. The deepest level holds the learning sections; one level (that one or above it) is the "chapter" level, where
-- the free rule and the Scroll / Accordion setting apply.
CREATE TABLE node_type (
    id                      uuid PRIMARY KEY,
    category_id             uuid        NOT NULL REFERENCES category_learning (category_id) ON DELETE CASCADE,
    depth                   integer     NOT NULL CHECK (depth BETWEEN 0 AND 5),
    parent_type_id          uuid        REFERENCES node_type (id),
    key                     text        NOT NULL CHECK (key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND length(key) <= 40),
    name                    text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 60),
    plural_name             text        NOT NULL CHECK (length(btrim(plural_name)) BETWEEN 1 AND 60),
    holds_display_settings  boolean     NOT NULL DEFAULT false,
    holds_sections          boolean     NOT NULL DEFAULT false,
    created_at              timestamptz NOT NULL DEFAULT now(),
    updated_at              timestamptz NOT NULL DEFAULT now(),
    UNIQUE (category_id, key),
    UNIQUE (category_id, depth),
    -- the top level has no parent; every other level has one
    CHECK ((depth = 0) = (parent_type_id IS NULL))
);
CREATE UNIQUE INDEX node_type_one_section_level ON node_type (category_id) WHERE holds_sections;
CREATE UNIQUE INDEX node_type_one_chapter_level ON node_type (category_id) WHERE holds_display_settings;

-- The lesson tree. A node's level must be the child of its parent's level (checked by the service).
CREATE TABLE learning_node (
    id             uuid PRIMARY KEY,
    category_id    uuid        NOT NULL REFERENCES category_learning (category_id) ON DELETE CASCADE,
    type_id        uuid        NOT NULL REFERENCES node_type (id),
    parent_id      uuid        REFERENCES learning_node (id),
    title          text        NOT NULL CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    slug           text        NOT NULL CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND length(slug) <= 80),
    description    text        CHECK (description IS NULL OR length(description) <= 2000),
    position       integer     NOT NULL CHECK (position >= 0),
    -- canonical id from a knowledge package, e.g. C01 or C01-S02 (ADR-022)
    external_id    text        CHECK (external_id IS NULL OR (length(btrim(external_id)) BETWEEN 1 AND 60)),
    state          text        NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'PUBLISHED', 'HIDDEN', 'ARCHIVED')),
    -- null = follow the category's free rule; true = always free; false = always needs a plan
    free_override  boolean,
    version        integer     NOT NULL DEFAULT 0,
    created_by     uuid,
    updated_by     uuid,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    CHECK (parent_id IS NULL OR parent_id <> id)
);
CREATE UNIQUE INDEX learning_node_sibling_slug
    ON learning_node (category_id, COALESCE(parent_id, '00000000-0000-0000-0000-000000000000'::uuid), slug);
CREATE UNIQUE INDEX learning_node_external_id ON learning_node (category_id, external_id) WHERE external_id IS NOT NULL;
CREATE INDEX learning_node_children ON learning_node (category_id, parent_id, position);
CREATE INDEX learning_node_parent ON learning_node (parent_id);

-- Append-only record of administrative changes.
CREATE TABLE audit_event (
    id              uuid PRIMARY KEY,
    actor_id        uuid,
    action          text        NOT NULL,
    target_type     text        NOT NULL,
    target_id       text,
    summary         jsonb       NOT NULL DEFAULT '{}'::jsonb,
    correlation_id  text,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_event_time_idx ON audit_event (created_at DESC);
CREATE TRIGGER audit_event_append_only BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION forbid_change();
