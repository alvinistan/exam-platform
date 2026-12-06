-- Learning Phase 5 (ADR-021 §4, DESIGN §4): whether a plan also unlocks the paid chapters of the Learn area, for every
-- category or for chosen ones. Existing plans and entitlements get NONE, so nothing anyone bought changes (owner's
-- decision D8); an administrator turns Learning on per plan. As with exams, what a student buys is copied onto their
-- entitlement, so a later plan change never alters it.

ALTER TABLE subscription_plan
    ADD COLUMN learning_scope text NOT NULL DEFAULT 'NONE' CHECK (learning_scope IN ('NONE', 'ALL', 'CATEGORIES'));

-- The catalogue categories a CATEGORIES plan unlocks (at least one, checked by the service).
CREATE TABLE plan_learning_category (
    plan_id      uuid NOT NULL REFERENCES subscription_plan (id) ON DELETE CASCADE,
    category_id  uuid NOT NULL,
    PRIMARY KEY (plan_id, category_id)
);

ALTER TABLE entitlement
    ADD COLUMN learning_scope text NOT NULL DEFAULT 'NONE' CHECK (learning_scope IN ('NONE', 'ALL', 'CATEGORIES'));

CREATE TABLE entitlement_learning_category (
    entitlement_id  uuid NOT NULL REFERENCES entitlement (id) ON DELETE CASCADE,
    category_id     uuid NOT NULL,
    PRIMARY KEY (entitlement_id, category_id)
);
CREATE INDEX entitlement_learning_category_idx ON entitlement_learning_category (category_id);
