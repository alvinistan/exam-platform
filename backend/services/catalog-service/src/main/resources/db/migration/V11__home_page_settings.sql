-- Admin → Appearance: the home page's own colour (null: the main colour), and the students taught before there were
-- accounts, which the home page adds to the accounts it counts.
ALTER TABLE catalog.site_appearance
    ADD COLUMN home_color       text CHECK (home_color ~ '^#[0-9a-f]{6}$'),
    ADD COLUMN earlier_students integer NOT NULL DEFAULT 0 CHECK (earlier_students BETWEEN 0 AND 100000);
