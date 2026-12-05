-- Picture questions from a book's own figures (book autopilot): the picture is the book's figure, the answer comes
-- from its caption. They pin the knowledge-service figure they were made from instead of a label revision, and their
-- answer must have been confirmed by the second model or decided by an administrator like any AI-written answer
-- (ai_provenance_confirmed_writer still applies). Labelled-diagram questions keep their rule: ADMIN answer.
ALTER TABLE catalog.ai_provenance ADD COLUMN image_figure_id uuid;
ALTER TABLE catalog.ai_provenance DROP CONSTRAINT ai_provenance_image_whole;
ALTER TABLE catalog.ai_provenance ADD CONSTRAINT ai_provenance_image_whole CHECK (
    (image_media_key IS NULL AND image_annotation_id IS NULL AND image_revision IS NULL AND image_figure_id IS NULL)
    OR (image_media_key IS NOT NULL AND image_annotation_id IS NOT NULL AND image_revision IS NOT NULL
        AND image_figure_id IS NULL AND answer_source = 'ADMIN')
    OR (image_media_key IS NOT NULL AND image_figure_id IS NOT NULL AND image_annotation_id IS NULL
        AND image_revision IS NULL));
