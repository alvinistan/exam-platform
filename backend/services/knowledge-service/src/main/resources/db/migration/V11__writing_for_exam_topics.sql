-- AI extension Phase 11: a writing request can say which exam topic it is for, and why (from the Topic needs page:
-- students struggle there, or there are too few questions at a level). Used to show it, to find requests already
-- made for a topic, and to suggest that topic when the drafts are sent to the question bank. The ids are the
-- catalogue's; this database doesn't check them (the catalogue checks the topic when drafts are sent).
ALTER TABLE generation_request
    ADD COLUMN target_exam_id     uuid,
    ADD COLUMN target_exam_title  text CHECK (target_exam_title IS NULL OR length(target_exam_title) <= 300),
    ADD COLUMN target_topic_id    uuid,
    ADD COLUMN target_topic_title text CHECK (target_topic_title IS NULL OR length(target_topic_title) <= 300),
    ADD COLUMN target_reason      text CHECK (target_reason IS NULL
                                              OR target_reason IN ('WEAK_TOPIC', 'LOW_SUPPLY', 'NO_QUESTIONS', 'OTHER')),
    ADD CONSTRAINT generation_request_target_whole CHECK (
        (target_exam_id IS NULL AND target_exam_title IS NULL AND target_topic_id IS NULL AND target_topic_title IS NULL
         AND target_reason IS NULL)
        OR (target_exam_id IS NOT NULL AND target_exam_title IS NOT NULL AND target_topic_id IS NOT NULL
            AND target_topic_title IS NOT NULL AND target_reason IS NOT NULL));
CREATE INDEX generation_request_target_idx ON generation_request (target_exam_id, target_topic_id)
    WHERE target_exam_id IS NOT NULL;
