-- Learning: a third page layout, Tabs (owner request, 7 Dec 2026): a subtopic page shows one section at a time, chosen
-- from a row of tabs, instead of every section one after another (Scroll) or opening and closing (Accordion).

ALTER TABLE category_learning DROP CONSTRAINT category_learning_default_display_mode_check;
ALTER TABLE category_learning ADD CONSTRAINT category_learning_default_display_mode_check
    CHECK (default_display_mode IN ('SCROLL', 'ACCORDION', 'TABS'));

ALTER TABLE display_setting DROP CONSTRAINT display_setting_mode_check;
ALTER TABLE display_setting ADD CONSTRAINT display_setting_mode_check
    CHECK (mode IS NULL OR mode IN ('SCROLL', 'ACCORDION', 'TABS'));

-- Tabs is the default from now on. Categories still on the original default (Scroll) move to Tabs; a chapter an admin
-- set to a layout of its own keeps it, and an admin can choose Scroll again in Admin → Learning.
ALTER TABLE category_learning ALTER COLUMN default_display_mode SET DEFAULT 'TABS';
UPDATE category_learning SET default_display_mode = 'TABS', updated_at = now() WHERE default_display_mode = 'SCROLL';
