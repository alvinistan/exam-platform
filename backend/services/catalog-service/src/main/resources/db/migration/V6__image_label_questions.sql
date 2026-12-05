-- Image questions from labelled diagrams (AI extension Phase 12). An administrator labels the parts of an image in
-- knowledge-service; questions made from those labels arrive here with the picture (letters only) as their stem image.
-- The record pins the stored picture and the label revision they were made from. Their answer comes from the
-- administrator's labels, so answer_source is ADMIN; they are reviewed by a person like AI-written questions.
ALTER TABLE catalog.ai_provenance
    ADD COLUMN image_media_key     text,
    ADD COLUMN image_annotation_id uuid,
    ADD COLUMN image_revision      integer CHECK (image_revision IS NULL OR image_revision >= 1),
    ADD CONSTRAINT ai_provenance_image_whole CHECK (
        (image_media_key IS NULL AND image_annotation_id IS NULL AND image_revision IS NULL)
        OR (image_media_key IS NOT NULL AND image_annotation_id IS NOT NULL AND image_revision IS NOT NULL
            AND answer_source = 'ADMIN'));
