-- Labelled diagrams (AI extension Phase 12). An administrator puts letters on the parts of an image from the library
-- and names each part. Every save is a new, unchanging revision; one revision is approved. Questions are made from an
-- approved revision's labels (their answer is the administrator's, not an AI's) and sent to the question bank with the
-- picture showing letters only. Labels belong to one version of the image: a new upload starts afresh.
CREATE TABLE image_annotation (
    id                uuid PRIMARY KEY,
    material_id       uuid        NOT NULL REFERENCES material (id),
    version_no        integer     NOT NULL CHECK (version_no >= 1),
    UNIQUE (material_id, version_no),
    latest_revision   integer     NOT NULL DEFAULT 0 CHECK (latest_revision >= 0),
    approved_revision integer,
    approved_by       uuid,
    approved_at       timestamptz,
    CHECK (approved_revision IS NULL OR approved_revision BETWEEN 1 AND latest_revision),
    CHECK ((approved_revision IS NULL) = (approved_by IS NULL) AND (approved_by IS NULL) = (approved_at IS NULL)),
    version           integer     NOT NULL DEFAULT 0,
    created_by        uuid        NOT NULL,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE annotation_revision (
    annotation_id uuid        NOT NULL REFERENCES image_annotation (id) ON DELETE CASCADE,
    revision_no   integer     NOT NULL CHECK (revision_no >= 1),
    PRIMARY KEY (annotation_id, revision_no),
    -- [{letter: "A", x: 0..1, y: 0..1, text: "chloroplast"}], positions as a share of the width and height
    markers       jsonb       NOT NULL CHECK (jsonb_typeof(markers) = 'array' AND jsonb_array_length(markers) <= 26),
    -- read out by screen readers with the picture; must not give the answers away
    alt_text      text        NOT NULL CHECK (length(btrim(alt_text)) BETWEEN 3 AND 300),
    note          text        CHECK (note IS NULL OR length(note) <= 1000),
    created_by    uuid        NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now()
);
