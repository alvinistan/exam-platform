-- Admin → Appearance: a two-colour gradient for the home page's bands (home_color_end null: the automatic one, made from
-- home_color or the main colour), how much black is mixed into it, and how strong a tint of it lies behind the rest of the
-- page (both per cent, 0 = none). The limits keep the text readable.
ALTER TABLE catalog.site_appearance
    ADD COLUMN home_color_end text CHECK (home_color_end ~ '^#[0-9a-f]{6}$'),
    ADD COLUMN home_gradient  text     NOT NULL DEFAULT 'DIAGONAL' CHECK (home_gradient IN ('DIAGONAL', 'DOWN', 'ACROSS', 'GLOW')),
    ADD COLUMN home_darkness  smallint NOT NULL DEFAULT 0 CHECK (home_darkness BETWEEN 0 AND 60),
    ADD COLUMN home_tint      smallint NOT NULL DEFAULT 0 CHECK (home_tint BETWEEN 0 AND 12);

-- The owner's green (30 Dec 2026). A site whose administrators already saved a look of their own keeps it. The version
-- moves on, so browsers that hold the earlier answer fetch the new one.
ALTER TABLE catalog.site_appearance ALTER COLUMN primary_color SET DEFAULT '#0b6e4f';
UPDATE catalog.site_appearance
SET primary_color = '#0b6e4f', home_color = '#047857', home_color_end = '#064e3b', home_tint = 6,
    version = version + 1, updated_at = now()
WHERE version = 1 AND primary_color = '#0b3efb' AND home_color IS NULL;
