-- content-service V3 (Learning Phase 5, DESIGN §3.4): each chapter's page layout, Scroll or Accordion. It changes
-- presentation only: the table links to nothing but its chapter and, for Accordion, the section that starts open, so
-- saving it can't touch documents, prompts, knowledge or versions.

CREATE TABLE display_setting (
    node_id                      uuid        PRIMARY KEY,
    category_id                  uuid        NOT NULL,
    -- null = use the category's default (the admin chose "Use category default")
    mode                         text        CHECK (mode IS NULL OR mode IN ('SCROLL', 'ACCORDION')),
    accordion_single_open        boolean,
    -- Accordion only: the section open when the page loads; null = the first one
    default_expanded_section_id  uuid,
    -- goes up by one on every save; shown as "version n"
    config_version               integer     NOT NULL DEFAULT 1 CHECK (config_version >= 1),
    updated_by                   uuid,
    updated_at                   timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (node_id, category_id) REFERENCES learning_node (id, category_id) ON DELETE CASCADE,
    -- deleting the section clears the choice, not the row
    FOREIGN KEY (default_expanded_section_id, category_id) REFERENCES section_definition (id, category_id)
        ON DELETE SET NULL (default_expanded_section_id)
);
