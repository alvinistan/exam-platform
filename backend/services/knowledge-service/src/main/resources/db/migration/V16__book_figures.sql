-- Picture questions from a book's own figures (book autopilot). A figure is an image on a page that has exactly one
-- caption ("Figure 4.7 …"); its picture is stored like other material files, and its caption is the book's own answer.
-- Questions made from figures are kept in a writing request of mode FIGURES (made at once, no AI), checked by the second
-- model like any draft, and reviewed by a person before students see them.
CREATE TABLE document_figure (
    id            uuid PRIMARY KEY,
    version_id    uuid        NOT NULL REFERENCES material_version (id) ON DELETE CASCADE,
    page_no       integer     NOT NULL CHECK (page_no >= 1),
    label         text        NOT NULL CHECK (length(btrim(label)) BETWEEN 1 AND 20),
    caption       text        NOT NULL CHECK (length(btrim(caption)) BETWEEN 10 AND 2000),
    storage_key   text        NOT NULL UNIQUE CHECK (storage_key ~ '^[a-f0-9]{32}\.(png|jpg)$'),
    content_type  text        NOT NULL CHECK (content_type IN ('image/png', 'image/jpeg')),
    width         integer     NOT NULL CHECK (width > 0),
    height        integer     NOT NULL CHECK (height > 0),
    created_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (version_id, label)
);
CREATE INDEX document_figure_page_idx ON document_figure (version_id, page_no);

ALTER TABLE material_version ADD COLUMN figures_found_at timestamptz;

ALTER TABLE generation_request DROP CONSTRAINT generation_request_mode_check;
ALTER TABLE generation_request ADD CONSTRAINT generation_request_mode_check CHECK (mode IN ('NEW', 'VARIATION', 'FIGURES'));

ALTER TABLE generated_question ADD COLUMN figure_id uuid REFERENCES document_figure (id) ON DELETE SET NULL;

ALTER TABLE autopilot_run ADD COLUMN figures_per_topic integer NOT NULL DEFAULT 0 CHECK (figures_per_topic BETWEEN 0 AND 5);
