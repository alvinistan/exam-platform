-- Admin → Student reviews (owner request, 29 Dec 2026): what real students or parents said, shown on the home page.
CREATE TABLE catalog.site_review (
    id                uuid        PRIMARY KEY,
    name              text        NOT NULL CHECK (length(name) BETWEEN 1 AND 60),
    about             text        NOT NULL DEFAULT '' CHECK (length(about) <= 80),     -- "AS Biology student", "Parent"
    body              text        NOT NULL CHECK (length(body) BETWEEN 10 AND 400),
    rating            smallint    CHECK (rating BETWEEN 1 AND 5),                      -- null: no stars given
    published         boolean     NOT NULL DEFAULT false,
    -- the administrator confirmed that a real person wrote it and agreed to its use, and who confirmed it when
    confirmed_by      uuid        NOT NULL,
    confirmed_at      timestamptz NOT NULL DEFAULT now(),
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    version           integer     NOT NULL DEFAULT 1
);
CREATE INDEX site_review_public_idx ON catalog.site_review (created_at DESC) WHERE published;
