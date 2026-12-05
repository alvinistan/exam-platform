-- Testing with a full textbook (Biology 2e, 1,475 pages) showed that its end-of-chapter parts (Review Questions, Key
-- Terms, Chapter Summary …) and its front and back matter (Contents, Preface, Index …) were approved as topics with
-- everything else, then crowded out the teaching pages in search and in the evidence the AI writes from.
-- Reading now leaves such sections out (REJECTED) and says why; an admin can still approve any of them.
ALTER TABLE document_section
    ADD COLUMN skip_reason text
        CHECK (skip_reason IS NULL OR skip_reason IN ('FRONT_BACK_MATTER', 'CHAPTER_EXTRAS'));
