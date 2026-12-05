-- Exam categories as workspaces (e.g. Cambridge, Edexcel, Local Examinations, School Examinations). The categories
-- themselves are the catalogue's exam categories (catalog-service owns them); this service keeps their id only, never a
-- copy of the category. Each curriculum can belong to one category, and each category can have its own AI settings.

ALTER TABLE curriculum ADD COLUMN category_id uuid;
CREATE INDEX curriculum_category_idx ON curriculum (category_id);

-- What a category changes for AI work. A model left empty means "use the site-wide choice in AI settings".
-- Notes are quoted into the prompts as preferences: the fixed rules always apply.
CREATE TABLE category_setting (
    category_id          uuid PRIMARY KEY,
    generation_model_id  uuid        REFERENCES ai_model (id) ON DELETE SET NULL,
    validation_model_id  uuid        REFERENCES ai_model (id) ON DELETE SET NULL,
    -- as on the site-wide setting: the checker may come from the writer's provider only when allowed
    allow_same_provider  boolean     NOT NULL DEFAULT false,
    CHECK (validation_model_id IS NULL OR generation_model_id IS NULL OR validation_model_id <> generation_model_id),
    writer_instructions  text        CHECK (writer_instructions IS NULL OR length(writer_instructions) <= 2000),
    checker_instructions text        CHECK (checker_instructions IS NULL OR length(checker_instructions) <= 2000),
    -- guidance for admins working in this category (shown on its page, never sent to AI)
    guidance             text        CHECK (guidance IS NULL OR length(guidance) <= 20000),
    version              integer     NOT NULL DEFAULT 1,
    updated_by           uuid,
    updated_at           timestamptz NOT NULL DEFAULT now()
);
