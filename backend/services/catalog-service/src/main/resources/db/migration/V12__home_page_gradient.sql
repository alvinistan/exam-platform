-- Admin → Appearance: a two-colour gradient for the home page's bands (home_color_end null: the automatic one, made from
-- home_color or the main colour), and a light tint of the same colours behind the rest of the page.
ALTER TABLE catalog.site_appearance
    ADD COLUMN home_color_end text CHECK (home_color_end ~ '^#[0-9a-f]{6}$'),
    ADD COLUMN home_gradient  text    NOT NULL DEFAULT 'DIAGONAL' CHECK (home_gradient IN ('DIAGONAL', 'DOWN', 'ACROSS', 'GLOW')),
    ADD COLUMN home_tint      boolean NOT NULL DEFAULT false;
