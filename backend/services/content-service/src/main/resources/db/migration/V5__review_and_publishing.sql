-- Learning Phase 9 (DESIGN §3.5): reviewing and publishing lesson versions. The states were set in V4; this adds the
-- rules for moving between them, so the database refuses a skipped review or a second version in progress.
--
--   DRAFT -> IN_REVIEW (submit) -> APPROVED (approve) -> PUBLISHED (publish)
--   IN_REVIEW -> DRAFT (send back) | REJECTED (reject)
--   PUBLISHED -> SUPERSEDED (a newer one is published) | ARCHIVED (unpublish)
--   SUPERSEDED | ARCHIVED -> PUBLISHED (roll back / publish again)

-- At most one version in progress per document: a draft, or a version in review, or an approved one waiting to be
-- published. (The V4 index on drafts alone stays; this one is wider.)
CREATE UNIQUE INDEX document_one_in_progress ON document_version (document_id)
    WHERE status IN ('DRAFT', 'IN_REVIEW', 'APPROVED');

CREATE FUNCTION document_version_transition() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = OLD.status THEN
        RETURN NEW;
    END IF;
    IF (OLD.status, NEW.status) IN (('DRAFT', 'IN_REVIEW'), ('IN_REVIEW', 'APPROVED'), ('IN_REVIEW', 'DRAFT'),
                                    ('IN_REVIEW', 'REJECTED'), ('APPROVED', 'PUBLISHED'), ('PUBLISHED', 'SUPERSEDED'),
                                    ('PUBLISHED', 'ARCHIVED'), ('SUPERSEDED', 'PUBLISHED'), ('ARCHIVED', 'PUBLISHED')) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'a lesson version can''t go from % to %', OLD.status, NEW.status;
END $$;
CREATE TRIGGER document_version_transition BEFORE UPDATE OF status ON document_version
    FOR EACH ROW EXECUTE FUNCTION document_version_transition();
