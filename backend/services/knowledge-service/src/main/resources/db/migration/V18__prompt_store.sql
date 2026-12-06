-- Learning Phase 6 (ADR-022 §4, DESIGN §5.2): the prompt store. Each learning section (by key) has a collection of
-- prompts; a prompt has a scope, and for one section and prompt key the most specific enabled prompt wins. Versions
-- are immutable; rollback points the prompt at an older one. Prompt text is administrator input and is treated as
-- untrusted: it renders through a small variable whitelist, and retrieval and access are decided before rendering.

CREATE TABLE prompt (
    id                   uuid        PRIMARY KEY,
    -- the content-service section key (learn, memory-booster, …); prompts follow the key, not a section row
    section_key          text        NOT NULL CHECK (section_key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND length(section_key) <= 40),
    key                  text        NOT NULL CHECK (key ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND length(key) <= 60),
    name                 text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 120),
    description          text        CHECK (description IS NULL OR length(description) <= 1000),
    -- most specific last: SUBTOPIC > CHAPTER > SUBJECT > QUALIFICATION > CURRICULUM > CATEGORY > GLOBAL
    scope_level          text        NOT NULL CHECK (scope_level IN ('GLOBAL', 'CATEGORY', 'CURRICULUM', 'QUALIFICATION',
                                                                     'SUBJECT', 'CHAPTER', 'SUBTOPIC')),
    category_id          uuid,
    -- CURRICULUM: a package code; QUALIFICATION: AS or A_LEVEL; SUBJECT, CHAPTER, SUBTOPIC: a lesson tree item id
    scope_ref            text        CHECK (scope_ref IS NULL OR length(scope_ref) BETWEEN 1 AND 60),
    enabled              boolean     NOT NULL DEFAULT true,
    status               text        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    current_version_id   uuid,
    -- "Customise": a copy made at a narrower scope; the broader prompt is never edited
    copied_from_id       uuid        REFERENCES prompt (id) ON DELETE SET NULL,
    -- ADMIN, or PACKAGE when imported from a knowledge package (with its code)
    source               text        NOT NULL DEFAULT 'ADMIN' CHECK (source IN ('ADMIN', 'PACKAGE')),
    source_package_code  text,
    version              integer     NOT NULL DEFAULT 0,
    created_by           uuid,
    updated_by           uuid,
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now(),
    -- only a GLOBAL prompt has no category, and only GLOBAL and CATEGORY prompts have no reference
    CHECK ((scope_level = 'GLOBAL') = (category_id IS NULL)),
    CHECK ((scope_level IN ('GLOBAL', 'CATEGORY')) = (scope_ref IS NULL)),
    CHECK (scope_level <> 'QUALIFICATION' OR scope_ref IN ('AS', 'A_LEVEL')),
    -- an archived prompt never takes part
    CHECK (status = 'ACTIVE' OR NOT enabled),
    CHECK ((source = 'PACKAGE') = (source_package_code IS NOT NULL))
);
CREATE UNIQUE INDEX prompt_identity ON prompt (section_key, key, scope_level,
    coalesce(category_id, '00000000-0000-0000-0000-000000000000'::uuid), coalesce(scope_ref, ''));
CREATE INDEX prompt_lookup ON prompt (category_id, section_key);

CREATE TABLE prompt_version (
    id                   uuid        PRIMARY KEY,
    prompt_id            uuid        NOT NULL REFERENCES prompt (id) ON DELETE CASCADE,
    number               integer     NOT NULL CHECK (number >= 1),
    -- may be missing only on imports waiting for their framework (P02); such a prompt can't be turned on
    system_instruction   text        CHECK (system_instruction IS NULL OR length(system_instruction) BETWEEN 1 AND 50000),
    user_template        text        NOT NULL CHECK (length(user_template) BETWEEN 1 AND 50000),
    -- the whitelisted variables the two texts use
    variables            text[]      NOT NULL DEFAULT '{}',
    output_format        text        NOT NULL DEFAULT 'LESSON_BLOCKS' CHECK (output_format IN ('LESSON_BLOCKS', 'JSON')),
    output_schema        jsonb,
    -- null = the category's GENERATION model
    model_id             uuid        REFERENCES ai_model (id),
    temperature          numeric(3, 2) CHECK (temperature IS NULL OR temperature BETWEEN 0 AND 2),
    max_output_tokens    integer     CHECK (max_output_tokens IS NULL OR max_output_tokens BETWEEN 256 AND 32000),
    max_output_chars     integer     CHECK (max_output_chars IS NULL OR max_output_chars BETWEEN 1000 AND 200000),
    knowledge_scope      text        NOT NULL DEFAULT 'TARGET_SUBTOPIC'
                                     CHECK (knowledge_scope IN ('TARGET_SUBTOPIC', 'WITHIN_CHAPTER', 'CROSS_CHAPTER',
                                                                'SYLLABUS_SYNTHESIS')),
    qualification_filter text        CHECK (qualification_filter IS NULL OR qualification_filter IN ('AS', 'A_LEVEL')),
    note                 text        CHECK (note IS NULL OR length(note) <= 1000),
    created_by           uuid,
    created_at           timestamptz NOT NULL DEFAULT now(),
    UNIQUE (prompt_id, number),
    UNIQUE (id, prompt_id),
    -- a JSON prompt says what shape it returns; a lesson-blocks prompt uses the fixed block contract
    CHECK ((output_format = 'JSON') = (output_schema IS NOT NULL))
);

-- the current version must be one of the prompt's own
ALTER TABLE prompt ADD CONSTRAINT prompt_current_version
    FOREIGN KEY (current_version_id, id) REFERENCES prompt_version (id, prompt_id) DEFERRABLE INITIALLY DEFERRED;

-- versions never change once saved (they go only when their prompt is deleted)
CREATE FUNCTION prompt_version_frozen() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'prompt versions are immutable; save a new version instead';
END $$;
CREATE TRIGGER prompt_version_frozen BEFORE UPDATE ON prompt_version
    FOR EACH ROW EXECUTE FUNCTION prompt_version_frozen();

-- Per-subtopic briefs for a prompt (the 67 P01 page prompts), keyed by the canonical subtopic id.
CREATE TABLE prompt_brief (
    prompt_id         uuid        NOT NULL REFERENCES prompt (id) ON DELETE CASCADE,
    node_external_id  text        NOT NULL CHECK (node_external_id ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,59}$'),
    text              text        NOT NULL CHECK (length(btrim(text)) BETWEEN 1 AND 20000),
    updated_by        uuid,
    updated_at        timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (prompt_id, node_external_id)
);
