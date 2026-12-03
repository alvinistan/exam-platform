-- The knowledge graph (AI extension Phase 5b, spec section 6): what each curriculum covers and how its parts connect,
-- with evidence. Plain tables and recursive queries in PostgreSQL, no graph database (ADR-018).
--
-- Chapters and topics come from approved material sections (no AI). Concepts may be proposed by AI; anything proposed
-- stays PROPOSED until an admin approves it, and only APPROVED nodes and edges are used for search or question writing.

CREATE TABLE knowledge_node (
    id            uuid PRIMARY KEY,
    curriculum_id uuid        NOT NULL REFERENCES curriculum (id),
    kind          text        NOT NULL CHECK (kind IN ('CHAPTER', 'TOPIC', 'SUBTOPIC', 'CONCEPT')),
    name          text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 200),
    -- lower-case name without numbering ("Chapter 3", "2.1"): the same topic from two books becomes one node
    match_key     text        NOT NULL CHECK (length(match_key) BETWEEN 1 AND 200),
    description   text        CHECK (description IS NULL OR length(description) <= 2000),
    status        text        NOT NULL DEFAULT 'PROPOSED' CHECK (status IN ('PROPOSED', 'APPROVED', 'REJECTED')),
    origin        text        NOT NULL CHECK (origin IN ('STRUCTURE', 'AI', 'MANUAL')),
    reviewed_by   uuid,
    reviewed_at   timestamptz,
    version       integer     NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (curriculum_id, kind, match_key)
);
CREATE INDEX knowledge_node_curriculum_idx ON knowledge_node (curriculum_id, kind, status);

-- CONTAINS: chapter → topic → subtopic. COVERS: topic → concept. PREREQUISITE: learn "from" before "to".
-- RELATED: either way. CONTAINS and PREREQUISITE never form a loop (checked when an edge is added).
CREATE TABLE knowledge_edge (
    id          uuid PRIMARY KEY,
    from_id     uuid        NOT NULL REFERENCES knowledge_node (id) ON DELETE CASCADE,
    to_id       uuid        NOT NULL REFERENCES knowledge_node (id) ON DELETE CASCADE,
    relation    text        NOT NULL CHECK (relation IN ('CONTAINS', 'COVERS', 'PREREQUISITE', 'RELATED')),
    status      text        NOT NULL DEFAULT 'PROPOSED' CHECK (status IN ('PROPOSED', 'APPROVED', 'REJECTED')),
    origin      text        NOT NULL CHECK (origin IN ('STRUCTURE', 'AI', 'MANUAL')),
    created_by  uuid,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (from_id, to_id, relation),
    CHECK (from_id <> to_id)
);
CREATE INDEX knowledge_edge_to_idx ON knowledge_edge (to_id, relation);

-- Evidence: the search pieces where a node is taught. Re-indexing a material replaces its pieces, and with them these
-- links; the graph job links them again.
CREATE TABLE node_source (
    node_id  uuid NOT NULL REFERENCES knowledge_node (id) ON DELETE CASCADE,
    chunk_id uuid NOT NULL REFERENCES chunk (id) ON DELETE CASCADE,
    PRIMARY KEY (node_id, chunk_id)
);
CREATE INDEX node_source_chunk_idx ON node_source (chunk_id);

-- What students must be able to do, as the syllabus states it (entered by admins).
CREATE TABLE syllabus_outcome (
    id         uuid PRIMARY KEY,
    node_id    uuid        NOT NULL REFERENCES knowledge_node (id) ON DELETE CASCADE,
    code       text        CHECK (code IS NULL OR length(code) <= 40),
    text       text        NOT NULL CHECK (length(btrim(text)) BETWEEN 3 AND 1000),
    position   integer     NOT NULL DEFAULT 0,
    created_by uuid,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX syllabus_outcome_node_idx ON syllabus_outcome (node_id, position);

-- Statements an admin has checked against the material. Question writing may rely on these; every fact cites the
-- piece of material it came from.
CREATE TABLE approved_fact (
    id          uuid PRIMARY KEY,
    node_id     uuid        NOT NULL REFERENCES knowledge_node (id) ON DELETE CASCADE,
    statement   text        NOT NULL CHECK (length(btrim(statement)) BETWEEN 3 AND 1000),
    chunk_id    uuid        REFERENCES chunk (id) ON DELETE SET NULL,
    -- kept when the piece is replaced, so the citation survives re-indexing
    material_id uuid        NOT NULL REFERENCES material (id),
    page_from   integer     NOT NULL CHECK (page_from >= 1),
    page_to     integer     NOT NULL CHECK (page_to >= page_from),
    created_by  uuid,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX approved_fact_node_idx ON approved_fact (node_id);

ALTER TABLE material_version ADD COLUMN graph_linked_at timestamptz;
