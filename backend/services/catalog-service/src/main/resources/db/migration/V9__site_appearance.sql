-- Admin → Appearance (owner request, 29 Dec 2026): the site's colour, button shape, layout choices and logo. One row,
-- always there. The service also refuses a colour that white button text can't be read on.
CREATE TABLE catalog.site_appearance (
    id             smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    primary_color  text        NOT NULL DEFAULT '#0b3efb' CHECK (primary_color ~ '^#[0-9a-f]{6}$'),
    button_shape   text        NOT NULL DEFAULT 'ROUNDED' CHECK (button_shape IN ('SQUARE', 'ROUNDED', 'PILL')),
    page_width     text        NOT NULL DEFAULT 'STANDARD' CHECK (page_width IN ('STANDARD', 'WIDE')),
    chapter_layout text        NOT NULL DEFAULT 'LIST' CHECK (chapter_layout IN ('LIST', 'CARDS')),
    home_layout    text        NOT NULL DEFAULT 'SPLIT' CHECK (home_layout IN ('SPLIT', 'CENTERED')),
    -- null: the Edubito symbol that comes with the web app
    logo_key       text REFERENCES catalog.media_object (key),
    -- off for a logo that already has the name in it
    show_name      boolean     NOT NULL DEFAULT true,
    version        integer     NOT NULL DEFAULT 1,
    updated_at     timestamptz NOT NULL DEFAULT now(),
    updated_by     uuid,
    CONSTRAINT site_appearance_brand_shown CHECK (show_name OR logo_key IS NOT NULL)
);
INSERT INTO catalog.site_appearance DEFAULT VALUES;
